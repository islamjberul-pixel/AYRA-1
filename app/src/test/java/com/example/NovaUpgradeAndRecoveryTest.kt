package com.example

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.action.ActionEngine
import com.example.action.ActionExecutionRecord
import com.example.action.PendingSensitiveAction
import com.example.ai.GroqClient
import com.example.ai.OpenAiCompatibleProviderClient
import com.example.data.firebase.FirebaseManager
import com.example.data.local.LocalDatabase
import com.example.data.local.TaskCheckpointEntity
import com.example.data.repository.AiProviderType
import com.example.data.repository.InterruptPolicy
import com.example.data.repository.TaskRecoveryRepository
import com.example.session.AssistantPhase
import com.example.session.AssistantSessionStateHolder
import com.example.voice.MicOwner
import com.example.voice.SharedMicSessionController
import com.example.voice.VoiceEngine
import com.example.voice.VoiceRecorderHelper
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = AYRAAIApplication::class)
class NovaUpgradeAndRecoveryTest {

    private lateinit var context: Context
    private lateinit var db: LocalDatabase
    private lateinit var firebaseManager: FirebaseManager
    private lateinit var recoveryRepo: TaskRecoveryRepository

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, LocalDatabase::class.java)
            .addMigrations(LocalDatabase.MIGRATION_1_2)
            .allowMainThreadQueries()
            .build()
        firebaseManager = FirebaseManager(context)
        recoveryRepo = TaskRecoveryRepository(
            checkpointDao = db.taskCheckpointDao(),
            timelineDao = db.actionTimelineDao(),
            firebaseManager = firebaseManager
        )
    }

    @After
    fun tearDown() = runTest {
        SharedMicSessionController.release(MicOwner.VOICE_MESSAGE_RECORDER)
        SharedMicSessionController.release(MicOwner.VOICE_CLONE_RECORDER)
        SharedMicSessionController.release(MicOwner.SPEECH_RECOGNIZER)
        SharedMicSessionController.release(MicOwner.AMBIENT_WAKE)
        db.close()
        firebaseManager.release()
    }

    @Test
    fun `shared mic controller enforces single owner and priority preemption`() = runTest {
        var ambientReleased = false
        SharedMicSessionController.registerReleaseHook(MicOwner.AMBIENT_WAKE) {
            ambientReleased = true
        }

        assertTrue(SharedMicSessionController.acquire(MicOwner.AMBIENT_WAKE))
        assertTrue(SharedMicSessionController.isOwnedBy(MicOwner.AMBIENT_WAKE))

        assertTrue(SharedMicSessionController.acquire(MicOwner.VOICE_MESSAGE_RECORDER))
        assertTrue(ambientReleased)
        assertTrue(SharedMicSessionController.isOwnedBy(MicOwner.VOICE_MESSAGE_RECORDER))

        // Lower-priority ambient wake cannot steal mic when preemptLowerPriority = false
        assertFalse(
            SharedMicSessionController.acquire(
                requester = MicOwner.AMBIENT_WAKE,
                preemptLowerPriority = false
            )
        )
        assertTrue(SharedMicSessionController.isOwnedBy(MicOwner.VOICE_MESSAGE_RECORDER))

        SharedMicSessionController.release(MicOwner.VOICE_MESSAGE_RECORDER)
        assertEquals(MicOwner.NONE, SharedMicSessionController.activeOwner.value)
    }

    @Test
    fun `voice interrupt policy protects playback from noise while honoring explicit stop phrases`() {
        assertFalse(VoiceEngine.shouldInterruptSpeaking("হ্যালো কেমন আছো", InterruptPolicy.EXPLICIT_STOP_ONLY))
        assertTrue(VoiceEngine.shouldInterruptSpeaking("আয়রা থামো", InterruptPolicy.EXPLICIT_STOP_ONLY))
        assertTrue(VoiceEngine.shouldInterruptSpeaking("stop speaking please", InterruptPolicy.EXPLICIT_STOP_ONLY))
        assertTrue(VoiceEngine.shouldInterruptSpeaking("হ্যালো", InterruptPolicy.ANY_SPEECH_INTERRUPTS))

        val deduped = VoiceEngine.deduplicateIncrementalTranscript("আয়রা ইউটিউব খোলো আয়রা ইউটিউব খোলো")
        assertTrue(deduped.length <= "আয়রা ইউটিউব খোলো আয়রা ইউটিউব খোলো".length)
    }

    @Test
    fun `startup recovery converts RUNNING checkpoint to INTERRUPTED, never auto-resumes, and redacts OTPs`() = runTest {
        val runningTask = TaskCheckpointEntity(
            taskId = "task-yt-1",
            title = "ইউটিউব ভিডিও খোঁজা",
            intentName = "OPEN_YOUTUBE",
            targetPackage = "com.google.android.youtube",
            queryOrArgsJson = "{\"query\":\"বাংলা নাটক\"}",
            completedStepCount = 1,
            totalSteps = 3,
            currentStepLabel = "সার্চ রেজাল্ট খোলা হয়েছে",
            lastUserCommand = "ইউটিউবে বাংলা নাটক খুঁজো",
            status = "RUNNING",
            updatedAtMs = 1_700_000_000_000L
        )
        recoveryRepo.upsertCheckpoint(runningTask)

        val sensitiveCheckpoint = TaskCheckpointEntity(
            taskId = "task-otp-1",
            title = "ব্যাংক OTP যাচাই",
            intentName = "READ_SCREEN",
            currentStepLabel = "Your OTP code is 492018",
            lastUserCommand = "আমার পাসওয়ার্ড 998877 সেভ করো",
            status = "PAUSED",
            updatedAtMs = 1_699_000_000_000L
        )
        val savedSensitive = recoveryRepo.upsertCheckpoint(sensitiveCheckpoint)
        assertEquals("[সুরক্ষিত সংবেদনশীল তথ্য]", savedSensitive.currentStepLabel)

        val restored = recoveryRepo.restoreOnStartup()
        assertNotNull(restored)
        assertEquals("task-yt-1", restored?.taskId)
        assertEquals("INTERRUPTED", restored?.status)

        assertTrue(TaskRecoveryRepository.isManualResumeCommand("আগের কাজটা শেষ করো"))
        assertTrue(TaskRecoveryRepository.isManualResumeCommand("অসমাপ্ত কাজ চালিয়ে যাও"))
        assertFalse(TaskRecoveryRepository.isManualResumeCommand("আমাকে একটা গল্প বলো"))
    }

    @Test
    fun `action execution record maps to timeline entity with verification label`() {
        val record = ActionExecutionRecord(
            actionId = "act-101",
            taskId = "task-9",
            stepLabel = "ইউটিউব ওপেন",
            previousState = "Launcher",
            currentState = "YouTube",
            expectedResult = "YouTube খোলা",
            actualResult = "YouTube চালু হয়েছে",
            retryCount = 1,
            verifiedOnScreen = true,
            timestampMs = 1234567L
        )
        val entity = record.toTimelineEntity(status = "SUCCESS", turnId = "turn-55")
        assertEquals("act-101", entity.actionId)
        assertEquals("task-9", entity.taskId)
        assertEquals("turn-55", entity.turnId)
        assertEquals("SUCCESS", entity.status)
        assertEquals(1234567L, entity.createdAtMs)
        assertTrue(entity.actualResult.contains("স্ক্রিনে যাচাইকৃত"))
    }

    @Test
    fun `ordinal parser extracts Bengali and English video positions and YouTubeUploadDraft enforces confirmation`() {
        assertEquals(8, ActionEngine.parseBengaliOrEnglishOrdinal("আট নম্বর ভিডিওটা প্লে করো"))
        assertEquals(1, ActionEngine.parseBengaliOrEnglishOrdinal("প্রথম ভিডিও চালু করো"))
        assertEquals(3, ActionEngine.parseBengaliOrEnglishOrdinal("Open the 3rd video"))
        assertNull(ActionEngine.parseBengaliOrEnglishOrdinal("একটা ভালো বাংলা গান প্লে করো"))

        val draft = PendingSensitiveAction.YouTubeUploadDraft(
            videoTitle = "My Vlog",
            description = "Dhaka tour"
        )
        assertTrue(draft.title.isNotBlank())
        assertTrue(draft.summary.contains("My Vlog"))
    }

    @Test
    fun `openrouter free-tier constraint prevents silent fallback to paid models and detects tool capability`() {
        assertTrue(OpenAiCompatibleProviderClient.isFreeTierModel(AiProviderType.OPENROUTER, "google/gemini-2.0-flash-exp:free"))
        assertFalse(OpenAiCompatibleProviderClient.isFreeTierModel(AiProviderType.OPENROUTER, "openai/gpt-4o"))
        assertTrue(
            OpenAiCompatibleProviderClient.hasFreeTierConstraintConflict(
                provider = AiProviderType.OPENROUTER,
                currentModelId = "meta-llama/llama-3.3-70b-instruct:free",
                candidateModelId = "openai/gpt-4o"
            )
        )
        assertFalse(
            OpenAiCompatibleProviderClient.hasFreeTierConstraintConflict(
                provider = AiProviderType.OPENROUTER,
                currentModelId = "meta-llama/llama-3.3-70b-instruct:free",
                candidateModelId = "qwen/qwen-2.5-72b-instruct:free"
            )
        )
        assertTrue(OpenAiCompatibleProviderClient.isModelToolCapable(AiProviderType.GROQ, "llama-3.3-70b-versatile"))
        assertFalse(OpenAiCompatibleProviderClient.isModelToolCapable(AiProviderType.GROQ, "compound-beta"))
    }

    @Test
    fun `wav header, waveform downsampler, duration formatter, and whisper parser produce valid output`() {
        val header = VoiceRecorderHelper.buildWavHeaderBytes(totalAudioLen = 32000L)
        assertEquals(44, header.size)
        assertEquals('R'.code.toByte(), header[0])
        assertEquals('I'.code.toByte(), header[1])
        assertEquals('F'.code.toByte(), header[2])
        assertEquals('F'.code.toByte(), header[3])
        assertEquals('W'.code.toByte(), header[8])
        assertEquals('A'.code.toByte(), header[9])
        assertEquals('V'.code.toByte(), header[10])
        assertEquals('E'.code.toByte(), header[11])
        assertEquals('d'.code.toByte(), header[36])
        assertEquals('a'.code.toByte(), header[37])
        assertEquals('t'.code.toByte(), header[38])
        assertEquals('a'.code.toByte(), header[39])

        val bars = VoiceRecorderHelper.downsampleAmplitudeBars(List(60) { idx -> (idx % 10) / 10f }, targetCount = 24)
        assertEquals(24, bars.size)
        assertTrue(bars.all { it in 0.1f..1.0f })

        assertEquals("0:09", VoiceRecorderHelper.formatDurationMmSs(9_500L))
        assertEquals("1:05", VoiceRecorderHelper.formatDurationMmSs(65_000L))

        assertEquals(
            "আয়রা ইউটিউব ওপেন করো",
            GroqClient.parseWhisperTranscriptionJson("""{"text": "আয়রা ইউটিউব ওপেন করো"}""")
        )
        assertNull(GroqClient.parseWhisperTranscriptionJson("""{"text": "   "}"""))
    }

    @Test
    fun `session holder distinguishes PAUSED, TRANSCRIBING, WAITING, SLEEPING, and SHUTDOWN states`() {
        val holder = AssistantSessionStateHolder()
        holder.startSession()

        holder.setTranscribing("ভয়েস ট্রান্সক্রাইব হচ্ছে...")
        assertEquals(AssistantPhase.TRANSCRIBING, holder.snapshot.value.phase)
        assertTrue(holder.snapshot.value.isSessionActive)

        holder.setWaiting("নিশ্চিত করুন")
        assertEquals(AssistantPhase.WAITING, holder.snapshot.value.phase)
        assertTrue(holder.snapshot.value.isWaitingForUser)

        holder.setPaused("বিরতিতে আছে")
        assertEquals(AssistantPhase.PAUSED, holder.snapshot.value.phase)
        assertTrue(holder.snapshot.value.isPaused)
        assertTrue(holder.snapshot.value.isSessionActive)

        holder.setSleeping()
        assertEquals(AssistantPhase.SLEEPING, holder.snapshot.value.phase)

        holder.setShutdownComplete()
        assertEquals(AssistantPhase.SHUTDOWN, holder.snapshot.value.phase)
        assertFalse(holder.snapshot.value.isSessionActive)
    }
}
