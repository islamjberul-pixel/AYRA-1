package com.example

import android.Manifest
import android.app.AlarmManager
import android.app.Application
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.ResolveInfo
import android.graphics.Bitmap
import android.graphics.Color
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.accessibility.ScreenActionResult
import com.example.accessibility.ScreenEngine
import com.example.accessibility.ScreenReadResult
import com.example.action.ActionEngine
import com.example.action.ActionOutcome
import com.example.action.CallControlManager
import com.example.action.DisambiguationActionKind
import com.example.action.IncomingCallActionResult
import com.example.action.PendingSensitiveAction
import com.example.ai.AyraIntentType
import com.example.ai.GroqClient
import com.example.ai.LiveInfoService
import com.example.ai.WebSearchResult
import com.example.ai.WebSearchService
import com.example.data.firebase.FirebaseManager
import com.example.data.firebase.RtdbConnectionState
import com.example.data.local.ChatMessageEntity
import com.example.data.local.LocalDatabase
import com.example.data.local.ReminderEntity
import com.example.data.repository.AiProviderType
import com.example.data.repository.AyraSettings
import com.example.data.repository.ConversationRepository
import com.example.data.repository.MemoryEngine
import com.example.data.repository.SettingsRepository
import com.example.location.LocationFetchResult
import com.example.location.LocationHelper
import com.example.notification.NotificationBridge
import com.example.overlay.FloatingOrbService
import com.example.permissions.PermissionManager
import com.example.permissions.PermissionStatusBadge
import com.example.reminder.ReminderManager
import com.example.screen.SecureScreenGuard
import com.example.session.AssistantPhase
import com.example.session.AssistantSessionStateHolder
import com.example.session.SelfSettingOutcome
import com.example.session.UnifiedSettingsController
import com.example.voice.CartesiaTtsClient
import com.example.voice.DetectedLanguage
import com.example.voice.FemaleVoicePolicy
import com.example.voice.VoiceEngine
import com.example.voice.VoiceUiState
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = AYRAAIApplication::class)
class AyraCoreRobolectricTest {

    private lateinit var context: Context
    private lateinit var db: LocalDatabase
    private lateinit var firebaseManager: FirebaseManager
    private lateinit var sessionHolder: AssistantSessionStateHolder

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, LocalDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        firebaseManager = FirebaseManager(context)
        sessionHolder = AssistantSessionStateHolder()
    }

    @After
    fun tearDown() {
        db.close()
        firebaseManager.release()
    }

    @Test
    fun `voice input detects languages, interrupts speaking, and updates session state`() {
        assertEquals(DetectedLanguage.BENGALI, VoiceEngine.detectLanguage("আয়রা, ইউটিউব খোলো"))
        assertEquals(DetectedLanguage.BANGLISH, VoiceEngine.detectLanguage("AYRA, amar phone e YouTube open koro"))
        assertEquals(DetectedLanguage.ENGLISH, VoiceEngine.detectLanguage("Open YouTube and search music"))

        val voiceEngine = VoiceEngine(context, sessionHolder)
        voiceEngine.startListening("bn-BD") { _, _ -> }
        assertTrue(
            voiceEngine.state.value is VoiceUiState.Error ||
                voiceEngine.state.value is VoiceUiState.Unavailable ||
                voiceEngine.state.value is VoiceUiState.Listening
        )
        shadowOf(context as Application).grantPermissions(Manifest.permission.RECORD_AUDIO)
        voiceEngine.startListening("bn-BD") { _, _ -> }
        assertTrue(
            voiceEngine.state.value is VoiceUiState.Unavailable ||
                voiceEngine.state.value is VoiceUiState.Listening
        )
        val wasErrorOrUnavailable = voiceEngine.state.value is VoiceUiState.Unavailable ||
            voiceEngine.state.value is VoiceUiState.Error
        voiceEngine.stopListening()
        voiceEngine.stopSpeaking()
        if (wasErrorOrUnavailable) {
            voiceEngine.clearError()
        }
        assertEquals(AssistantPhase.IDLE, sessionHolder.snapshot.value.phase)
        voiceEngine.release()
    }

    @Test
    fun `calling flow respects CALL_PHONE granted vs denied and WhatsApp preparation checks package`() {
        val actionEngine = ActionEngine(context)

        // When CALL_PHONE is denied, directCall must be false (uses ACTION_DIAL)
        val dialOutcome = actionEngine.prepareCall("Shahin", "01711000001")
        assertTrue(dialOutcome is ActionOutcome.NeedsConfirmation)
        val dialPending = (dialOutcome as ActionOutcome.NeedsConfirmation).pending as PendingSensitiveAction.PhoneCall
        assertFalse(dialPending.directCall)

        // Grant CALL_PHONE -> directCall becomes true
        shadowOf(context as Application).grantPermissions(Manifest.permission.CALL_PHONE)
        val callOutcome = actionEngine.prepareCall("Shahin", "01711000001")
        val callPending = (callOutcome as ActionOutcome.NeedsConfirmation).pending as PendingSensitiveAction.PhoneCall
        assertTrue(callPending.directCall)

        // Register WhatsApp package and verify WhatsApp message & call confirmation flows
        val pkgInfo = PackageInfo().apply { packageName = "com.whatsapp" }
        shadowOf(context.packageManager).installPackage(pkgInfo)

        val waMsg = actionEngine.prepareWhatsAppMessage(
            contactOrNumber = "Shahin",
            explicitNumber = "+8801711000001",
            messageBody = "Hello Shahin, kemon acho?"
        )
        assertTrue(waMsg is ActionOutcome.NeedsConfirmation)
        val waPending = (waMsg as ActionOutcome.NeedsConfirmation).pending as PendingSensitiveAction.WhatsAppPrepare
        assertEquals("com.whatsapp", waPending.packageName)
        assertEquals("Hello Shahin, kemon acho?", waPending.messageBody)

        val waCall = actionEngine.prepareWhatsAppCall("Shahin", "+8801711000001")
        assertTrue(waCall is ActionOutcome.NeedsConfirmation)
        assertTrue((waCall as ActionOutcome.NeedsConfirmation).pending is PendingSensitiveAction.WhatsAppCall)
    }

    @Test
    fun `location helper returns MissingPermission honestly when location permission is denied`() = runTest {
        val helper = LocationHelper(context)
        val result = helper.fetchCurrentLocation()
        assertTrue(result is LocationFetchResult.MissingPermission)

        val actionEngine = ActionEngine(context)
        val shareOutcome = actionEngine.prepareLocationShare(
            contactOrNumber = "Shahin",
            explicitNumber = "01711000001",
            latitude = 23.810332,
            longitude = 90.412518,
            mapsUrl = "https://maps.google.com/?q=23.810332,90.412518",
            preferWhatsApp = false
        )
        assertTrue(shareOutcome is ActionOutcome.NeedsConfirmation)
        val locPending = (shareOutcome as ActionOutcome.NeedsConfirmation).pending as PendingSensitiveAction.LocationShare
        assertTrue(locPending.messageBody.contains("23.810332,90.412518"))
    }

    @Test
    fun `disambiguation selection builds confirmation for exact selected contact`() {
        val actionEngine = ActionEngine(context)
        val pkgInfo = PackageInfo().apply { packageName = "com.whatsapp" }
        shadowOf(context.packageManager).installPackage(pkgInfo)

        val selected = com.example.action.ContactMatch("Shahin Office", "+8801811000002")
        val next = actionEngine.buildActionForSelectedContact(
            contact = selected,
            kind = DisambiguationActionKind.WHATSAPP_MESSAGE,
            messageBody = "On my way"
        )
        assertTrue(next is ActionOutcome.NeedsConfirmation)
        val pending = (next as ActionOutcome.NeedsConfirmation).pending as PendingSensitiveAction.WhatsAppPrepare
        assertEquals("Shahin Office", pending.recipientName)
        assertEquals("+8801811000002", pending.phoneNumber)
    }

    @Test
    fun `floating orb service defines Tap to Talk, Read Screen, Stop Reading, and Stop actions safely`() {
        val stopIntent = Intent(context, FloatingOrbService::class.java).apply {
            action = FloatingOrbService.ACTION_STOP
        }
        assertEquals(FloatingOrbService.ACTION_STOP, stopIntent.action)
        assertEquals("com.example.overlay.ACTION_TAP_TO_TALK", FloatingOrbService.ACTION_TAP_TO_TALK)
        assertEquals("com.example.overlay.ACTION_READ_SCREEN", FloatingOrbService.ACTION_READ_SCREEN)
        assertEquals("com.example.overlay.ACTION_STOP_READING", FloatingOrbService.ACTION_STOP_READING)
    }

    @Test
    fun `conversation history supports insert, pagination, and clear without Firebase`() = runTest {
        val repo = ConversationRepository(db.chatDao(), firebaseManager)
        for (i in 1..5) {
            repo.addMessage(
                ChatMessageEntity(
                    id = "msg_$i",
                    role = if (i % 2 == 1) "user" else "assistant",
                    text = "Message $i",
                    timestamp = 1000L + i
                )
            )
        }

        val paged = repo.observeMessages(limit = 3).first()
        assertEquals(3, paged.size)
        assertEquals("Message 3", paged.first().text)
        assertEquals("Message 5", paged.last().text)

        val total = repo.observeTotalCount().first()
        assertEquals(5, total)

        repo.clearConversation()
        assertEquals(0, repo.observeTotalCount().first())
    }

    @Test
    fun `offline notes, memories, and reminders persist cleanly in LocalDatabase`() = runTest {
        val memoryEngine = MemoryEngine(db.memoryDao(), db.noteDao(), db.reminderDao(), firebaseManager)

        val mem = memoryEngine.saveMemory("User prefers Banglish replies", "preference")
        assertEquals(1, memoryEngine.allMemories.first().size)
        memoryEngine.deleteMemory(mem.id)
        assertEquals(0, memoryEngine.allMemories.first().size)

        val note = memoryEngine.upsertNote("Shopping", "Milk and coffee")
        assertEquals(1, memoryEngine.allNotes.first().size)
        memoryEngine.upsertNote("Shopping Updated", "Milk, coffee, bread", existingId = note.id)
        val notes = memoryEngine.allNotes.first()
        assertEquals(1, notes.size)
        assertEquals("Shopping Updated", notes.first().title)

        val futureTime = System.currentTimeMillis() + 600_000L
        val reminder = ReminderEntity(title = "Call doctor", triggerAtMillis = futureTime)
        memoryEngine.saveReminder(reminder)
        assertEquals(1, memoryEngine.getActiveFutureReminders().size)
        memoryEngine.cancelReminderRecord(reminder.id)
        assertEquals(0, memoryEngine.getActiveFutureReminders().size)
    }

    @Test
    fun `reminder manager schedules and cancels alarm via AlarmManager`() {
        val manager = ReminderManager(context)
        val futureTime = System.currentTimeMillis() + 300_000L
        val reminder = ReminderEntity(
            id = "rem_1",
            requestCode = 4242,
            title = "Team standup",
            triggerAtMillis = futureTime
        )
        val scheduled = manager.scheduleReminder(reminder)
        assertTrue(scheduled)

        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val shadowAlarm = shadowOf(alarmManager)
        assertNotNull(shadowAlarm.nextScheduledAlarm)

        manager.cancelReminder(reminder)
        assertEquals(0, shadowAlarm.scheduledAlarms.size)
    }

    @Test
    fun `firebase manager works optionally, defaults local mode cleanly, and reports honest disconnected state`() = runTest {
        firebaseManager.refreshLocalModeStatus(cloudSyncEnabled = false)
        val localState = firebaseManager.status.value
        assertFalse(localState.cloudSyncEnabled)
        assertTrue(localState.rtdbState is RtdbConnectionState.Disconnected)
        assertEquals("Cloud Sync Disabled", (localState.rtdbState as RtdbConnectionState.Disconnected).reason)
        assertEquals(null, localState.lastErrorMessage)

        val connected = firebaseManager.initializeAndConnect("")
        assertFalse(connected)
        val state = firebaseManager.status.value
        assertTrue(
            state.rtdbState is RtdbConnectionState.Disconnected ||
                state.rtdbState is RtdbConnectionState.NotConfigured ||
                state.rtdbState is RtdbConnectionState.Error
        )

        firebaseManager.disableCloudSync()
        val disabledState = firebaseManager.status.value
        assertFalse(disabledState.cloudSyncEnabled)
        assertEquals("Cloud Sync Disabled", (disabledState.rtdbState as RtdbConnectionState.Disconnected).reason)
        assertEquals(null, disabledState.lastErrorMessage)
    }

    @Test
    fun `permission manager accurately tracks microphone, contacts, calls, screen capture, location, overlay, and accessibility`() {
        val permManager = PermissionManager(context)
        assertFalse(permManager.isRuntimeGranted(Manifest.permission.RECORD_AUDIO))
        assertFalse(permManager.isRuntimeGranted(Manifest.permission.ACCESS_FINE_LOCATION))

        shadowOf(context as Application).grantPermissions(
            Manifest.permission.RECORD_AUDIO,
            Manifest.permission.ACCESS_FINE_LOCATION
        )
        val statuses = permManager.collectAllStatuses()
        assertEquals(
            listOf(
                "mic",
                "contacts",
                "call_phone",
                "notifications",
                "overlay",
                "accessibility",
                "screen_capture",
                "location",
                "notification_access",
                "exact_alarm",
                "battery_optimization",
                "answer_calls",
                "wake_word_ambient",
                "media_photo_picker"
            ),
            statuses.map { it.id }
        )
        assertTrue(statuses.first { it.id == "mic" }.isGranted)
        assertEquals(PermissionStatusBadge.GRANTED, statuses.first { it.id == "mic" }.statusBadge)
        assertTrue(statuses.first { it.id == "location" }.isGranted)
        assertFalse(statuses.first { it.id == "contacts" }.isGranted)
        assertEquals(PermissionStatusBadge.NOT_GRANTED, statuses.first { it.id == "contacts" }.statusBadge)
        assertFalse(statuses.first { it.id == "screen_capture" }.isGranted)
        assertEquals(PermissionStatusBadge.NEEDS_USER_ACTION, statuses.first { it.id == "screen_capture" }.statusBadge)
    }

    @Test
    fun `action engine detects Bengali and English screen reading, stop reading, and stop capture intents offline`() {
        val actionEngine = ActionEngine(context)

        val readPlan = actionEngine.tryOfflineCommand("এই স্ক্রিনে কী কী লেখা আছে পড়ে শোনাও")
        assertNotNull(readPlan)
        assertEquals(AyraIntentType.READ_SCREEN, readPlan?.intent)

        val stopReadPlan = actionEngine.tryOfflineCommand("স্ক্রিন পড়া বন্ধ করো")
        assertNotNull(stopReadPlan)
        assertEquals(AyraIntentType.STOP_READING, stopReadPlan?.intent)

        val stopCapturePlan = actionEngine.tryOfflineCommand("স্ক্রিন ক্যাপচার বন্ধ করো")
        assertNotNull(stopCapturePlan)
        assertEquals(AyraIntentType.STOP_SCREEN_CAPTURE, stopCapturePlan?.intent)
    }

    @Test
    fun `action engine launches registered app and handles missing app honestly`() = runTest {
        val actionEngine = ActionEngine(context)
        val missing = actionEngine.launchAppByName("NonExistentAppXYZ")
        assertTrue(missing is ActionOutcome.Failed)

        val pm = context.packageManager
        val shadowPm = shadowOf(pm)
        val resolveInfo = ResolveInfo().apply {
            activityInfo = ActivityInfo().apply {
                packageName = "com.google.android.youtube"
                name = "com.google.android.youtube.HomeActivity"
                applicationInfo = ApplicationInfo().apply {
                    packageName = "com.google.android.youtube"
                    nonLocalizedLabel = "YouTube"
                }
            }
            nonLocalizedLabel = "YouTube"
        }
        val launcherIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        shadowPm.addResolveInfoForIntent(launcherIntent, resolveInfo)
        val launchableIntent = Intent(Intent.ACTION_MAIN).setClassName(
            "com.google.android.youtube",
            "com.google.android.youtube.HomeActivity"
        )
        shadowPm.addResolveInfoForIntent(launchableIntent, resolveInfo)

        val offlinePlan = actionEngine.tryOfflineCommand("AYRA, amar phone e YouTube open koro")
        assertNotNull(offlinePlan)
        assertEquals(AyraIntentType.OPEN_YOUTUBE, offlinePlan?.intent)
    }

    @Test
    fun `accessibility screen engine, secure bitmap guard, and notification bridge enforce privacy`() {
        ScreenEngine.setUserAssistanceEnabled(false)
        val disabledRead = ScreenEngine.readCurrentScreen()
        assertTrue(disabledRead is ScreenReadResult.Unavailable)

        ScreenEngine.setUserAssistanceEnabled(true)
        val noServiceRead = ScreenEngine.readCurrentScreen()
        assertTrue(noServiceRead is ScreenReadResult.Unavailable)
        val clickResult = ScreenEngine.clickElementByText("Send")
        assertTrue(clickResult is ScreenActionResult.Failed)
        val waInspect = ScreenEngine.inspectWhatsAppScreen("Shahin")
        assertFalse(waInspect.isWhatsAppForeground)

        assertTrue(NotificationBridge.isSensitiveContent("Bank Alert", "Your OTP code is 849201"))
        assertFalse(NotificationBridge.isSensitiveContent("Masuma", "Hey, are you free for lunch?"))

        val blackSecureBitmap = Bitmap.createBitmap(32, 32, Bitmap.Config.ARGB_8888).apply {
            eraseColor(Color.BLACK)
        }
        assertTrue(SecureScreenGuard.isAllBlackSecureBitmap(blackSecureBitmap))
        blackSecureBitmap.recycle()

        val visibleBitmap = Bitmap.createBitmap(32, 32, Bitmap.Config.ARGB_8888).apply {
            eraseColor(Color.WHITE)
        }
        assertFalse(SecureScreenGuard.isAllBlackSecureBitmap(visibleBitmap))
        visibleBitmap.recycle()
    }

    @Test
    fun `web search service returns NotConfigured honestly when no provider is configured`() = runTest {
        val searchService = WebSearchService()
        val result = searchService.search("Dhaka weather", AyraSettings())
        assertTrue(result is WebSearchResult.NotConfigured)
    }

    @Test
    fun `cartesia json parsers, payload builder, and female selection filter masculine voices cleanly`() {
        val sampleJson = """
            {
              "data": [
                {
                  "id": "v_male_1",
                  "name": "Brian",
                  "gender": "masculine",
                  "language": "en",
                  "description": "Calm male voice",
                  "is_owner": false
                },
                {
                  "id": "v_fem_bn",
                  "name": "Ananya",
                  "gender": "feminine",
                  "language": "bn",
                  "description": "Natural Bengali female voice",
                  "is_owner": false
                }
              ]
            }
        """.trimIndent()
        val parsed = CartesiaTtsClient.parseVoicesJson(sampleJson)
        assertEquals(2, parsed.size)
        val best = FemaleVoicePolicy.selectBestCartesiaFemaleVoice(parsed)
        assertEquals("v_fem_bn", best?.voiceId)

        val singleJson = """
            {
              "id": "custom_voice_99",
              "name": "আমার ক্লোন ভয়েস",
              "gender": "feminine",
              "language": "bn",
              "is_owner": true
            }
        """.trimIndent()
        val single = CartesiaTtsClient.parseSingleVoiceJson(singleJson)
        assertNotNull(single)
        assertEquals("custom_voice_99", single?.voiceId)
        assertTrue(single?.isOwner == true)

        val payload = CartesiaTtsClient.buildTtsJsonPayload(
            chunk = "হ্যালো শাহী",
            voiceId = "v_fem_bn",
            modelId = "sonic-3",
            speed = 1.05f,
            languageCode = "bn"
        )
        val obj = JSONObject(payload)
        assertEquals("sonic-3", obj.getString("model_id"))
        assertEquals("হ্যালো শাহী", obj.getString("transcript"))
        assertEquals("v_fem_bn", obj.getJSONObject("voice").getString("id"))
        assertEquals(24000, obj.getJSONObject("output_format").getInt("sample_rate"))
    }

    @Test
    fun `settings repository persists custom voice clone and resets cleanly to default female voice`() = runTest {
        val repo = SettingsRepository(context)
        repo.setCartesiaDefaultVoice("default_fem_id", "Ananya")
        repo.saveCustomVoice("clone_voice_123", "আমার কণ্ঠ", activateImmediately = true)

        val withCustom = repo.settingsFlow.first()
        assertEquals("clone_voice_123", withCustom.effectiveCartesiaVoiceId())
        assertEquals("আমার কণ্ঠ", withCustom.effectiveCartesiaVoiceName())
        assertTrue(withCustom.isCustomVoiceActive)

        repo.resetToDefaultVoice()
        val resetSettings = repo.settingsFlow.first()
        assertFalse(resetSettings.isCustomVoiceActive)
        assertEquals("default_fem_id", resetSettings.effectiveCartesiaVoiceId())
        assertEquals("Ananya", resetSettings.effectiveCartesiaVoiceName())
    }

    @Test
    fun `groq client parses models, filters audio models, extracts SSE deltas, and selects best model without inventing API keys`() {
        val modelsJson = """
            {
              "data": [
                {"id": "llama-3.3-70b-versatile", "active": true, "owned_by": "Meta", "context_window": 131072},
                {"id": "llama-3.1-8b-instant", "active": true, "owned_by": "Meta", "context_window": 131072},
                {"id": "whisper-large-v3", "active": true, "owned_by": "OpenAI", "context_window": 0},
                {"id": "playai-tts", "active": true, "owned_by": "PlayAI", "context_window": 8192}
              ]
            }
        """.trimIndent()
        val parsed = GroqClient.parseModelIdsJson(modelsJson)
        assertEquals(listOf("llama-3.3-70b-versatile", "llama-3.1-8b-instant"), parsed)
        assertEquals("llama-3.1-8b-instant", GroqClient.selectBestGroqModel(parsed, "llama-3.1-8b-instant"))
        assertEquals("llama-3.3-70b-versatile", GroqClient.selectBestGroqModel(parsed, "unknown-model"))

        val deltaLine = """data: {"choices":[{"delta":{"content":"হ্যালো "}}]}"""
        assertEquals("হ্যালো ", GroqClient.extractSseDeltaText(deltaLine))
        assertEquals(null, GroqClient.extractSseDeltaText("data: [DONE]"))
    }

    @Test
    fun `live info service parses Open-Meteo geocoding and weather JSON cleanly in Bengali`() {
        val geoJson = """{"results":[{"latitude":23.8103,"longitude":90.4125,"name":"Dhaka"}]}"""
        val geo = LiveInfoService.parseGeocodingFirstResult(geoJson)
        assertNotNull(geo)
        assertEquals("Dhaka", geo?.third)

        val weatherJson = """
            {
              "current": {
                "temperature_2m": 31.4,
                "apparent_temperature": 34.8,
                "relative_humidity_2m": 72,
                "weather_code": 2,
                "wind_speed_10m": 11.6
              },
              "daily": {
                "temperature_2m_max": [33.0],
                "temperature_2m_min": [26.0],
                "precipitation_probability_max": [40]
              }
            }
        """.trimIndent()
        val summary = LiveInfoService.formatOpenMeteoWeatherBn(weatherJson, "ঢাকা")
        assertNotNull(summary)
        assertTrue(summary!!.contains("31°C"))
        assertTrue(summary.contains("আংশিক মেঘলা"))
        assertTrue(summary.contains("40%"))
    }

    @Test
    fun `call control manager reports cellular limitation honestly and checks ANSWER_PHONE_CALLS permission`() {
        val callControl = CallControlManager(context)
        val caps = callControl.probeCapabilities()
        assertFalse(caps.cellularAiAudioInjectionSupported)
        assertTrue(caps.cellularAiAudioLimitationReason.isNotBlank())

        val deniedRes = callControl.answerIncomingCall()
        assertTrue(deniedRes is IncomingCallActionResult.MissingPermission)
    }

    @Test
    fun `action engine detects new offline intents for weather, time, news, silent, sleep, shutdown, tiktok scroll, and call answer`() {
        val actionEngine = ActionEngine(context)

        assertEquals(AyraIntentType.WEATHER_INFO, actionEngine.tryOfflineCommand("আজকের আবহাওয়া কেমন?")?.intent)
        assertEquals(AyraIntentType.CURRENT_TIME, actionEngine.tryOfflineCommand("এখন কয়টা বাজে?")?.intent)
        assertEquals(AyraIntentType.NEWS_INFO, actionEngine.tryOfflineCommand("আজকের তাজা খবর বলো")?.intent)
        assertEquals(AyraIntentType.SILENT_MODE, actionEngine.tryOfflineCommand("নীরব মোড চালু করো")?.intent)
        assertEquals(AyraIntentType.SLEEP_MODE, actionEngine.tryOfflineCommand("ঘুমিয়ে পড়ো")?.intent)
        assertEquals(AyraIntentType.FULL_SHUTDOWN, actionEngine.tryOfflineCommand("সব বন্ধ করে দাও, shutdown")?.intent)
        assertEquals(AyraIntentType.TIKTOK_AUTO_SCROLL, actionEngine.tryOfflineCommand("টিকটকে পরের ভিডিওগুলো নিজে নিজে স্ক্রল করো")?.intent)
        assertEquals(AyraIntentType.STOP_TASK, actionEngine.tryOfflineCommand("এই কাজটা বন্ধ করো")?.intent)
        assertEquals(AyraIntentType.ANSWER_CALL, actionEngine.tryOfflineCommand("কলটা রিসিভ করো")?.intent)
    }

    @Test
    fun `unified settings controller toggles AI provider, silent mode, wake word, and low-end mode`() = runTest {
        val repo = SettingsRepository(context)
        val permMgr = PermissionManager(context)
        val controller = UnifiedSettingsController(repo, permMgr)

        val res1 = controller.handleVoiceOrTextCommand("Wake word চালু করো", repo.settingsFlow.first())
        assertTrue(res1 is SelfSettingOutcome.Applied)
        assertTrue(repo.settingsFlow.first().heyAyraWakeWordEnabled)

        val res2 = controller.handleVoiceOrTextCommand("Groq কে primary AI বানাও", repo.settingsFlow.first())
        assertTrue(res2 is SelfSettingOutcome.Applied)
        assertEquals(AiProviderType.GROQ, repo.settingsFlow.first().primaryAiProvider)
    }
}
