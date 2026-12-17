package com.example

import android.content.Context
import android.media.AudioManager
import androidx.test.core.app.ApplicationProvider
import com.example.ai.AlreadyStreamedException
import com.example.ai.DualAiArbitrationController
import com.example.ai.RespondingAiRole
import com.example.data.repository.AiProviderType
import com.example.data.repository.SettingsRepository
import com.example.security.SharedAiProvider
import com.example.session.AssistantPhase
import com.example.session.AssistantSessionSnapshot
import com.example.voice.AudioSessionDiagnostics
import com.example.voice.CartesiaTtsClient
import com.example.voice.LiveTranscriptProcessor
import com.example.voice.MicOwner
import com.example.voice.SharedMicSessionController
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = AYRAAIApplication::class)
class VoiceEngineDiagnosticFixesTest {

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

    @Test
    fun `M1 preserves Bengali reduplicated words while collapsing STT stutters`() {
        assertEquals(
            "না না আমি যাব না",
            LiveTranscriptProcessor.processFinal("না না আমি যাব না")
        )
        assertEquals(
            "এক এক করে বলো",
            LiveTranscriptProcessor.processFinal("এক এক করে বলো")
        )
        assertEquals(
            "ধীরে ধীরে কাজ করো",
            LiveTranscriptProcessor.processFinal("ধীরে ধীরে কাজ করো")
        )
        // 3rd+ duplicate still collapses cleanly
        assertEquals(
            "না না আমি যাব",
            LiveTranscriptProcessor.processFinal("না না না আমি যাব")
        )
        // Existing Prompt20 stutter collapse contracts remain intact
        assertEquals(
            "হ্যালো আয়রা",
            LiveTranscriptProcessor.processFinal("হ্যালো হ্যালো আয়রা")
        )
        assertEquals(
            "Scroll Down",
            LiveTranscriptProcessor.processFinal("Scroll Down Scroll Down")
        )
    }

    @Test
    fun `H3 DualAiArbitrationController never fails over to backup after primary emits output`() = runTest {
        val controller = DualAiArbitrationController(primaryDeadlineMs = 120L)
        val backupCalls = AtomicInteger(0)
        var emitted = false

        val slowSuccessResult = controller.arbitrateStreamingTurn(
            hasBackupReady = true,
            hasEmittedOutput = { emitted },
            runPrimary = {
                delay(40L)
                emitted = true
                delay(180L) // exceeds primaryDeadlineMs AFTER first token emitted
                Result.success("হ্যালো, আমি উত্তর দিচ্ছি।" to AiProviderType.OPENROUTER)
            },
            runBackup = {
                backupCalls.incrementAndGet()
                Result.success("Backup reply" to AiProviderType.OPENROUTER)
            }
        )

        assertEquals(RespondingAiRole.PRIMARY, slowSuccessResult.respondingRole)
        assertFalse(slowSuccessResult.failoverTriggered)
        assertTrue(slowSuccessResult.result.isSuccess)
        assertEquals(0, backupCalls.get())

        // Mid-stream failure AFTER emitting must wrap as AlreadyStreamedException and NOT call Backup
        emitted = false
        val postEmitFailureResult = controller.arbitrateStreamingTurn(
            hasBackupReady = true,
            hasEmittedOutput = { emitted },
            runPrimary = {
                delay(25L)
                emitted = true
                Result.failure(IllegalStateException("Network drop mid-stream"))
            },
            runBackup = {
                backupCalls.incrementAndGet()
                Result.success("Backup reply" to AiProviderType.OPENROUTER)
            }
        )

        assertEquals(RespondingAiRole.PRIMARY, postEmitFailureResult.respondingRole)
        assertFalse(postEmitFailureResult.failoverTriggered)
        assertTrue(postEmitFailureResult.result.exceptionOrNull() is AlreadyStreamedException)
        assertEquals(0, backupCalls.get())

        // Pre-first-token timeout BEFORE any emission MUST trigger Backup failover
        emitted = false
        val preTokenTimeoutResult = controller.arbitrateStreamingTurn(
            hasBackupReady = true,
            hasEmittedOutput = { emitted },
            runPrimary = {
                delay(350L) // never emits before 120ms deadline
                Result.success("Too late" to AiProviderType.OPENROUTER)
            },
            runBackup = {
                backupCalls.incrementAndGet()
                Result.success("Backup fast reply" to AiProviderType.OPENROUTER)
            }
        )

        assertEquals(RespondingAiRole.BACKUP, preTokenTimeoutResult.respondingRole)
        assertTrue(preTokenTimeoutResult.failoverTriggered)
        assertTrue(preTokenTimeoutResult.result.isSuccess)
        assertEquals(1, backupCalls.get())
    }

    @Test
    fun `H2 and M4 Cartesia SSE error parsing and PCM fade-in prevent silent failures and speaker pops`() {
        val errorEvent = """data: {"type":"error","error":"invalid voice id"}"""
        assertEquals("invalid voice id", CartesiaTtsClient.extractSseErrorMessage(errorEvent))
        assertNull(CartesiaTtsClient.extractSseAudioBase64(errorEvent))

        val doneEvent = """data: {"type":"done"}"""
        assertNull(CartesiaTtsClient.extractSseErrorMessage(doneEvent))
        assertNull(CartesiaTtsClient.extractSseAudioBase64(doneEvent))

        val chunkEvent = """data: {"type":"chunk","data":"AAAAAQ=="}"""
        assertNull(CartesiaTtsClient.extractSseErrorMessage(chunkEvent))
        assertEquals("AAAAAQ==", CartesiaTtsClient.extractSseAudioBase64(chunkEvent))

        // Build constant PCM-16 sample stream (10000 amplitude across 200 samples = 400 bytes)
        val sampleCount = 200
        val pcm = ByteArray(sampleCount * 2)
        for (i in 0 until sampleCount) {
            val s = 10000
            pcm[i * 2] = (s and 0xFF).toByte()
            pcm[i * 2 + 1] = ((s shr 8) and 0xFF).toByte()
        }
        CartesiaTtsClient.applyLinearFadeIn(pcm, rampSamples = 100)

        fun readSample(index: Int): Int {
            val lo = pcm[index * 2].toInt() and 0xFF
            val hi = pcm[index * 2 + 1].toInt()
            return ((hi shl 8) or lo).toShort().toInt()
        }

        assertEquals(0, readSample(0))
        assertTrue(readSample(50) in 4900..5100)
        assertEquals(10000, readSample(100))
        assertEquals(10000, readSample(199))
    }

    @Test
    fun `L3 SharedMicSessionController ownership acquisition and immediate release remain consistent`() = runBlocking {
        assertTrue(SharedMicSessionController.acquire(MicOwner.AMBIENT_WAKE))
        assertTrue(SharedMicSessionController.isOwnedBy(MicOwner.AMBIENT_WAKE))

        // Higher priority SPEECH_RECOGNIZER preempts AMBIENT_WAKE
        assertTrue(SharedMicSessionController.acquire(MicOwner.SPEECH_RECOGNIZER))
        assertTrue(SharedMicSessionController.isOwnedBy(MicOwner.SPEECH_RECOGNIZER))
        assertFalse(SharedMicSessionController.isOwnedBy(MicOwner.AMBIENT_WAKE))

        // Immediate release of wrong owner is ignored; right owner clears immediately
        SharedMicSessionController.releaseImmediateIfOwner(MicOwner.AMBIENT_WAKE)
        assertTrue(SharedMicSessionController.isOwnedBy(MicOwner.SPEECH_RECOGNIZER))

        SharedMicSessionController.releaseImmediateIfOwner(MicOwner.SPEECH_RECOGNIZER)
        assertTrue(SharedMicSessionController.isOwnedBy(MicOwner.NONE))

        // Concurrent acquisition never leaves corrupt ownership
        val jobs = (1..8).map { idx ->
            launch {
                val owner = if (idx % 2 == 0) MicOwner.AMBIENT_WAKE else MicOwner.SPEECH_RECOGNIZER
                SharedMicSessionController.acquire(owner)
                SharedMicSessionController.releaseImmediateIfOwner(owner)
            }
        }
        jobs.forEach { it.join() }
        SharedMicSessionController.release(MicOwner.AMBIENT_WAKE)
        SharedMicSessionController.release(MicOwner.SPEECH_RECOGNIZER)
        assertTrue(SharedMicSessionController.isOwnedBy(MicOwner.NONE))
    }

    @Test
    fun `M7 software mic mute surfaces in diagnostics without falsely tripping hardware sensor privacy`() {
        val am = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val originalMute = am.isMicrophoneMute
        try {
            am.isMicrophoneMute = true
            assertTrue(AudioSessionDiagnostics.isOsMicPrivacyBlocked(context))
            assertFalse(AudioSessionDiagnostics.isOsSensorPrivacyToggleBlocked(context))
        } finally {
            am.isMicrophoneMute = originalMute
        }
    }

    @Test
    fun `NEW-3 top-level SettingsRepository mutations synchronize into active API Group`() = runBlocking {
        val repo = SettingsRepository(context)
        repo.setActiveApiGroup(2)

        repo.saveGeminiConnectionMetadata(
            selectedModelId = "gemini-2.5-flash",
            displayName = "Gemini 2.5 Flash",
            availableModels = listOf("gemini-2.5-flash"),
            connected = true
        )
        repo.setSelectedGeminiModel("gemini-2.5-pro", "Gemini 2.5 Pro")
        repo.setGroqModelId("llama-3.3-70b-versatile")
        repo.setDedicatedProviderEnabled(AiProviderType.GROQ, true)

        val settings = repo.settingsFlow.first()
        val group2 = settings.apiGroups[2]!!
        assertEquals("gemini-2.5-pro", group2.slotFor(SharedAiProvider.GEMINI).selectedModelId)
        assertTrue(group2.slotFor(SharedAiProvider.GEMINI).enabled)
        assertEquals("llama-3.3-70b-versatile", group2.slotFor(SharedAiProvider.GROQ).selectedModelId)
        assertTrue(group2.slotFor(SharedAiProvider.GROQ).enabled)
    }

    @Test
    fun `H4, NEW-1, NEW-2 and Play policy source invariants remain intact after repairs`() {
        val floatingOrbSrc = readMainSource("overlay/FloatingOrbService.kt")
        assertTrue(floatingOrbSrc.contains("snapshot.isVoiceConversationActive ||"))
        assertTrue(floatingOrbSrc.contains("PARTIAL_WAKE_LOCK"))
        assertTrue(floatingOrbSrc.contains("onTaskRemoved"))

        val manifestSrc = File("app/src/main/AndroidManifest.xml").let {
            if (it.exists()) it else File("src/main/AndroidManifest.xml")
        }.readText()
        assertTrue(manifestSrc.contains("android.permission.WAKE_LOCK"))

        val accessibilitySrc = readMainSource("accessibility/AYRAAccessibilityService.kt")
        assertTrue(accessibilitySrc.contains("Build.VERSION.SDK_INT >= Build.VERSION_CODES.O"))

        val healthSrc = readMainSource("health/SystemHealthMonitor.kt")
        assertFalse(healthSrc.contains("ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS"))

        val assistantCoordSrc = readMainSource("session/AssistantCoordinator.kt")
        assertTrue(assistantCoordSrc.contains("ambientWakeAudioEngine.resumeAfterRecognition()"))
        assertTrue(assistantCoordSrc.contains("isTransientRecovering"))

        val snap = AssistantSessionSnapshot(
            isSessionActive = true,
            isVoiceConversationActive = true,
            phase = AssistantPhase.SPEAKING,
            isMicrophoneLive = false
        )
        assertTrue(snap.isVoiceConversationActive)
        assertFalse(snap.shutdownComplete)
    }

    private fun readMainSource(relPath: String): String {
        val candidates = listOf(
            File("app/src/main/java/com/example/$relPath"),
            File("src/main/java/com/example/$relPath")
        )
        val file = candidates.firstOrNull { it.exists() }
            ?: error("Source file not found: $relPath")
        return file.readText()
    }
}
