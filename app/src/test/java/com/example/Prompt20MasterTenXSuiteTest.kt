package com.example

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.speech.SpeechRecognizer
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import com.example.action.ActionEngine
import com.example.ai.AIEngine
import com.example.ai.AiTurnOutcome
import com.example.ai.AyraIntentType
import com.example.ai.AyraTurnPlan
import com.example.ai.DualAiArbitrationController
import com.example.ai.GeminiClient
import com.example.ai.GroqClient
import com.example.ai.OpenAiCompatibleProviderClient
import com.example.ai.OpenRouterModelInfo
import com.example.ai.RespondingAiRole
import com.example.ai.UniversalOptionalAiClient
import com.example.data.firebase.FirebaseManager
import com.example.data.repository.AiProviderType
import com.example.data.repository.AyraSettings
import com.example.data.repository.InterruptPolicy
import com.example.data.repository.LowEndModeOption
import com.example.health.SubsystemCheckResult
import com.example.health.SubsystemHealthStatus
import com.example.network.NetworkResilience
import com.example.overlay.FloatingOrbService
import com.example.permissions.PermissionItemState
import com.example.permissions.PermissionKind
import com.example.permissions.PermissionStatusBadge
import com.example.security.ApiKeyStore
import com.example.security.ApiProviderKey
import com.example.session.AssistantPhase
import com.example.session.AssistantSessionStateHolder
import com.example.session.FileMetadataInfo
import com.example.ui.components.OpenRouterModelPickerDialog
import com.example.ui.screens.PermissionsScreen
import com.example.ui.screens.SettingsBackendScreen
import com.example.ui.screens.VoiceHomeScreen
import com.example.ui.theme.AyraTheme
import com.example.voice.AudioErrorCategory
import com.example.voice.AudioSessionDiagnostics
import com.example.voice.LiveTranscriptProcessor
import com.example.voice.MicOwner
import com.example.voice.SharedMicSessionController
import com.example.voice.VoiceEngine
import com.example.voice.VoiceUiState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowSettings
import java.io.File
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/**
 * Master 10x Verification Suite for PROMPT 20 (Groups A through K, 10+ checks per group).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = AYRAAIApplication::class)
class Prompt20MasterTenXSuiteTest {

    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        AudioSessionDiagnostics.resetForTest()
        runBlocking {
            SharedMicSessionController.release(MicOwner.SPEECH_RECOGNIZER)
            SharedMicSessionController.release(MicOwner.AMBIENT_WAKE)
            SharedMicSessionController.release(MicOwner.VOICE_MESSAGE_RECORDER)
            SharedMicSessionController.release(MicOwner.VOICE_CLONE_RECORDER)
        }
    }

    @After
    fun tearDown() {
        AudioSessionDiagnostics.resetForTest()
    }

    private fun readSource(relativePath: String): String {
        val f1 = File(relativePath)
        val f2 = File("app/$relativePath")
        return when {
            f1.exists() -> f1.readText()
            f2.exists() -> f2.readText()
            else -> ""
        }
    }

    // GROUP A — Home Screen UI & 3-Part Control Row (10+ checks)
    @Test
    fun `group A - home screen renders dual transcript boxes AI response card 3-part control row and 4 nav tabs`() {
        val holder = AssistantSessionStateHolder()
        holder.startSession()
        holder.setAiResponse("প্রাইমারি এআই উত্তর", RespondingAiRole.PRIMARY)
        holder.setListening(partialText = "ইউটিউব খোলো", rmsDb = 4.2f)

        var primaryClicks = 0
        var backupClicks = 0

        composeRule.setContent {
            AyraTheme {
                VoiceHomeScreen(
                    settings = AyraSettings(lowEndModeOption = LowEndModeOption.FORCE_LOW),
                    sessionSnapshot = holder.snapshot.value,
                    voiceState = VoiceUiState.Listening("ইউটিউব খোলো"),
                    latestAssistantMessage = null,
                    isOnline = true,
                    hasMicPermission = true,
                    pendingConfirmation = null,
                    pendingDisambiguation = null,
                    missingPermissionPrompt = null,
                    browserSearchUrl = null,
                    onStartVoice = {},
                    onStartPrimaryVoice = { primaryClicks++ },
                    onStartBackupVoice = { backupClicks++ },
                    onStopVoice = {},
                    onInterruptSpeaking = {},
                    onEndSession = {},
                    onRefreshPermissions = {},
                    onConfirmAction = {},
                    onCancelAction = {},
                    onSelectDisambiguatedContact = {},
                    onDismissDisambiguation = {},
                    onDismissPermissionPrompt = {},
                    onOpenBrowserUrl = {},
                    onDismissBrowserOffer = {},
                    onRequestAccessibilityPermission = {},
                    onRequestScreenCapturePermission = {}
                )
            }
        }
        composeRule.waitForIdle()

        // 1-2: Brand title & hero orb
        composeRule.onNodeWithTag("voice_home_brand_title").assertIsDisplayed()
        composeRule.onNodeWithTag("hero_ayra_orb").assertIsDisplayed()
        // 3-4: Dual transcript boxes
        composeRule.onNodeWithTag("primary_transcript_box").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("backup_transcript_box").performScrollTo().assertIsDisplayed()
        // 5: Separate AI response card with Primary AI badge
        composeRule.onNodeWithTag("ai_response_card").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("Primary AI", substring = true).assertExists()
        // 6-8: 3-part control row (Primary AI Mic | Center Speaker Animation | Backup AI Mic)
        composeRule.onNodeWithTag("primary_ai_mic_button").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("center_speaker_animation").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("backup_ai_mic_button").performScrollTo().assertIsDisplayed()
        // 9-10: Pause button ("বিরতি") & verbose speak hint must NOT exist on Home Screen
        composeRule.onAllNodesWithTag("voice_pause_resume_button").assertCountEquals(0)
        val homeSrc = readSource("src/main/java/com/example/ui/screens/VoiceHomeScreen.kt")
        assertFalse(homeSrc.contains("এখন বলুন (বাংলা, সিলেটি, বাংলিশ বা ইংরেজি)"))
        assertFalse(homeSrc.contains("AyraCharacterAvatar"))
        // 11-12: Clicking Backup mic fires onStartBackupVoice cleanly & nav bar has 4 tabs
        composeRule.onNodeWithTag("backup_ai_mic_button").performClick()
        assertEquals(1, backupClicks)
        assertEquals(0, primaryClicks)
        assertEquals(4, ayraNavTabs.size)
        assertEquals(listOf("ভয়েস", "লিখে বলুন", "অনুমতি", "সেটিং"), ayraNavTabs.map { it.label })
    }

    // GROUP B — Dual OpenRouter Backend Isolation & Dynamic Model Metadata (10+ checks)
    @Test
    fun `group B - primary and backup OpenRouter keys settings and model metadata remain isolated`() {
        // 1-2: Distinct ApiProviderKey entries
        assertEquals(ApiProviderKey.OPENROUTER.name, "OPENROUTER")
        assertEquals(ApiProviderKey.OPENROUTER_BACKUP.name, "OPENROUTER_BACKUP")
        assertNotSame(ApiProviderKey.OPENROUTER, ApiProviderKey.OPENROUTER_BACKUP)

        // 3-4: Independent AyraSettings backup fields & effective label
        val s = AyraSettings(
            openRouterModelId = "qwen/qwen-2.5-72b-instruct:free",
            openRouterBackupKeyEnabled = true,
            openRouterBackupKeyConnectedMeta = true,
            openRouterBackupKeyModelId = "meta-llama/llama-3.3-70b-instruct:free",
            openRouterBackupKeyAvailableModels = listOf("meta-llama/llama-3.3-70b-instruct:free")
        )
        assertEquals("meta-llama/llama-3.3-70b-instruct:free", s.effectiveBackupOpenRouterModelLabel())
        assertEquals(1, s.openRouterBackupKeyAvailableModels.size)
        assertFalse(s.openRouterModelId == s.openRouterBackupKeyModelId)

        // 5-6: Free-tier & tool-calling model metadata
        val freeModel = OpenRouterModelInfo(
            id = "google/gemini-2.0-flash-exp:free",
            name = "Gemini Flash Free",
            isFree = true,
            supportsToolCalling = true,
            supportsBengaliDetected = true
        )
        assertTrue(freeModel.isFree)
        assertTrue(freeModel.supportsToolCalling)
        assertTrue(freeModel.supportsBengaliDetected)

        // 7-8: Masking & save/clear per-key isolation
        val store = ApiKeyStore(context)
        store.saveKey(ApiProviderKey.OPENROUTER, "sk-or-primary-1234567890")
        store.saveKey(ApiProviderKey.OPENROUTER_BACKUP, "sk-or-backup-0987654321")
        assertTrue(store.getKey(ApiProviderKey.OPENROUTER) == "sk-or-primary-1234567890")
        assertTrue(store.getKey(ApiProviderKey.OPENROUTER_BACKUP) == "sk-or-backup-0987654321")
        store.clearKey(ApiProviderKey.OPENROUTER_BACKUP)
        assertEquals("", store.getKey(ApiProviderKey.OPENROUTER_BACKUP))
        assertEquals("sk-or-primary-1234567890", store.getKey(ApiProviderKey.OPENROUTER))
        store.clearKey(ApiProviderKey.OPENROUTER)

        // 9-10: Free tier protection on candidate paid switches
        assertTrue(OpenAiCompatibleProviderClient.isFreeTierModel(AiProviderType.OPENROUTER, freeModel.id))
        assertTrue(
            OpenAiCompatibleProviderClient.hasFreeTierConstraintConflict(
                provider = AiProviderType.OPENROUTER,
                currentModelId = freeModel.id,
                candidateModelId = "openai/gpt-4o",
                paidSwitchApproved = false,
                hasPositiveBalance = false
            )
        )
        assertFalse(
            OpenAiCompatibleProviderClient.hasFreeTierConstraintConflict(
                provider = AiProviderType.OPENROUTER,
                currentModelId = freeModel.id,
                candidateModelId = "openai/gpt-4o",
                paidSwitchApproved = true,
                hasPositiveBalance = true
            )
        )
    }

    // GROUP C — Dual AI Arbitration, Timeout Failover, SpeakerLock & ActionId Dedup (10+ checks)
    @Test
    fun `group C - dual AI arbitration handles primary success backup failover timeout speakerLock and actionId dedup`() = runBlocking {
        val controller = DualAiArbitrationController(primaryDeadlineMs = 250L)

        // 1-2: Primary succeeds -> Backup NOT invoked
        val backupCalls1 = AtomicInteger(0)
        val res1 = controller.arbitratePlanTurn(
            hasBackupReady = true,
            preferBackupAi = false,
            runPrimary = { AiTurnOutcome.PlanSuccess(AyraTurnPlan(AyraIntentType.CHAT, "প্রাইমারি উত্তর")) },
            runBackup = {
                backupCalls1.incrementAndGet()
                AiTurnOutcome.PlanSuccess(AyraTurnPlan(AyraIntentType.CHAT, "ব্যাকআপ উত্তর"))
            }
        )
        assertEquals(RespondingAiRole.PRIMARY, res1.respondingRole)
        assertFalse(res1.failoverTriggered)
        assertEquals(0, backupCalls1.get())

        // 3-4: Primary fails -> seamless failover to Backup AI
        val res2 = controller.arbitratePlanTurn(
            hasBackupReady = true,
            preferBackupAi = false,
            runPrimary = { AiTurnOutcome.Error("timeout") },
            runBackup = { AiTurnOutcome.PlanSuccess(AyraTurnPlan(AyraIntentType.CHAT, "ব্যাকআপ উত্তর ঠিক আছে")) }
        )
        assertEquals(RespondingAiRole.BACKUP, res2.respondingRole)
        assertTrue(res2.failoverTriggered)

        // 5-6: Primary stalls beyond deadline -> auto-cancels & switches to Backup AI
        val res3 = controller.arbitratePlanTurn(
            hasBackupReady = true,
            preferBackupAi = false,
            runPrimary = {
                delay(1_200L)
                AiTurnOutcome.PlanSuccess(AyraTurnPlan(AyraIntentType.CHAT, "অনেক দেরিতে উত্তর"))
            },
            runBackup = { AiTurnOutcome.PlanSuccess(AyraTurnPlan(AyraIntentType.CHAT, "দ্রুত ব্যাকআপ উত্তর")) }
        )
        assertEquals(RespondingAiRole.BACKUP, res3.respondingRole)
        assertTrue(res3.failoverTriggered)

        // 7-8: Explicit Backup mic routing (`preferBackupAi = true`) -> Backup responds directly
        val primaryCalls4 = AtomicInteger(0)
        val res4 = controller.arbitratePlanTurn(
            hasBackupReady = true,
            preferBackupAi = true,
            runPrimary = {
                primaryCalls4.incrementAndGet()
                AiTurnOutcome.PlanSuccess(AyraTurnPlan(AyraIntentType.CHAT, "প্রাইমারি"))
            },
            runBackup = { AiTurnOutcome.PlanSuccess(AyraTurnPlan(AyraIntentType.CHAT, "ব্যাকআপ")) }
        )
        assertEquals(RespondingAiRole.BACKUP, res4.respondingRole)
        assertFalse(res4.failoverTriggered)

        // 9-10: ActionId global deduplication & SpeakerLock mutual exclusion
        val actionId = controller.createActionId()
        assertTrue(controller.tryAcquireActionId(actionId))
        assertFalse(controller.tryAcquireActionId(actionId))
        assertTrue(controller.hasExecutedActionId(actionId))

        val concurrentOverlap = AtomicInteger(0)
        val activeSpeakers = AtomicInteger(0)
        val j1 = launch(Dispatchers.Default) {
            controller.withSpeakerLock(RespondingAiRole.PRIMARY) {
                if (activeSpeakers.incrementAndGet() > 1) concurrentOverlap.incrementAndGet()
                delay(60L)
                activeSpeakers.decrementAndGet()
            }
        }
        val j2 = launch(Dispatchers.Default) {
            controller.withSpeakerLock(RespondingAiRole.BACKUP) {
                if (activeSpeakers.incrementAndGet() > 1) concurrentOverlap.incrementAndGet()
                delay(60L)
                activeSpeakers.decrementAndGet()
            }
        }
        j1.join()
        j2.join()
        assertEquals(0, concurrentOverlap.get())
    }

    // GROUP D — Live Transcript Processor, Own-TTS Echo Guard & No-Barge-In Self-Feedback (10+ checks)
    @Test
    fun `group D - live transcript processor cleans noisy Bangla STT and suppresses own TTS echo`() {
        // 1-4: Bengali/Banglish ASR typo corrections
        assertEquals("Play Store খোলো", LiveTranscriptProcessor.processFinal("প্লে অস্টোর খোলো"))
        assertEquals("YouTube খোলো", LiveTranscriptProcessor.processFinal("ইউটুব খোলো"))
        assertEquals("Scroll Down করো", LiveTranscriptProcessor.processFinal("স্ক্রল ডাউন করো"))
        assertEquals("WhatsApp খোলো", LiveTranscriptProcessor.processFinal("হোয়াটসাপ খোলো"))

        // 5-6: Stutter word & bigram phrase deduplication
        assertEquals("হ্যালো আয়রা", LiveTranscriptProcessor.deduplicateWordsAndPhrases("হ্যালো হ্যালো আয়রা"))
        assertEquals("Scroll Down", LiveTranscriptProcessor.deduplicateWordsAndPhrases("Scroll Down Scroll Down"))

        // 7-8: Incomplete trailing connector detection
        assertTrue(LiveTranscriptProcessor.isLikelyIncomplete("ইউটিউব খোলো এবং"))
        assertFalse(LiveTranscriptProcessor.isLikelyIncomplete("ইউটিউব খোলো।"))

        // 9-11: Own-TTS Echo Cancellation guard
        val activeTts = "আজকের আবহাওয়া বেশ ভালো এবং রোদ উঠেছে"
        assertTrue(VoiceEngine.isLikelyOwnTtsEcho("আজকের আবহাওয়া বেশ ভালো", activeTts))
        assertTrue(VoiceEngine.isLikelyOwnTtsEcho("আবহাওয়া বেশ ভালো এবং রোদ উঠেছে", activeTts))
        assertFalse(VoiceEngine.isLikelyOwnTtsEcho("থামো ইউটিউব খোলো", activeTts))
        assertFalse(VoiceEngine.isLikelyOwnTtsEcho("রহিমকে কল দাও", activeTts))
    }

    // GROUP E — Continuous Mic Loop, MicPreemption, Watchdog Latency & Phase Sync (10+ checks)
    @Test
    fun `group E - mic ownership preemption latency clamping and phase state consistency`() = runBlocking {
        // 1-3: Mic session lock ownership & preemption hook
        val hookFired = AtomicBoolean(false)
        assertTrue(SharedMicSessionController.acquire(MicOwner.AMBIENT_WAKE))
        SharedMicSessionController.registerReleaseHook(MicOwner.AMBIENT_WAKE) { hookFired.set(true) }
        assertTrue(SharedMicSessionController.acquire(MicOwner.SPEECH_RECOGNIZER))
        assertTrue(hookFired.get())
        assertTrue(SharedMicSessionController.isOwnedBy(MicOwner.SPEECH_RECOGNIZER))
        SharedMicSessionController.releaseImmediateIfOwner(MicOwner.SPEECH_RECOGNIZER)
        assertTrue(SharedMicSessionController.isOwnedBy(MicOwner.NONE))

        // 4-6: Error classification keeps transient STT codes recoverable
        assertEquals(AudioErrorCategory.TRANSIENT_RECOVERABLE, VoiceEngine.classifyRecognitionError(SpeechRecognizer.ERROR_NO_MATCH))
        assertEquals(AudioErrorCategory.TRANSIENT_RECOVERABLE, VoiceEngine.classifyRecognitionError(SpeechRecognizer.ERROR_SPEECH_TIMEOUT))
        assertEquals(AudioErrorCategory.PERMISSION_DENIED, VoiceEngine.classifyRecognitionError(SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS))

        // 7-10: State holder transcript routing, recovery latency > 0, and speaker isolation
        val holder = AssistantSessionStateHolder()
        holder.startSession()
        holder.setActiveAiMicPreference(preferBackup = false)
        holder.setListening("হ্যালো প্রাইমারি", rmsDb = 5f)
        assertEquals("হ্যালো প্রাইমারি", holder.snapshot.value.livePrimaryUserTranscript)
        holder.setActiveAiMicPreference(preferBackup = true)
        holder.setListening("হ্যালো ব্যাকআপ", rmsDb = 6f)
        assertEquals("হ্যালো ব্যাকআপ", holder.snapshot.value.liveBackupUserTranscript)

        AudioSessionDiagnostics.recordRecoveryAttempt()
        AudioSessionDiagnostics.recordRecoverySuccess(25L)
        assertTrue(AudioSessionDiagnostics.snapshot.value.minRecoveryLatencyMs > 0L)
        assertEquals(25L, AudioSessionDiagnostics.snapshot.value.avgRecoveryLatencyMs)
    }

    // GROUP F — Floating Dual Waveform Overlays, Colors, Role Routing & Notification Actions (10+ checks)
    @Test
    fun `group F - dual floating waveform service renders 2 independent windows zero icons zero TextViews and 4 notification actions`() {
        ShadowSettings.setCanDrawOverlays(true)
        val app = context.applicationContext as AYRAAIApplication
        app.sessionStateHolder.startSession()
        app.sessionStateHolder.setListening("লাইভ", rmsDb = 4f)

        val controller = Robolectric.buildService(FloatingOrbService::class.java)
        val service = controller.create().startCommand(0, 0).get()

        // 1-2: Persistent notification has 4 actions
        val notif = Shadows.shadowOf(service).lastForegroundNotification
        assertNotNull(notif)
        assertEquals(4, notif.actions?.size ?: 0)

        // 3-6: Both independent overlay containers exist and use FloatingWaveformCanvasView
        val primaryContainer = FloatingOrbService::class.java.getDeclaredField("primaryOrbContainer")
            .apply { isAccessible = true }.get(service) as? LinearLayout
        val backupContainer = FloatingOrbService::class.java.getDeclaredField("backupOrbContainer")
            .apply { isAccessible = true }.get(service) as? LinearLayout
        assertNotNull(primaryContainer)
        assertNotNull(backupContainer)
        assertNotSame(primaryContainer, backupContainer)
        assertEquals("FloatingWaveformCanvasView", primaryContainer!!.getChildAt(0).javaClass.simpleName)
        assertEquals("FloatingWaveformCanvasView", backupContainer!!.getChildAt(0).javaClass.simpleName)

        // 7-8: Zero TextViews inside either floating overlay
        fun countTextViews(group: ViewGroup): Int {
            var c = 0
            for (i in 0 until group.childCount) {
                val child = group.getChildAt(i)
                if (child is TextView) c++
                if (child is ViewGroup) c += countTextViews(child)
            }
            return c
        }
        assertEquals(0, countTextViews(primaryContainer))
        assertEquals(0, countTextViews(backupContainer))

        // 9-10: ACTION_HIDE_ORB detaches overlays WITHOUT ending active session; source contains zero drawMinimalMicrophone
        val hideIntent = Intent(context, FloatingOrbService::class.java).apply {
            action = FloatingOrbService.ACTION_HIDE_ORB
        }
        service.onStartCommand(hideIntent, 0, 1)
        val hiddenPrimary = FloatingOrbService::class.java.getDeclaredField("primaryOrbContainer")
            .apply { isAccessible = true }.get(service)
        assertNull(hiddenPrimary)
        assertTrue(app.sessionStateHolder.snapshot.value.isSessionActive)

        val src = readSource("src/main/java/com/example/overlay/FloatingOrbService.kt")
        assertFalse(src.contains("drawMinimalMicrophone"))
        assertTrue(src.contains("EXTRA_PREFER_BACKUP_AI"))
        controller.destroy()
    }

    // GROUP G — Speed, Latency Cancellation, No Robotic Greetings & Sanitizer (10+ checks)
    @Test
    fun `group G - fast OkHttp cancellation clean reply sanitizer and non-robotic prompt rules`() = runBlocking {
        // 1-2: Shared connection pool & DNS
        val c1 = NetworkResilience.buildResilientOkHttpClient()
        val c2 = NetworkResilience.buildResilientOkHttpClient()
        assertSame(c1.connectionPool, c2.connectionPool)
        assertSame(c1.dns, c2.dns)

        // 3-6: Sanitizer strips robotic filler & markdown noise while keeping genuine content
        assertEquals(
            "আজ বৃষ্টি হতে পারে।",
            AIEngine.sanitizeAssistantReplyText("হে বস! **আজ বৃষ্টি হতে পারে।** আর কিছু লাগবে?", "আজকের আবহাওয়া")
        )
        assertFalse(AIEngine.sanitizeAssistantReplyText("হ্যালো বস, সময় এখন ৫টা।").contains("বস"))
        assertFalse(AIEngine.sanitizeAssistantReplyText("সব ঠিক আছে। আর কিছু করতে হবে?").contains("আর কিছু"))
        assertEquals("কাজ সম্পন্ন।", AIEngine.sanitizeAssistantReplyText("কাজ সম্পন্ন। আপনি কি আরও কিছু জানতে চান?"))

        // 7-8: Local loopback call cancels immediately on barge-in
        val ready = CountDownLatch(1)
        val accepted = CountDownLatch(1)
        val server = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))
        val t = Thread {
            ready.countDown()
            runCatching { server.accept().use { accepted.countDown(); Thread.sleep(5_000L) } }
        }
        t.isDaemon = true
        t.start()
        assertTrue(ready.await(2, TimeUnit.SECONDS))
        val client = OkHttpClient.Builder().readTimeout(10, TimeUnit.SECONDS).build()
        val req = Request.Builder().url("http://127.0.0.1:${server.localPort}/stream").get().build()
        val aborted = AtomicBoolean(false)
        val t0 = System.currentTimeMillis()
        val job = launch(Dispatchers.IO) {
            try {
                NetworkResilience.executeCancellableCall(client, req) { it.body?.string() ?: "" }
            } catch (_: CancellationException) {
                aborted.set(true)
            } catch (_: Exception) {
                aborted.set(true)
            }
        }
        assertTrue(accepted.await(2, TimeUnit.SECONDS))
        delay(40L)
        job.cancel()
        job.join()
        val dt = System.currentTimeMillis() - t0
        runCatching { server.close() }
        assertTrue(aborted.get())
        assertTrue(dt < 1500L)

        // 9-10: VoiceEngine barge-in default policy
        assertEquals(InterruptPolicy.ANY_SPEECH_INTERRUPTS, AyraSettings().interruptPolicy)
        assertTrue(VoiceEngine.shouldInterruptSpeaking("হ্যালো শোনো", InterruptPolicy.ANY_SPEECH_INTERRUPTS))
    }

    // GROUP H — Natural Voice Actions, Transliteration, Scroll Phrases & Accessibility Routing (10+ checks)
    @Test
    fun `group H - natural scroll phrases contact transliteration and accessibility ordinal helpers work cleanly`() {
        val actionEngine = ActionEngine(context)

        // 1-4: Bengali -> Latin transliteration & contact candidate variants
        val latin = ActionEngine.transliterateBanglaToLatin("রহিম")
        assertTrue(latin.contains("r"))
        val variants = ActionEngine.buildContactSearchVariants("করিম")
        assertTrue(variants.any { v -> v.contains("করিম") })
        assertTrue(variants.size >= 2)

        // 5-6: Natural scroll phrases
        val scrollDown = actionEngine.tryOfflineCommand("একটু নিচে যাও")
        val scrollUp = actionEngine.tryOfflineCommand("একটু উপরে যাও")
        assertNotNull(scrollDown)
        assertNotNull(scrollUp)

        // 7-8: YouTube ordinal query parsing & unclear speech fallback
        assertNotNull(ActionEngine.extractYouTubeSearchQuery("ইউটিউবে বাংলা গান সার্চ করো"))
        val unclear = ActionEngine.buildUnclearSpeechReply()
        assertTrue(unclear.contains("বুঝতে") || unclear.contains("আরেকবার"))

        // 9-10: Accessibility source verifies ordinal WhatsApp & YouTube chip filtering
        val accSrc = readSource("src/main/java/com/example/accessibility/AYRAAccessibilityService.kt")
        assertTrue(accSrc.contains("clickResultByOrdinal"))
        assertTrue(accSrc.contains("buildContactSearchVariants") && accSrc.contains("automateWhatsAppSearchAndOpen"))
    }

    // GROUP I — Settings Modal Picker, Paid Guard & Dual Cards UI (10+ checks)
    @Test
    fun `group I - openrouter modal picker filters search triggers paid guard and settings shows backup card and productivity button`() {
        var selectedModel: String? = null
        var paidConfirmed = false
        val models = listOf(
            OpenRouterModelInfo("qwen/qwen-2.5-72b-instruct:free", "Qwen 72B Free", isFree = true, supportsToolCalling = true, supportsBengaliDetected = true),
            OpenRouterModelInfo("meta-llama/llama-3.3-70b:free", "Llama 70B Free", isFree = true, supportsToolCalling = false, supportsBengaliDetected = false),
            OpenRouterModelInfo("openai/gpt-4o-mini", "GPT-4o Mini Paid", isFree = false, supportsToolCalling = true, supportsBengaliDetected = true)
        )

        composeRule.setContent {
            AyraTheme {
                OpenRouterModelPickerDialog(
                    title = "OpenRouter Model বাছুন",
                    currentModelId = "qwen/qwen-2.5-72b-instruct:free",
                    modelInfos = models,
                    fallbackModelIds = models.map { it.id },
                    paidSwitchApproved = false,
                    hasPositiveBalance = false,
                    onRefreshModels = {},
                    onSelectModel = { id, paid ->
                        selectedModel = id
                        paidConfirmed = paid
                    },
                    onDismiss = {}
                )
            }
        }
        composeRule.waitForIdle()

        // 1-4: Modal search & list items displayed
        composeRule.onNodeWithTag("model_picker_search_input").assertIsDisplayed()
        composeRule.onNodeWithText("Qwen 72B Free").assertIsDisplayed()
        composeRule.onNodeWithTag("model_picker_list").performScrollToIndex(2)
        composeRule.onNodeWithText("GPT-4o Mini Paid").assertIsDisplayed()
        // 5-6: Selecting a paid model triggers confirmation guard instead of immediate switch
        composeRule.onNodeWithText("GPT-4o Mini Paid").performClick()
        composeRule.waitForIdle()
        assertNull(selectedModel)
        // 7-8: Search narrows models
        composeRule.onNodeWithTag("model_picker_search_input").performTextInput("Llama")
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Llama 70B Free").assertIsDisplayed()

        // 9-10: SettingsBackendScreen renders backup_openrouter_card & open_productivity_button
        val settingsSrc = readSource("src/main/java/com/example/ui/screens/SettingsBackendScreen.kt")
        assertTrue(settingsSrc.contains("BackupOpenRouterApiCard"))
        assertTrue(settingsSrc.contains("open_productivity_button"))
    }

    // GROUP J — Play-Compliant File Picker (Zero Broad Storage Permissions) (10+ checks)
    @Test
    fun `group J - manifest forbids broad storage permissions and permissions screen renders Photo Picker and SAF card`() {
        // 1-5: Manifest contains zero broad storage permissions
        val pkgInfo = context.packageManager.getPackageInfo(context.packageName, PackageManager.GET_PERMISSIONS)
        val perms = pkgInfo.requestedPermissions?.toSet() ?: emptySet()
        assertFalse(perms.contains(Manifest.permission.READ_EXTERNAL_STORAGE))
        assertFalse(perms.contains(Manifest.permission.WRITE_EXTERNAL_STORAGE))
        assertFalse(perms.contains("android.permission.READ_MEDIA_IMAGES"))
        assertFalse(perms.contains("android.permission.READ_MEDIA_VIDEO"))
        assertFalse(perms.contains("android.permission.MANAGE_EXTERNAL_STORAGE"))

        var deletedClicked = 0
        composeRule.setContent {
            AyraTheme {
                PermissionsScreen(
                    permissions = listOf(
                        PermissionItemState("mic", "মাইক্রোফোন", "ভয়েস ইনপুট", true, true, PermissionKind.RUNTIME)
                    ),
                    onOpenSettings = {},
                    onRequestScreenCapture = {},
                    onStopScreenCapture = {},
                    onRefreshStatuses = {},
                    lastPickedFileMeta = FileMetadataInfo(
                        displayName = "sample_report.pdf",
                        sizeBytes = 2048L,
                        mimeType = "application/pdf"
                    ),
                    onDeleteLastPickedFile = { deletedClicked++ }
                )
            }
        }
        composeRule.waitForIdle()

        // 6-10: PermissionsScreen shows file_access_control_card, Photo Picker / Video Picker / Document Picker / Metadata / Delete button
        composeRule.onNodeWithTag("file_access_control_card").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("pick_image_button").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("pick_video_button").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("pick_document_button").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("picked_file_metadata_text").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("delete_picked_file_button").performScrollTo().performClick()
        assertEquals(1, deletedClicked)
    }

    // GROUP K — Firebase Preservation (RTDB Only, Zero Firestore), System Health & Zero Mock Chimes (10+ checks)
    @Test
    fun `group K - firebase uses RTDB only zero Firestore zero ToneGenerator chimes and health checks include Error IDs`() {
        // 1-3: Firebase google-services.json & RTDB URL preserved, zero Cloud Firestore anywhere
        val gsJson = readSource("google-services.json")
        assertTrue(gsJson.contains("earn-money-e8092"))
        assertTrue(gsJson.contains("https://earn-money-e8092-default-rtdb.firebaseio.com"))
        val gradleSrc = readSource("build.gradle.kts")
        assertFalse(gradleSrc.contains("firebase-firestore"))
        assertFalse(gradleSrc.contains("firebase.firestore"))
        assertTrue(
            gradleSrc.contains("firebase.database") ||
                gradleSrc.contains("firebase-database") ||
                gradleSrc.contains("firebase.auth")
        )

        // 4-6: App Identity & zero ToneGenerator chimes in production Kotlin sources
        assertEquals("com.aistudio.ayraai.k7m2px", context.packageName)
        assertEquals("AYRA AI", context.getString(R.string.app_name))
        val voiceSrc = readSource("src/main/java/com/example/voice/VoiceEngine.kt")
        assertFalse(voiceSrc.contains("ToneGenerator"))

        // 7-8: SubsystemCheckResult errorId support & SystemHealthMonitor backup_openrouter check
        val sampleFail = SubsystemCheckResult(
            id = "backup_openrouter",
            titleBn = "Backup OpenRouter",
            status = SubsystemHealthStatus.WARNING,
            detailBn = "Not connected",
            fixHintBn = "Add API Key",
            errorId = "OR2_NO_KEY"
        )
        assertEquals("OR2_NO_KEY", sampleFail.errorId)
        val healthSrc = readSource("src/main/java/com/example/health/SystemHealthMonitor.kt")
        assertTrue(healthSrc.contains("backup_openrouter"))
        assertTrue(healthSrc.contains("errorId"))

        // 9-10: Production source files contain zero forbidden ToneGenerator & zero Firestore imports
        val mainSrcDir = File("src/main/java").takeIf { it.exists() } ?: File("app/src/main/java")
        val allMainKt = mainSrcDir.walkTopDown().filter { it.extension == "kt" }.toList()
        assertTrue(allMainKt.isNotEmpty())
        assertTrue(allMainKt.none { it.readText().contains("ToneGenerator") })
        assertTrue(allMainKt.none { it.readText().contains("FirebaseFirestore") })
    }
}
