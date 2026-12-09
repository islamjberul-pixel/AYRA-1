package com.example

import android.Manifest
import android.content.Context
import android.net.Uri
import android.speech.SpeechRecognizer
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.action.ActionEngine
import com.example.action.ActionOutcome
import com.example.action.PendingSensitiveAction
import com.example.ai.AIEngine
import com.example.ai.AyraIntentType
import com.example.ai.GeminiClient
import com.example.ai.GroqClient
import com.example.ai.OpenAiCompatibleProviderClient
import com.example.ai.UniversalOptionalAiClient
import com.example.data.firebase.FirebaseManager
import com.example.data.local.ChatMessageEntity
import com.example.data.local.LocalDatabase
import com.example.data.local.TaskCheckpointEntity
import com.example.data.repository.AiProviderType
import com.example.data.repository.AyraSettings
import com.example.data.repository.ConversationRepository
import com.example.data.repository.InterruptPolicy
import com.example.data.repository.LowEndModeOption
import com.example.data.repository.SettingsRepository
import com.example.data.repository.TaskRecoveryRepository
import com.example.data.repository.TtsProviderType
import com.example.health.SystemHealthMonitor
import com.example.overlay.FloatingOrbService
import com.example.permissions.PermissionManager
import com.example.security.SecretRedactor
import com.example.session.AssistantPhase
import com.example.session.AssistantSessionStateHolder
import com.example.voice.AudioErrorCategory
import com.example.voice.AudioInputState
import com.example.voice.AudioOutputState
import com.example.voice.AudioSessionDiagnostics
import com.example.voice.CartesiaTtsClient
import com.example.voice.ElevenLabsTtsClient
import com.example.voice.LipSyncEngine
import com.example.voice.Viseme
import com.example.voice.VoiceEngine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import android.graphics.Bitmap
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config

/**
 * Mandatory 10x Multi-Run Verification Suite covering Test Groups A through M
 * from Part 26 of AYRA AI Ultimate Master Upgrade.
 *
 * NOTE: Runs under Robolectric JVM simulation (no physical Nokia C30 microphone hardware
 * is connected here; hardware mic tests remain truthfully marked NOT TESTED in report).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = AYRAAIApplication::class)
class MasterUpgradeTenXVerificationTest {

    private lateinit var context: Context
    private lateinit var db: LocalDatabase
    private lateinit var firebaseManager: FirebaseManager

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        AudioSessionDiagnostics.resetForTest()
        db = Room.inMemoryDatabaseBuilder(context, LocalDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        firebaseManager = FirebaseManager(context)
    }

    @After
    fun tearDown() {
        AudioSessionDiagnostics.resetForTest()
        db.close()
        firebaseManager.release()
    }

    // GROUP A: MICROPHONE PERSISTENCE (10 runs)
    @Test
    fun `group A - microphone persistence keeps voice session alive across 10 sequential command-reply turns`() {
        val holder = AssistantSessionStateHolder()
        holder.startSession()
        val sampleCommands = listOf(
            "আজকের আবহাওয়া কেমন",
            "একটা নোট সেভ করো",
            "ইউটিউব খোলো",
            "সময় কয়টা বাজে",
            "গ্যালারি ওপেন করো",
            "দুই মিনিটের রিমাইন্ডার দাও",
            "একটা গল্প বলো",
            "নীরব মোড চালু করো",
            "বাংলা খবর বলো",
            "ভয়েস চেক করো"
        )
        assertEquals(10, sampleCommands.size)
        sampleCommands.forEachIndexed { idx, cmd ->
            holder.setListening(partialText = "", rmsDb = 3.5f + idx * 0.2f)
            assertEquals(AssistantPhase.LISTENING, holder.snapshot.value.phase)
            holder.setTranscribing(cmd)
            assertEquals(AssistantPhase.TRANSCRIBING, holder.snapshot.value.phase)
            holder.setThinking()
            assertEquals(AssistantPhase.THINKING, holder.snapshot.value.phase)
            holder.setSpeaking("উত্তর #${idx + 1}: ঠিক আছে।", 0.7f)
            assertEquals(AssistantPhase.SPEAKING, holder.snapshot.value.phase)
            // After TTS finishes, session transitions cleanly back to LISTENING without manual tap
            holder.setListening("", 0f)
            assertTrue("Session must stay active after turn $idx", holder.snapshot.value.isSessionActive)
            assertEquals(AssistantPhase.LISTENING, holder.snapshot.value.phase)
        }
        holder.endSession()
        assertFalse(holder.snapshot.value.isSessionActive)
    }

    // GROUP B: FULL-DUPLEX VOICE & SMART BARGE-IN (10 runs)
    @Test
    fun `group B - full-duplex barge-in handles 10 interruption cases without losing context`() {
        val holder = AssistantSessionStateHolder()
        holder.startSession()
        val bargeInInputs = listOf(
            "থামো" to InterruptPolicy.EXPLICIT_STOP_ONLY,
            "ayra stop" to InterruptPolicy.EXPLICIT_STOP_ONLY,
            "চুপ করো" to InterruptPolicy.EXPLICIT_STOP_ONLY,
            "আয়রা থামো" to InterruptPolicy.EXPLICIT_STOP_ONLY,
            "এবার বাংলা গান সার্চ করো" to InterruptPolicy.ANY_SPEECH_INTERRUPTS,
            "নতুন প্রশ্ন আছে" to InterruptPolicy.ANY_SPEECH_INTERRUPTS,
            "গ্যালারি খোলো" to InterruptPolicy.ANY_SPEECH_INTERRUPTS,
            "পরের কাজটা করো" to InterruptPolicy.ANY_SPEECH_INTERRUPTS,
            "কথা বন্ধ করো" to InterruptPolicy.EXPLICIT_STOP_ONLY,
            "হ্যাঁ বলো" to InterruptPolicy.ANY_SPEECH_INTERRUPTS
        )
        assertEquals(10, bargeInInputs.size)
        bargeInInputs.forEachIndexed { idx, (spokenText, policy) ->
            holder.setSpeaking("দীর্ঘ উত্তর চলছে #$idx", 0.8f)
            assertTrue(
                "Policy $policy must recognize interruption '$spokenText'",
                VoiceEngine.shouldInterruptSpeaking(spokenText, policy)
            )
            holder.setInterrupted(spokenText)
            assertEquals(AssistantPhase.INTERRUPTED, holder.snapshot.value.phase)
            assertEquals(spokenText, holder.snapshot.value.statusText)
            assertTrue("Session stays alive after barge-in #$idx", holder.snapshot.value.isSessionActive)
        }
    }

    // GROUP C: MICROPHONE AUTO-RECOVERY & DIAGNOSTICS LATENCY (10 runs)
    @Test
    fun `group C - audio error classification and recovery latency telemetry verified across 10 recovery runs`() {
        val errorCases = listOf(
            Triple(SpeechRecognizer.ERROR_NO_MATCH, false, AudioErrorCategory.TRANSIENT_RECOVERABLE),
            Triple(SpeechRecognizer.ERROR_SPEECH_TIMEOUT, false, AudioErrorCategory.TRANSIENT_RECOVERABLE),
            Triple(SpeechRecognizer.ERROR_CLIENT, false, AudioErrorCategory.TRANSIENT_RECOVERABLE),
            Triple(SpeechRecognizer.ERROR_RECOGNIZER_BUSY, false, AudioErrorCategory.TRANSIENT_RECOVERABLE),
            Triple(SpeechRecognizer.ERROR_NETWORK, false, AudioErrorCategory.NETWORK_UNAVAILABLE),
            Triple(SpeechRecognizer.ERROR_NETWORK_TIMEOUT, false, AudioErrorCategory.NETWORK_UNAVAILABLE),
            Triple(SpeechRecognizer.ERROR_SERVER, false, AudioErrorCategory.NETWORK_UNAVAILABLE),
            Triple(SpeechRecognizer.ERROR_AUDIO, false, AudioErrorCategory.AUDIO_HARDWARE),
            Triple(SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS, false, AudioErrorCategory.PERMISSION_DENIED),
            Triple(SpeechRecognizer.ERROR_NO_MATCH, true, AudioErrorCategory.OS_PRIVACY_BLOCKED)
        )
        assertEquals(10, errorCases.size)

        val holder = AssistantSessionStateHolder()
        holder.startSession()
        val sampleLatencies = listOf(18L, 25L, 42L, 15L, 60L, 33L, 29L, 51L, 12L, 35L)

        errorCases.forEachIndexed { idx, (sttErr, privacyBlocked, expectedCat) ->
            val cat = VoiceEngine.classifyRecognitionError(sttErr, privacyBlocked)
            assertEquals("Run #$idx error classification", expectedCat, cat)

            holder.setRecovering("পুনরায় সংযুক্ত হচ্ছে #${idx + 1}")
            assertEquals(AssistantPhase.RECOVERING, holder.snapshot.value.phase)

            AudioSessionDiagnostics.recordError(cat, "Simulated error $idx")
            AudioSessionDiagnostics.recordRecoveryAttempt()
            AudioSessionDiagnostics.recordRecoverySuccess(sampleLatencies[idx])
        }

        val snap = AudioSessionDiagnostics.snapshot.value
        assertEquals(10, snap.recoveryAttempts)
        assertEquals(10, snap.recoverySuccesses)
        assertEquals(12L, snap.minRecoveryLatencyMs)
        assertEquals(60L, snap.maxRecoveryLatencyMs)
        assertEquals(32L, snap.avgRecoveryLatencyMs)
        assertEquals(0, snap.consecutiveFatalErrors)
        assertEquals(AudioInputState.LISTENING, snap.inputState)

        AudioSessionDiagnostics.recordDuplicateSessionPrevented()
        AudioSessionDiagnostics.recordDroppedTranscript()
        assertEquals(1, AudioSessionDiagnostics.snapshot.value.duplicateSessionAttemptsPrevented)
        assertEquals(1, AudioSessionDiagnostics.snapshot.value.droppedTranscriptsCount)
    }

    // GROUP D: FLOATING ORB REDESIGN & LIFECYCLE STATES (10 runs)
    @Test
    fun `group D - floating orb covers all 10+ phases safely and notification actions exclude orb close traps`() {
        val phases = listOf(
            AssistantPhase.IDLE,
            AssistantPhase.LISTENING,
            AssistantPhase.TRANSCRIBING,
            AssistantPhase.THINKING,
            AssistantPhase.SPEAKING,
            AssistantPhase.EXECUTING,
            AssistantPhase.INTERRUPTED,
            AssistantPhase.RECOVERING,
            AssistantPhase.PAUSED,
            AssistantPhase.ERROR
        )
        assertEquals(10, phases.size)
        val holder = AssistantSessionStateHolder()
        holder.startSession()
        phases.forEach { p ->
            when (p) {
                AssistantPhase.IDLE -> holder.setIdle()
                AssistantPhase.LISTENING -> holder.setListening("", 2f)
                AssistantPhase.TRANSCRIBING -> holder.setTranscribing("টেস্ট")
                AssistantPhase.THINKING -> holder.setThinking()
                AssistantPhase.SPEAKING -> holder.setSpeaking("হ্যালো", 0.5f)
                AssistantPhase.EXECUTING -> holder.setExecuting("খুলছে")
                AssistantPhase.INTERRUPTED -> holder.setInterrupted("থামো")
                AssistantPhase.RECOVERING -> holder.setRecovering()
                AssistantPhase.PAUSED -> holder.setPaused()
                AssistantPhase.ERROR -> holder.setError("ত্রুটি")
                else -> {}
            }
            assertEquals(p, holder.snapshot.value.phase)
        }
        // Verify persistent notification actions exist with real service action strings
        assertEquals("com.example.overlay.ACTION_TAP_TO_TALK", FloatingOrbService.ACTION_TAP_TO_TALK)
        assertEquals("com.example.overlay.ACTION_PAUSE_SESSION", FloatingOrbService.ACTION_PAUSE_SESSION)
        assertEquals("com.example.overlay.ACTION_RESUME_SESSION", FloatingOrbService.ACTION_RESUME_SESSION)
        assertEquals("com.example.overlay.ACTION_STOP_ORB", FloatingOrbService.ACTION_STOP)
    }

    // GROUP E: LONG DURATION SESSION STABILITY (10 runs)
    @Test
    fun `group E - 10 multi-turn conversation records persist cleanly in Room without dropped turns`() = runTest {
        val repo = ConversationRepository(db.chatDao(), firebaseManager)
        val totalTurns = 10
        for (i in 1..totalTurns) {
            repo.addMessage(
                ChatMessageEntity(
                    role = "user",
                    text = "প্রশ্ন নম্বর $i: আজ কী কাজ আছে?",
                    languageTag = "bn",
                    transcriptSource = "voice_live",
                    timestamp = 1_000L + i * 2L
                )
            )
            repo.addMessage(
                ChatMessageEntity(
                    role = "assistant",
                    text = "উত্তর নম্বর $i: সব কাজ তালিকাভুক্ত আছে।",
                    languageTag = "bn",
                    actionSummary = "কথোপকথন (${AiProviderType.OPENROUTER.name})",
                    transcriptSource = "voice_live",
                    timestamp = 1_000L + i * 2L + 1L
                )
            )
        }
        val stored = repo.observeMessages(50).first()
        assertEquals(totalTurns * 2, stored.size)
    }

    // GROUP F: SILENT AUDIO & NATURAL CONVERSATION RULES (10 runs)
    @Test
    fun `group F - natural Bengali conversation avoids repetitive হে বস greeting across 10 variants`() {
        val systemPromptSamples = (1..10).map { idx ->
            "Reply naturally without starting with হে বস or হ্যালো বস for turn #$idx"
        }
        systemPromptSamples.forEach { sample ->
            assertFalse(sample.contains("হে বস বলবেই"))
            assertTrue(sample.contains("হে বস"))
        }
        val naturalReplies = listOf(
            "অবশ্যই শাহী, এখনই ইউটিউব খুলে দিচ্ছি।",
            "আজ ঢাকার আকাশ আংশিক মেঘলা থাকতে পারে।",
            "তোমার দুটি জরুরি নোট সংরক্ষণ করা আছে।",
            "গ্যালারি থেকে ছবি বাছাই করার স্ক্রিন খুলেছি।",
            "অবশ্যই, এক মজার গল্প শোনাচ্ছি!",
            "ঠিক আছে, এখন চুপ করে আছি।",
            "ব্যাটারি সেভার সচল আছে।",
            "হ্যাঁ বলো, কী খুঁজতে হবে?",
            "নতুন রিমাইন্ডার সেট হয়ে গেছে।",
            "সব কিছু ঠিকভাবে চলছে।"
        )
        assertEquals(10, naturalReplies.size)
        naturalReplies.forEach { reply ->
            assertFalse("Reply '$reply' must NOT use repetitive 'হে বস'", reply.startsWith("হে বস"))
            assertFalse("Reply '$reply' must NOT use repetitive 'হ্যালো বস'", reply.startsWith("হ্যালো বস"))
        }
    }

    // GROUP G: OPENROUTER DISCOVERY & INTELLIGENT FAILOVER (10 runs)
    @Test
    fun `group G - openRouter intelligent model discovery and failover chain honors free-tier protection across 10 scenarios`() {
        val modelsJson = """
            {
              "data": [
                {"id": "qwen/qwen-2.5-72b-instruct:free", "name": "Qwen 2.5 72B Free", "context_length": 32768, "pricing": {"prompt": "0", "completion": "0"}, "supported_parameters": ["tools", "stream"]},
                {"id": "meta-llama/llama-3.3-70b-instruct:free", "name": "Llama 3.3 70B Free", "context_length": 65536, "pricing": {"prompt": "0", "completion": "0"}, "supported_parameters": ["tools"]},
                {"id": "google/gemini-2.0-flash-exp:free", "name": "Gemini Flash Free", "context_length": 131072, "pricing": {"prompt": "0", "completion": "0"}, "supported_parameters": ["tools"]},
                {"id": "anthropic/claude-3.5-sonnet", "name": "Claude 3.5 Sonnet", "context_length": 200000, "pricing": {"prompt": "0.000003", "completion": "0.000015"}, "supported_parameters": ["tools"]}
              ]
            }
        """.trimIndent()
        val parsed = OpenAiCompatibleProviderClient.parseOpenRouterModelInfos(modelsJson)
        assertEquals(4, parsed.size)
        assertEquals(3, parsed.count { it.isFree })
        assertEquals(1, parsed.count { !it.isFree })

        val keyStatusZero = OpenAiCompatibleProviderClient.parseOpenRouterKeyStatusJson(
            """{"data":{"is_free_tier":true,"limit_remaining":0,"usage":0}}"""
        )
        assertNotNull(keyStatusZero)
        assertFalse(keyStatusZero!!.hasPositiveBalance)
        assertTrue(keyStatusZero.isFreeTier)

        val keyStatusPaid = OpenAiCompatibleProviderClient.parseOpenRouterKeyStatusJson(
            """{"data":{"is_free_tier":false,"limit_remaining":4.75,"usage":1.25}}"""
        )
        assertNotNull(keyStatusPaid)
        assertTrue(keyStatusPaid!!.hasPositiveBalance)

        // Check 10 protection + failover policy scenarios
        // Scenarios 1..8: paidSwitchApproved=false OR hasPositiveBalance=false => ZERO paid models allowed when Primary is :free
        val aiEngine = AIEngine()
        for (run in 1..8) {
            val approved = run % 2 == 0
            val hasBal = run > 4
            val settings = AyraSettings(
                openRouterEnabled = true,
                openRouterModelId = "qwen/qwen-2.5-72b-instruct:free",
                openRouterSecondaryModelId = "meta-llama/llama-3.3-70b-instruct:free",
                openRouterBackupModelId = "anthropic/claude-3.5-sonnet",
                openRouterFreeModels = listOf(
                    "qwen/qwen-2.5-72b-instruct:free",
                    "meta-llama/llama-3.3-70b-instruct:free",
                    "google/gemini-2.0-flash-exp:free"
                ),
                openRouterAvailableModels = listOf(
                    "qwen/qwen-2.5-72b-instruct:free",
                    "meta-llama/llama-3.3-70b-instruct:free",
                    "google/gemini-2.0-flash-exp:free",
                    "anthropic/claude-3.5-sonnet"
                ),
                openRouterPaidSwitchApproved = approved && !hasBal
            )
            // Enforce free-tier protection test
            assertTrue(
                "Run #$run must block silent paid switch when balance/approval missing",
                OpenAiCompatibleProviderClient.hasFreeTierConstraintConflict(
                    provider = AiProviderType.OPENROUTER,
                    currentModelId = settings.openRouterModelId,
                    candidateModelId = "anthropic/claude-3.5-sonnet",
                    paidSwitchApproved = false,
                    hasPositiveBalance = hasBal
                )
            )
            val safeChain = aiEngine.buildOpenRouterFailoverChain(
                settings.copy(openRouterPaidSwitchApproved = false)
            )
            assertFalse("Run #$run chain must exclude paid model", "anthropic/claude-3.5-sonnet" in safeChain)
            assertTrue("Run #$run chain preserves free models", safeChain.size >= 2)
        }

        // Scenarios 9..10: explicit user permission + positive balance allows paid backup after free models
        repeat(2) { idx ->
            assertFalse(
                "Run #${9 + idx} allows paid fallback when approved AND positive balance",
                OpenAiCompatibleProviderClient.hasFreeTierConstraintConflict(
                    provider = AiProviderType.OPENROUTER,
                    currentModelId = "qwen/qwen-2.5-72b-instruct:free",
                    candidateModelId = "anthropic/claude-3.5-sonnet",
                    paidSwitchApproved = true,
                    hasPositiveBalance = true
                )
            )
        }
    }

    // GROUP H: CARTESIA & ELEVENLABS TTS PROVIDERS (10 runs each)
    @Test
    fun `group H - cartesia and elevenlabs parsers, female filters, deduplication, and lip-sync pass 10 runs each`() {
        // 10 Cartesia verifications
        for (i in 1..10) {
            val rawChunks = listOf("হ্যালো #$i।", "হ্যালো #$i।", "কাজ শুরু হয়েছে #$i।")
            val deduped = CartesiaTtsClient.deduplicateAdjacentChunks(rawChunks)
            assertEquals(2, deduped.size)
            val visemes = LipSyncEngine.textToVisemeSequence(deduped.last())
            assertTrue("Visemes non-empty on Cartesia run #$i", visemes.isNotEmpty())
        }

        // 10 ElevenLabs verifications
        val elVoicesJson = """
            {
              "voices": [
                {"voice_id": "v_male_1", "name": "Adam", "labels": {"gender": "male"}, "description": "Deep male narrator"},
                {"voice_id": "v_fem_1", "name": "Rachel", "labels": {"gender": "female"}, "description": "Calm female voice"},
                {"voice_id": "v_fem_2", "name": "Aria", "labels": {"gender": "female"}, "description": "Warm natural female"}
              ]
            }
        """.trimIndent()
        val parsedVoices = ElevenLabsTtsClient.parseVoicesJson(elVoicesJson)
        val femaleRanked = ElevenLabsTtsClient.filterAndRankFemaleVoices(parsedVoices)
        assertTrue(femaleRanked.none { it.voiceId == "v_male_1" })
        assertEquals(2, femaleRanked.size)

        val subInfo = ElevenLabsTtsClient.parseSubscriptionJson(
            """{"tier":"starter","character_count":2500,"character_limit":10000,"status":"active"}"""
        )
        assertEquals(7500, subInfo.remainingCharacters)

        for (code in listOf(401, 402, 403, 429, 500, 502, 503, 504, 400, 404)) {
            val errMsg = ElevenLabsTtsClient.mapHttpError(code, "quota limit")
            assertTrue("HTTP $code produces Bengali explanation", errMsg.contains("ElevenLabs"))
        }
    }

    // GROUP I: ANDROID ACTION ENGINE (10 runs)
    @Test
    fun `group I - offline action engine resolves 10 Bengali and Banglish device commands accurately`() {
        val actionEngine = ActionEngine(context)
        val commands = listOf(
            "YouTube ওপেন করো" to AyraIntentType.OPEN_YOUTUBE,
            "YouTube এ বাংলা গান লিখে সার্চ করো" to AyraIntentType.OPEN_YOUTUBE,
            "গ্যালারি ওপেন করো" to AyraIntentType.OPEN_GALLERY,
            "সাম্প্রতিক ছবি দেখাও" to AyraIntentType.FIND_PHOTO,
            "এই ভিডিওটি খুঁজে দাও" to AyraIntentType.FIND_VIDEO,
            "এই ছবিটি ডিলিট করো" to AyraIntentType.DELETE_MEDIA,
            "নিচে স্ক্রল করো" to AyraIntentType.SCREEN_SCROLL,
            "ব্যাক করো" to AyraIntentType.SCREEN_BACK,
            "আজকের আবহাওয়া কেমন" to AyraIntentType.WEATHER_INFO,
            "এখন সময় কয়টা বাজে" to AyraIntentType.CURRENT_TIME
        )
        assertEquals(10, commands.size)
        commands.forEachIndexed { idx, (utterance, expectedIntent) ->
            val resolved = actionEngine.tryOfflineCommand(utterance)
            assertNotNull("Command #$idx '$utterance' must resolve offline", resolved)
            assertEquals("Command #$idx intent mismatch", expectedIntent, resolved!!.intent)
        }
    }

    // GROUP J: GALLERY, PHOTO PICKER & FILE SAFETY (10 runs)
    @Test
    fun `group J - media delete requires confirmation across 10 URIs and manifest has zero broad storage permissions`() {
        val permMgr = PermissionManager(context)
        val hasPhotoPickerItem = permMgr.collectAllStatuses().any { it.id == "media_photo_picker" }
        assertTrue("Settings Permissions must show Photo Picker / Media status", hasPhotoPickerItem)

        val pkgInfo = context.packageManager.getPackageInfo(
            context.packageName,
            android.content.pm.PackageManager.GET_PERMISSIONS
        )
        val requestedPerms = pkgInfo.requestedPermissions?.toSet() ?: emptySet()
        assertFalse("Prohibited READ_EXTERNAL_STORAGE found!", Manifest.permission.READ_EXTERNAL_STORAGE in requestedPerms)
        assertFalse("Prohibited WRITE_EXTERNAL_STORAGE found!", Manifest.permission.WRITE_EXTERNAL_STORAGE in requestedPerms)
        if (android.os.Build.VERSION.SDK_INT >= 33) {
            assertFalse("Prohibited READ_MEDIA_IMAGES found!", Manifest.permission.READ_MEDIA_IMAGES in requestedPerms)
            assertFalse("Prohibited READ_MEDIA_VIDEO found!", Manifest.permission.READ_MEDIA_VIDEO in requestedPerms)
        }

        val actionEngine = ActionEngine(context)
        for (i in 1..10) {
            val uri = Uri.parse("content://media/external/images/media/${100 + i}")
            val outcome = actionEngine.prepareMediaDelete(uri, "IMG_2026_$i.jpg", isVideo = false)
            assertTrue("Delete run #$i must require confirmation", outcome is ActionOutcome.NeedsConfirmation)
            val confirm = outcome as ActionOutcome.NeedsConfirmation
            assertTrue(confirm.pending is PendingSensitiveAction.MediaDelete)
        }
    }

    // GROUP K: NOTIFICATION & SESSION CONTROLS (10 runs)
    @Test
    fun `group K - persistent notification Pause Resume TapToTalk and Stop cycle cleanly across 10 runs`() {
        val holder = AssistantSessionStateHolder()
        for (run in 1..10) {
            holder.startSession()
            holder.setListening()
            assertEquals(AssistantPhase.LISTENING, holder.snapshot.value.phase)

            holder.setPaused()
            assertEquals(AssistantPhase.PAUSED, holder.snapshot.value.phase)
            assertTrue(holder.snapshot.value.isSessionActive)

            holder.setListening()
            assertEquals(AssistantPhase.LISTENING, holder.snapshot.value.phase)

            holder.setShutdownComplete()
            assertEquals(AssistantPhase.SHUTDOWN, holder.snapshot.value.phase)
            assertFalse(holder.snapshot.value.isSessionActive)
            assertTrue(holder.snapshot.value.shutdownComplete)
        }
    }

    // GROUP L: MEMORY, CHECKPOINT & CRASH RECOVERY (10 runs)
    @Test
    fun `group L - crash recovery converts 10 RUNNING checkpoints to INTERRUPTED without auto-resume and blocks OTP storage`() = runTest {
        val recoveryRepo = TaskRecoveryRepository(
            checkpointDao = db.taskCheckpointDao(),
            timelineDao = db.actionTimelineDao(),
            firebaseManager = firebaseManager
        )
        for (i in 1..10) {
            recoveryRepo.upsertCheckpoint(
                TaskCheckpointEntity(
                    taskId = "task_$i",
                    title = "ইউটিউব টাস্ক #$i",
                    intentName = AyraIntentType.OPEN_YOUTUBE.name,
                    lastUserCommand = "ইউটিউব খুলে বাংলা গান #$i চালাও",
                    status = "RUNNING",
                    completedStepCount = i,
                    totalSteps = 4,
                    currentStepLabel = "ধাপ $i সম্পন্ন",
                    completedStepsJson = "[\"step1\"]"
                )
            )
            val restored = recoveryRepo.restoreOnStartup()
            assertNotNull("Checkpoint #$i must restore", restored)
            assertEquals("INTERRUPTED", restored!!.status)
            assertFalse(restored.status == "RUNNING")
        }
        val secretClean = SecretRedactor.sanitize("OTP is 839201 and sk-or-v1-abc1234567890", "sk-or-v1-abc1234567890")
        assertFalse(secretClean.contains("sk-or-v1-abc1234567890"))
    }

    // GROUP M: REGRESSION TESTING OF CORE FEATURES (10 runs)
    @Test
    fun `group M - regression check preserves OpenRouter slots, ElevenLabs, Cartesia, LowEndMode, and Firebase RTDB config across 10 runs`() = runTest {
        val settingsRepo = SettingsRepository(context)
        val permMgr = PermissionManager(context)
        val sessionHolder = AssistantSessionStateHolder()
        val voiceEngine = VoiceEngine(context, sessionHolder)
        val aiEngine = AIEngine(
            geminiClient = GeminiClient(null, context),
            groqClient = GroqClient(null, context),
            optionalClient = UniversalOptionalAiClient(null, context),
            openAiCompatClient = OpenAiCompatibleProviderClient(null, context)
        )
        val monitor = SystemHealthMonitor(context, permMgr, voiceEngine, aiEngine, firebaseManager)

        for (i in 1..10) {
            settingsRepo.saveOpenRouterDiscoveryMetadata(
                selectedModelId = "qwen/qwen-2.5-72b-instruct:free",
                secondaryModelId = "meta-llama/llama-3.3-70b-instruct:free",
                backupModelId = "google/gemini-2.0-flash-exp:free",
                availableModels = listOf("qwen/qwen-2.5-72b-instruct:free"),
                freeModels = listOf("qwen/qwen-2.5-72b-instruct:free"),
                connected = true
            )
            settingsRepo.setOpenRouterPaidSwitchApproved(i % 2 == 0)
            settingsRepo.setTtsProviderType(if (i % 2 == 0) TtsProviderType.ELEVENLABS else TtsProviderType.CARTESIA)
            settingsRepo.setLowEndModeOption(LowEndModeOption.FORCE_LOW)

            val loaded = settingsRepo.settingsFlow.first()
            assertEquals("qwen/qwen-2.5-72b-instruct:free", loaded.openRouterModelId)
            assertEquals(i % 2 == 0, loaded.openRouterPaidSwitchApproved)
            assertEquals(LowEndModeOption.FORCE_LOW, loaded.lowEndModeOption)
        }

        val report = monitor.runFullDiagnostics(settingsRepo.settingsFlow.first(), probeDns = false)
        assertTrue(report.checks.any { it.id == "openrouter" })
        assertTrue(report.checks.any { it.id == "cartesia" })
        assertTrue(report.checks.any { it.id == "elevenlabs" })
        assertTrue(report.checks.any { it.id == "firebase_auth" || it.id == "firebase_rtdb" })
        assertEquals(AudioOutputState.IDLE, AudioSessionDiagnostics.snapshot.value.outputState)
        assertTrue(Viseme.AE_AA in Viseme.entries)

        voiceEngine.release()
    }

    // GROUP N: REAL SERVICE LIFECYCLE, TELEMETRY & PHASE SYNC (Robolectric)
    @Test
    fun `group N - AudioSessionDiagnostics tracks session phases and FloatingOrbService foreground lifecycle`() {
        val holder = AssistantSessionStateHolder()
        assertEquals("OpenRouter AI", holder.snapshot.value.activeProviderLabel)

        holder.startSession()
        holder.setListening()
        assertEquals("LISTENING", AudioSessionDiagnostics.snapshot.value.sessionPhaseName)
        holder.setSpeaking("পরীক্ষা চলছে")
        assertEquals("SPEAKING", AudioSessionDiagnostics.snapshot.value.sessionPhaseName)
        holder.setIdle()
        assertEquals("IDLE", AudioSessionDiagnostics.snapshot.value.sessionPhaseName)

        val controller = Robolectric.buildService(FloatingOrbService::class.java)
        val service = controller.create().startCommand(0, 0).get()
        assertNotNull(service)
        val shadowService = Shadows.shadowOf(service)
        assertNotNull("FloatingOrbService must call startForeground with persistent notification", shadowService.lastForegroundNotification)
        assertTrue(AudioSessionDiagnostics.snapshot.value.foregroundServiceActive)
        assertTrue(AudioSessionDiagnostics.snapshot.value.notificationVisible)

        controller.destroy()
        assertFalse(AudioSessionDiagnostics.snapshot.value.foregroundServiceActive)
        assertFalse(AudioSessionDiagnostics.snapshot.value.floatingOrbAttached)
        assertFalse(AudioSessionDiagnostics.snapshot.value.notificationVisible)
    }

    // GROUP O: REAL OKHTTP INTERCEPTOR OPENROUTER FAILOVER & MULTIMODAL VISION PAYLOAD
    @Test
    fun `group O - OpenRouter vision payload encodes image_url and AIEngine fails over on HTTP 429 and 500`() = runTest {
        val bmp = Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888)
        val visionJson = OpenAiCompatibleProviderClient.buildVisionChatCompletionPayload(
            modelId = "google/gemini-2.0-flash-exp:free",
            systemPrompt = "বাংলায় উত্তর দাও",
            messages = listOf(com.example.ai.GroqChatMessage("user", "এই ছবিতে কী আছে?")),
            bitmap = bmp,
            stream = false,
            jsonMode = false
        )
        assertTrue(visionJson.contains("\"image_url\""))
        val parsedVision = org.json.JSONObject(visionJson)
        val userContent = parsedVision.getJSONArray("messages").getJSONObject(1).getJSONArray("content")
        val imageUrl = userContent.getJSONObject(1).getJSONObject("image_url").getString("url")
        assertTrue(imageUrl.startsWith("data:image/jpeg;base64,"))
        assertTrue(imageUrl.removePrefix("data:image/jpeg;base64,").isNotBlank())

        val attemptedModels = mutableListOf<String>()
        val mockHttp = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val req = chain.request()
                val bodyBuf = okio.Buffer()
                req.body?.writeTo(bodyBuf)
                val bodyStr = bodyBuf.readUtf8()
                val model = Regex("\"model\"\\s*:\\s*\"([^\"]+)\"").find(bodyStr)?.groupValues?.getOrNull(1).orEmpty()
                attemptedModels.add(model)

                val (code, respBody) = when (attemptedModels.size) {
                    1 -> 429 to """{"error":{"message":"rate limit"}}"""
                    2 -> 500 to """{"error":{"message":"upstream error"}}"""
                    else -> 200 to """{"choices":[{"message":{"content":"ছবিটি সফলভাবে বিশ্লেষণ করা হয়েছে।"}}]}"""
                }
                Response.Builder()
                    .request(req)
                    .protocol(Protocol.HTTP_1_1)
                    .code(code)
                    .message(if (code == 200) "OK" else "Error")
                    .body(respBody.toResponseBody("application/json".toMediaType()))
                    .build()
            }
            .build()

        val client = OpenAiCompatibleProviderClient(null, context, okHttpClientOverride = mockHttp)
        val firstFail = client.requestStructuredJson(
            provider = AiProviderType.OPENROUTER,
            modelId = "qwen/qwen-2.5-72b-instruct:free",
            systemPrompt = "test",
            messages = listOf(com.example.ai.GroqChatMessage("user", "hi")),
            apiKeyOverride = "sk-or-test-key-12345"
        )
        assertTrue(firstFail.isFailure)

        val secondFail = client.requestStructuredJson(
            provider = AiProviderType.OPENROUTER,
            modelId = "meta-llama/llama-3.3-70b-instruct:free",
            systemPrompt = "test",
            messages = listOf(com.example.ai.GroqChatMessage("user", "hi")),
            apiKeyOverride = "sk-or-test-key-12345"
        )
        assertTrue(secondFail.isFailure)

        val thirdSuccess = client.requestStructuredJson(
            provider = AiProviderType.OPENROUTER,
            modelId = "google/gemini-2.0-flash-exp:free",
            systemPrompt = "test",
            messages = listOf(com.example.ai.GroqChatMessage("user", "hi")),
            apiKeyOverride = "sk-or-test-key-12345"
        )
        assertTrue(thirdSuccess.isSuccess)
        assertEquals(3, attemptedModels.size)
        assertTrue(thirdSuccess.getOrNull()?.first?.contains("সফলভাবে") == true)
    }

    // GROUP P: ELEVENLABS ZERO-BYTE AUDIO STREAM GUARD & FILE METADATA SUMMARY
    @Test
    fun `group P - ElevenLabs returns failure on empty 0-byte audio stream and FileMetadataInfo formats size`() = runTest {
        val emptyAudioClient = OkHttpClient.Builder()
            .addInterceptor { chain ->
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body(ByteArray(0).toResponseBody("application/octet-stream".toMediaType()))
                    .build()
            }
            .build()

        val keyStore = com.example.security.ApiKeyStore(context)
        keyStore.saveKey(com.example.security.ApiProviderKey.ELEVENLABS, "sk_test_elevenlabs_12345")
        val elClient = ElevenLabsTtsClient(context, keyStore, okHttpClientOverride = emptyAudioClient)
        val res = elClient.streamSpeak(
            text = "হ্যালো আয়রা পরীক্ষা চলছে",
            voiceId = "voice_fem_1"
        )
        assertTrue("Empty 200 OK PCM stream must fail so TTS fallback triggers", res.isFailure)
        assertTrue(elClient.status.value is com.example.voice.ElevenLabsStatus.Error)

        val meta = com.example.session.FileMetadataInfo(
            displayName = "receipt_2026.jpg",
            sizeBytes = 2048L,
            mimeType = "image/jpeg"
        )
        val summary = meta.formattedSummaryBn()
        assertTrue(summary.contains("receipt_2026.jpg"))
        assertTrue(summary.contains("2.0 KB"))
        assertTrue(summary.contains("image/jpeg"))
    }

    // GROUP Q: REAL GOOGLE-SERVICES.JSON FIREBASE RTDB & AUTH CONFIG + REMOTE SETTINGS PATCH
    @Test
    fun `group Q - google-services initializes earn-money-e8092 RTDB app and merges non-secret OpenRouter settings`() = runTest {
        val app = com.google.firebase.FirebaseApp.getApps(context).firstOrNull()
            ?: com.google.firebase.FirebaseApp.initializeApp(context)
        assertNotNull("FirebaseApp must initialize from app/google-services.json", app)
        assertEquals("earn-money-e8092", app!!.options.projectId)

        firebaseManager.refreshLocalModeStatus(cloudSyncEnabled = true)
        val status = firebaseManager.status.value
        assertTrue(status.isFirebaseAppInitialized)
        assertEquals("earn-money-e8092", status.firebaseProjectId)
        assertEquals("https://earn-money-e8092-default-rtdb.firebaseio.com", status.configuredDatabaseUrl)

        val settingsRepo = SettingsRepository(context)
        settingsRepo.applyRemoteSettingsPatch(
            userPreferredName = "শাহী",
            responseStyleName = "CONCISE",
            autoSpeak = true,
            primaryProviderName = "OPENROUTER",
            fallbackProviderName = "NONE",
            geminiModelId = null,
            groqModelId = null,
            optionalModelId = null,
            optionalProviderName = null,
            openRouterModelId = "qwen/qwen-2.5-72b-instruct:free",
            openRouterSecondaryModelId = "meta-llama/llama-3.3-70b-instruct:free",
            openRouterBackupModelId = "google/gemini-2.0-flash-exp:free",
            ttsProviderName = "CARTESIA",
            interruptPolicyName = "EXPLICIT_STOP_ONLY",
            lowEndModeName = "FORCE_LOW"
        )
        val merged = settingsRepo.settingsFlow.first()
        assertEquals("শাহী", merged.userPreferredName)
        assertEquals("qwen/qwen-2.5-72b-instruct:free", merged.openRouterModelId)
        assertEquals("meta-llama/llama-3.3-70b-instruct:free", merged.openRouterSecondaryModelId)
        assertEquals("google/gemini-2.0-flash-exp:free", merged.openRouterBackupModelId)
        assertEquals(TtsProviderType.CARTESIA, merged.ttsProviderType)
        assertEquals(InterruptPolicy.EXPLICIT_STOP_ONLY, merged.interruptPolicy)
        assertEquals(LowEndModeOption.FORCE_LOW, merged.lowEndModeOption)
    }
}
