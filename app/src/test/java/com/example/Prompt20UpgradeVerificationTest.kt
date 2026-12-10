package com.example

import android.Manifest
import android.content.Context
import android.content.Intent
import android.speech.SpeechRecognizer
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import com.example.action.ActionEngine
import com.example.ai.AIEngine
import com.example.ai.AyraIntentType
import com.example.ai.GeminiClient
import com.example.ai.GroqClient
import com.example.ai.OpenAiCompatibleProviderClient
import com.example.ai.UniversalOptionalAiClient
import com.example.data.firebase.FirebaseManager
import com.example.data.repository.AiProviderType
import com.example.data.repository.AyraSettings
import com.example.data.repository.InterruptPolicy
import com.example.data.repository.LowEndModeOption
import com.example.data.repository.SettingsRepository
import com.example.network.NetworkResilience
import com.example.overlay.FloatingOrbService
import com.example.security.ApiKeyStore
import com.example.security.ApiProviderKey
import com.example.session.AssistantPhase
import com.example.session.AssistantSessionStateHolder
import com.example.ui.components.DualAudioVisualizer
import com.example.ui.screens.VoiceHomeScreen
import com.example.ui.theme.AyraTheme
import com.example.voice.AudioErrorCategory
import com.example.voice.AudioInputState
import com.example.voice.AudioSessionDiagnostics
import com.example.voice.CartesiaTtsClient
import com.example.voice.ElevenLabsTtsClient
import com.example.voice.MicOwner
import com.example.voice.SharedMicSessionController
import com.example.voice.VoiceEngine
import com.example.voice.VoiceUiState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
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

/**
 * Prompt 20 Complete Upgrade Verification Suite (Tests A through L).
 * Runs under Robolectric JVM + real local loopback sockets (physical hardware mic/speaker
 * acoustic tests remain honestly reported as NOT TESTED).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = AYRAAIApplication::class)
class Prompt20UpgradeVerificationTest {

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

    // TEST A: Home Page female portrait removed + Animated AI Microphone Hero rendered
    @Test
    fun `test A - home screen replaces female portrait with animated mic hero and dual visualizer`() {
        val holder = AssistantSessionStateHolder()
        holder.startSession()
        holder.setListening(partialText = "", rmsDb = 4.0f)

        composeRule.setContent {
            AyraTheme {
                VoiceHomeScreen(
                    settings = AyraSettings(userPreferredName = "শাহী"),
                    sessionSnapshot = holder.snapshot.value,
                    voiceState = VoiceUiState.Listening(),
                    latestAssistantMessage = null,
                    isOnline = true,
                    hasMicPermission = true,
                    pendingConfirmation = null,
                    pendingDisambiguation = null,
                    missingPermissionPrompt = null,
                    browserSearchUrl = null,
                    onStartVoice = {},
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

        composeRule.onNodeWithTag("voice_home_brand_title").assertIsDisplayed()
        composeRule.onNodeWithTag("hero_ayra_orb").assertIsDisplayed()
        composeRule.onNodeWithTag("dual_audio_panel").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("user_mic_visualizer").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("ai_speaker_visualizer").performScrollTo().assertIsDisplayed()

        // Verify female character portrait contentDescription is absent from Compose tree
        val portraitNodes = composeRule.onAllNodes(
            androidx.compose.ui.test.hasContentDescription("AYRA AI লাইভ অবতার")
        ).fetchSemanticsNodes()
        assertTrue("Female portrait node must NOT exist on Home Screen", portraitNodes.isEmpty())

        // Verify source file VoiceHomeScreen.kt no longer references AyraCharacterAvatar
        val voiceHomeSource = File("src/main/java/com/example/ui/screens/VoiceHomeScreen.kt")
            .takeIf { it.exists() }
            ?: File("app/src/main/java/com/example/ui/screens/VoiceHomeScreen.kt")
        if (voiceHomeSource.exists()) {
            val content = voiceHomeSource.readText()
            assertFalse("VoiceHomeScreen must not reference AyraCharacterAvatar", content.contains("AyraCharacterAvatar"))
            assertTrue("VoiceHomeScreen must render AyraAnimatedMicHero", content.contains("AyraAnimatedMicHero"))
        }
    }

    // TEST B: Dual Audio Visualization strict MIC 1 / MIC 2 channel isolation
    @Test
    fun `test B - dual audio visualizer isolates MIC 1 user input from MIC 2 AI speaker output`() {
        val holder = AssistantSessionStateHolder()
        holder.startSession()

        // 1. Listening phase: MIC 1 active, MIC 2 silent
        holder.setListening(partialText = "হ্যালো", rmsDb = 5.5f)
        val listeningSnap = holder.snapshot.value
        assertTrue(listeningSnap.isUserMicActive)
        assertFalse(listeningSnap.isAiSpeakerActive)
        assertEquals(0f, listeningSnap.speakingEnergy, 0.0001f)
        assertTrue(listeningSnap.micRmsNormalized > 0f)
        assertEquals("শুনছে", listeningSnap.userMicStatusText)
        assertEquals("নীরব", listeningSnap.aiSpeakerStatusText)

        // 2. Speaking phase + simultaneous full-duplex barge-in RMS pulse:
        // MIC 1 monitoring RMS must update micRmsNormalized WITHOUT altering MIC 2 speakingEnergy
        holder.setSpeaking("এখন আবহাওয়া ভালো আছে।", energy = 0.82f)
        assertTrue(holder.snapshot.value.isAiSpeakerActive)
        assertEquals(0.82f, holder.snapshot.value.speakingEnergy, 0.001f)

        holder.pulseUserMicMonitoringRms(rmsNormalized = 0.67f, active = true)
        val duplexSnap = holder.snapshot.value
        assertTrue(duplexSnap.isUserMicActive)
        assertTrue(duplexSnap.isAiSpeakerActive)
        assertEquals(0.67f, duplexSnap.micRmsNormalized, 0.001f)
        assertEquals(0.82f, duplexSnap.speakingEnergy, 0.001f)
        assertEquals("ব্রেক-ইন শুনছে", duplexSnap.userMicStatusText)
        assertEquals("বলছে...", duplexSnap.aiSpeakerStatusText)

        composeRule.setContent {
            AyraTheme {
                DualAudioVisualizer(snapshot = duplexSnap)
            }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithText("MIC 1 • আপনার ভয়েস").assertIsDisplayed()
        composeRule.onNodeWithText("MIC 2 • AYRA স্পিকার").assertIsDisplayed()
        composeRule.onNodeWithText("ব্রেক-ইন শুনছে").assertIsDisplayed()
        composeRule.onNodeWithText("বলছে...").assertIsDisplayed()

        // 3. Idle reset: AI speaker must drop to 0 & inactive
        holder.setIdle()
        assertFalse(holder.snapshot.value.isAiSpeakerActive)
        assertEquals(0f, holder.snapshot.value.speakingEnergy, 0.0001f)
    }

    // TEST C: Continuous mic loop ownership & error classification recovery
    @Test
    fun `test C - shared mic session controller and transient error recovery avoid deadlocks`() = runTest {
        assertTrue(SharedMicSessionController.acquire(MicOwner.AMBIENT_WAKE))
        assertTrue(SharedMicSessionController.isOwnedBy(MicOwner.AMBIENT_WAKE))

        // Higher priority SpeechRecognizer cleanly preempts Ambient/Wake monitor
        var releaseHookInvoked = false
        SharedMicSessionController.registerReleaseHook(MicOwner.AMBIENT_WAKE) {
            releaseHookInvoked = true
        }
        assertTrue(SharedMicSessionController.acquire(MicOwner.SPEECH_RECOGNIZER))
        assertTrue("Ambient monitor hook must be invoked on preemption", releaseHookInvoked)
        assertTrue(SharedMicSessionController.isOwnedBy(MicOwner.SPEECH_RECOGNIZER))

        SharedMicSessionController.releaseImmediateIfOwner(MicOwner.SPEECH_RECOGNIZER)
        assertTrue(SharedMicSessionController.isOwnedBy(MicOwner.NONE))

        // Verify transient SpeechRecognizer errors classify as recoverable (never fatal blocker)
        assertEquals(
            AudioErrorCategory.TRANSIENT_RECOVERABLE,
            VoiceEngine.classifyRecognitionError(SpeechRecognizer.ERROR_NO_MATCH)
        )
        assertEquals(
            AudioErrorCategory.TRANSIENT_RECOVERABLE,
            VoiceEngine.classifyRecognitionError(SpeechRecognizer.ERROR_RECOGNIZER_BUSY)
        )
        assertEquals(
            AudioErrorCategory.PERMISSION_DENIED,
            VoiceEngine.classifyRecognitionError(SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS)
        )
    }

    // TEST D: Full-duplex natural interruption + immediate OkHttp call cancellation
    @Test
    fun `test D - natural full-duplex interruption defaults to ANY_SPEECH and cancels inflight OkHttp call`() = runBlocking {
        // Default interrupt policy must allow natural mid-sentence interruption
        assertEquals(InterruptPolicy.ANY_SPEECH_INTERRUPTS, AyraSettings().interruptPolicy)
        assertTrue(VoiceEngine.shouldInterruptSpeaking("হ্যালো আচ্ছা থামো", InterruptPolicy.ANY_SPEECH_INTERRUPTS))
        assertTrue(VoiceEngine.shouldInterruptSpeaking("নতুন একটা প্রশ্ন", InterruptPolicy.ANY_SPEECH_INTERRUPTS))
        assertFalse(VoiceEngine.shouldInterruptSpeaking("নতুন একটা প্রশ্ন", InterruptPolicy.EXPLICIT_STOP_ONLY))
        assertTrue(VoiceEngine.shouldInterruptSpeaking("থামো", InterruptPolicy.EXPLICIT_STOP_ONLY))

        val holder = AssistantSessionStateHolder()
        holder.startSession()
        holder.setSpeaking("দীর্ঘ উত্তর চলছে...", energy = 0.75f)
        holder.setUserInterrupting("আপনার নতুন কথা শুনছি...")
        assertEquals(AssistantPhase.USER_INTERRUPTING, holder.snapshot.value.phase)
        assertFalse(holder.snapshot.value.isAiSpeakerActive)
        assertEquals(0f, holder.snapshot.value.speakingEnergy, 0.0001f)
        assertTrue(holder.snapshot.value.isUserMicActive)

        // Real local TCP loopback server that stalls until OkHttp Call.cancel() aborts it
        val serverReady = CountDownLatch(1)
        val clientConnected = CountDownLatch(1)
        val server = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))
        val port = server.localPort
        val serverThread = Thread {
            serverReady.countDown()
            runCatching {
                server.accept().use { sock ->
                    clientConnected.countDown()
                    Thread.sleep(8_000L)
                }
            }
        }
        serverThread.isDaemon = true
        serverThread.start()
        assertTrue(serverReady.await(2, TimeUnit.SECONDS))

        val client = OkHttpClient.Builder()
            .connectTimeout(3, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .build()
        val req = Request.Builder()
            .url("http://127.0.0.1:$port/v1/chat/completions")
            .get()
            .build()

        val callCancelled = AtomicBoolean(false)
        val t0 = System.currentTimeMillis()
        val inflightJob = launch(Dispatchers.IO) {
            try {
                NetworkResilience.executeCancellableCall(client, req) { resp ->
                    resp.body?.string() ?: ""
                }
            } catch (_: CancellationException) {
                callCancelled.set(true)
            } catch (_: Exception) {
                callCancelled.set(true)
            }
        }

        assertTrue(clientConnected.await(2, TimeUnit.SECONDS))
        delay(60L)
        inflightJob.cancel()
        inflightJob.join()
        val elapsedMs = System.currentTimeMillis() - t0
        runCatching { server.close() }

        assertTrue("Cancelled OkHttp call must terminate via Cancellation/IOException", callCancelled.get())
        assertTrue("Barge-in HTTP cancellation must abort promptly (< 1500ms, actual=${elapsedMs}ms)", elapsedMs < 1500L)
    }

    // TEST E: Recovery latency telemetry min/avg/max & duplicate prevention counter
    @Test
    fun `test E - AudioSessionDiagnostics tracks real min avg max recovery latencies and duplicate prevention`() {
        val latencies = listOf(14L, 28L, 42L, 20L, 46L)
        latencies.forEach { ms ->
            AudioSessionDiagnostics.recordRecoveryAttempt()
            AudioSessionDiagnostics.recordRecoverySuccess(ms)
        }
        AudioSessionDiagnostics.recordDuplicateSessionPrevented()
        AudioSessionDiagnostics.recordDuplicateSessionPrevented()

        val diag = AudioSessionDiagnostics.snapshot.value
        assertEquals(5, diag.recoveryAttempts)
        assertEquals(5, diag.recoverySuccesses)
        assertEquals(14L, diag.minRecoveryLatencyMs)
        assertEquals(46L, diag.maxRecoveryLatencyMs)
        assertEquals(30L, diag.avgRecoveryLatencyMs)
        assertEquals(2, diag.duplicateSessionAttemptsPrevented)
        assertEquals(AudioInputState.LISTENING, diag.inputState)
    }

    // TEST F: OpenRouter shared connection pool/DNS, latency recording & :free tier protection
    @Test
    fun `test F - OpenRouter shares resilient connection pool DNS, records TTS latency, and protects free tier`() {
        val clientA = NetworkResilience.buildResilientOkHttpClient()
        val clientB = NetworkResilience.buildResilientOkHttpClient()
        assertSame("ConnectionPool must be shared across AI requests", clientA.connectionPool, clientB.connectionPool)
        assertSame("ResilientDns must be shared across AI requests", clientA.dns, clientB.dns)

        val aiEngine = AIEngine(
            geminiClient = GeminiClient(null, context),
            groqClient = GroqClient(null, context),
            optionalClient = UniversalOptionalAiClient(null, context),
            openAiCompatClient = OpenAiCompatibleProviderClient(null, context)
        )
        aiEngine.recordTtsStartLatency(128L)
        assertEquals(128L, aiEngine.diagnostics.value.lastTtsStartLatencyMs)
        assertTrue(aiEngine.diagnostics.value.lastTotalTurnLatencyMs >= 128L)

        // OpenRouter :free tier guard remains active
        assertTrue(OpenAiCompatibleProviderClient.isFreeTierModel(AiProviderType.OPENROUTER, "qwen/qwen-2.5-72b-instruct:free"))
        assertTrue(
            OpenAiCompatibleProviderClient.hasFreeTierConstraintConflict(
                provider = AiProviderType.OPENROUTER,
                currentModelId = "qwen/qwen-2.5-72b-instruct:free",
                candidateModelId = "openai/gpt-4o",
                paidSwitchApproved = false,
                hasPositiveBalance = false
            )
        )
    }

    // TEST G: Dual Floating Waveform minimal overlays (0 TextViews, 0 close buttons, 0 mic glyphs) + 4 persistent notification controls
    @Test
    fun `test G - floating orb renders dual animated waveform canvases with zero text views or close buttons`() {
        ShadowSettings.setCanDrawOverlays(true)
        val app = context.applicationContext as AYRAAIApplication
        app.sessionStateHolder.startSession()
        app.sessionStateHolder.setListening(partialText = "পরীক্ষা চলছে", rmsDb = 3.0f)

        val controller = Robolectric.buildService(FloatingOrbService::class.java)
        val service = controller.create().startCommand(0, 0).get()
        Shadows.shadowOf(service).lastForegroundNotification.let { notif ->
            assertNotNull("Persistent notification must stay attached", notif)
            assertEquals(4, notif.actions?.size ?: 0)
        }

        val primaryField = FloatingOrbService::class.java.getDeclaredField("primaryOrbContainer").apply {
            isAccessible = true
        }
        val backupField = FloatingOrbService::class.java.getDeclaredField("backupOrbContainer").apply {
            isAccessible = true
        }
        val primaryContainer = primaryField.get(service) as? LinearLayout
        val backupContainer = backupField.get(service) as? LinearLayout
        assertNotNull("Primary waveform container must attach when overlay permission is granted", primaryContainer)
        assertNotNull("Backup waveform container must attach when overlay permission is granted", backupContainer)
        assertEquals("Primary overlay container must hold ONLY the single animated waveform view", 1, primaryContainer!!.childCount)
        assertEquals("Backup overlay container must hold ONLY the single animated waveform view", 1, backupContainer!!.childCount)
        assertEquals("FloatingWaveformCanvasView", primaryContainer.getChildAt(0).javaClass.simpleName)
        assertEquals("FloatingWaveformCanvasView", backupContainer.getChildAt(0).javaClass.simpleName)

        fun collectTextViews(group: ViewGroup): Int {
            var count = 0
            for (i in 0 until group.childCount) {
                val child = group.getChildAt(i)
                if (child is TextView) count++
                if (child is ViewGroup) count += collectTextViews(child)
            }
            return count
        }
        assertEquals("Primary Floating Waveform overlay must have 0 TextViews", 0, collectTextViews(primaryContainer))
        assertEquals("Backup Floating Waveform overlay must have 0 TextViews", 0, collectTextViews(backupContainer))

        val serviceSource = File("src/main/java/com/example/overlay/FloatingOrbService.kt")
            .takeIf { it.exists() }
            ?: File("app/src/main/java/com/example/overlay/FloatingOrbService.kt")
        if (serviceSource.exists()) {
            assertFalse("FloatingOrbService must not draw microphone icons", serviceSource.readText().contains("drawMinimalMicrophone"))
        }

        val intentActions = listOf(
            FloatingOrbService.ACTION_TAP_TO_TALK,
            FloatingOrbService.ACTION_PAUSE_SESSION,
            FloatingOrbService.ACTION_RESUME_SESSION,
            FloatingOrbService.ACTION_STOP
        )
        assertTrue(intentActions.all { it.startsWith("com.example.overlay.ACTION_") })
        controller.destroy()
    }

    // TEST H: Direct concise natural Bengali conversation rules (no "হে বস" / "আর কিছু লাগবে?")
    @Test
    fun `test H - system prompt and greeting templates forbid repetitive বস or closing filler prompts`() {
        val aiEngine = AIEngine(
            geminiClient = GeminiClient(null, context),
            groqClient = GroqClient(null, context),
            optionalClient = UniversalOptionalAiClient(null, context),
            openAiCompatClient = OpenAiCompatibleProviderClient(null, context)
        )
        val prompt = aiEngine.buildSystemPromptForTest(AyraSettings())
        assertTrue(prompt.contains("NEVER use repetitive filler phrases"))
        assertTrue(prompt.contains("হে বস"))
        assertTrue(prompt.contains("হ্যালো বস"))
        assertTrue(prompt.contains("আর কিছু লাগবে?"))
        assertTrue(prompt.contains("Match length strictly to intent"))
        assertTrue(prompt.contains("PERMANENT BENGALI-ONLY POLICY"))

        val defaultGreeting = SettingsRepository.buildPersonalizedGreeting(AyraSettings())
        val namedGreeting = SettingsRepository.buildPersonalizedGreeting(AyraSettings(userPreferredName = "শাহী"))
        assertFalse(defaultGreeting.contains("বস"))
        assertFalse(namedGreeting.contains("বস"))
        assertTrue(namedGreeting.contains("শাহী"))
    }

    // TEST I: Fast offline action routing & app launch candidate resolution
    @Test
    fun `test I - offline command and app resolution path triggers actions cleanly`() {
        val actionEngine = ActionEngine(context)
        val ytPlan = actionEngine.tryOfflineCommand("YouTube খোলো")
        assertNotNull(ytPlan)
        assertEquals(AyraIntentType.OPEN_YOUTUBE, ytPlan!!.intent)

        val settingsPlan = actionEngine.tryOfflineCommand("সেটিংস খোলো")
        assertNotNull(settingsPlan)

        val selfAppRes = actionEngine.resolveLaunchableAppCandidate("AYRA AI")
        assertTrue(
            "ActionEngine resolves installed package cleanly or reports NotFound without crashing",
            selfAppRes is ActionEngine.AppLaunchResolution.Matched || selfAppRes is ActionEngine.AppLaunchResolution.NotFound
        )
    }

    // TEST J: Cartesia & ElevenLabs TTS ducking, empty stream safety, and playback stop
    @Test
    fun `test J - Cartesia and ElevenLabs support barge-in ducking and empty stream guards`() = runTest {
        val emptyClient = OkHttpClient.Builder()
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

        val keyStore = ApiKeyStore(context)
        keyStore.saveKey(ApiProviderKey.CARTESIA, "car_test_key_123456")
        keyStore.saveKey(ApiProviderKey.ELEVENLABS, "el_test_key_123456")

        val cartesia = CartesiaTtsClient(context, keyStore)
        val elevenLabs = ElevenLabsTtsClient(context, keyStore, okHttpClientOverride = emptyClient)

        // Ducking & stop calls must be safe even when no hardware AudioTrack is running
        cartesia.setPlaybackDucked(true)
        cartesia.setPlaybackDucked(false)
        cartesia.stopPlayback()

        elevenLabs.setPlaybackDucked(true)
        elevenLabs.setPlaybackDucked(false)
        val emptyRes = elevenLabs.streamSpeak("পরীক্ষা", "voice_id_test")
        assertTrue("0-byte stream must fail cleanly", emptyRes.isFailure)
        elevenLabs.stopPlayback()
    }

    // TEST K: Silent audio guarantee (zero ToneGenerator chimes in app source)
    @Test
    fun `test K - app main sources contain zero ToneGenerator beep chimes`() {
        val srcRoot = File("src/main/java").takeIf { it.exists() } ?: File("app/src/main/java")
        assertTrue("Main source tree must exist", srcRoot.exists())
        val toneHits = srcRoot.walkTopDown()
            .filter { it.isFile && it.extension == "kt" }
            .filter { "ToneGenerator" in it.readText() }
            .map { it.name }
            .toList()
        assertTrue("Zero files may invoke ToneGenerator chimes: $toneHits", toneHits.isEmpty())
    }

    // TEST L: Firebase configuration preserved, low-RAM safety & zero broad storage permissions
    @Test
    fun `test L - firebase config earn-money-e8092, play permissions, and low-RAM settings remain intact`() {
        val firebaseApp = com.google.firebase.FirebaseApp.getApps(context).firstOrNull()
            ?: com.google.firebase.FirebaseApp.initializeApp(context)
        assertNotNull(firebaseApp)
        assertEquals("earn-money-e8092", firebaseApp!!.options.projectId)

        val fm = FirebaseManager(context)
        fm.refreshLocalModeStatus(cloudSyncEnabled = true)
        assertEquals("https://earn-money-e8092-default-rtdb.firebaseio.com", fm.status.value.configuredDatabaseUrl)
        fm.release()

        val pkgInfo = context.packageManager.getPackageInfo(
            context.packageName,
            android.content.pm.PackageManager.GET_PERMISSIONS
        )
        val perms = pkgInfo.requestedPermissions?.toSet() ?: emptySet()
        assertFalse(Manifest.permission.READ_EXTERNAL_STORAGE in perms)
        assertFalse(Manifest.permission.WRITE_EXTERNAL_STORAGE in perms)
        assertFalse(Manifest.permission.READ_MEDIA_IMAGES in perms)
        assertFalse(Manifest.permission.READ_MEDIA_VIDEO in perms)

        val lowRamSettings = AyraSettings(lowEndModeOption = LowEndModeOption.FORCE_LOW)
        assertEquals(LowEndModeOption.FORCE_LOW, lowRamSettings.lowEndModeOption)
    }
}
