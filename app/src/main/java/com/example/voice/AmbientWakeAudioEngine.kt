package com.example.voice

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.NoiseSuppressor
import android.util.Log
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.sqrt

private const val TAG = "AmbientWakeAudio"
private const val SAMPLE_RATE = 16000

data class AmbientWakeState(
    val isActive: Boolean = false,
    val isWakeWordMode: Boolean = false,
    val isAmbientMode: Boolean = false,
    val statusLabel: String = "বন্ধ",
    val limitationDisclosure: String = "অ্যাপ বা ফ্লোটিং অর্ভ সার্ভিস চালু থাকা অবস্থায় কম-পাওয়ার ভয়েস ডিটেকশন কাজ করে। গভীর ডোজ বা স্ক্রিন লকে সব ডিভাইসে ব্যাকগ্রাউন্ড ওয়েক ওয়ার্ড সমর্থিত নাও হতে পারে।",
    val hardwareAecAvailable: Boolean = runCatching { AcousticEchoCanceler.isAvailable() }.getOrDefault(false),
    val hardwareNsAvailable: Boolean = runCatching { NoiseSuppressor.isAvailable() }.getOrDefault(false)
)

class AmbientWakeAudioEngine(
    private val context: Context
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _state = MutableStateFlow(AmbientWakeState())
    val state: StateFlow<AmbientWakeState> = _state.asStateFlow()

    private var monitorJob: Job? = null

    @Volatile
    private var activeAudioRecord: AudioRecord? = null

    @Volatile
    private var suppressTriggersUntilMs: Long = 0L

    @Volatile
    private var pausedForRecognition: Boolean = false

    init {
        SharedMicSessionController.registerReleaseHook(MicOwner.AMBIENT_WAKE) {
            pauseForRecognition()
        }
    }

    fun hasMicPermission(): Boolean {
        return ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
    }

    fun suppressTemporarily(durationMs: Long = DEFAULT_COOLDOWN_MS) {
        suppressTriggersUntilMs = System.currentTimeMillis() + durationMs
    }

    /**
     * Releases any active AudioRecord before SpeechRecognizer acquires the microphone,
     * eliminating hardware contention (ERROR_AUDIO / ERROR_RECOGNIZER_BUSY) and repeated mic chimes.
     */
    suspend fun pauseForRecognition() {
        pausedForRecognition = true
        suppressTemporarily(DEFAULT_COOLDOWN_MS)
        val job = monitorJob
        monitorJob = null
        if (job != null) {
            runCatching { job.cancelAndJoin() }
        }
        withContext(Dispatchers.IO) {
            activeAudioRecord?.let { rec ->
                runCatching { rec.stop() }
                runCatching { rec.release() }
            }
            activeAudioRecord = null
        }
        // Small hardware settle delay before SpeechRecognizer starts
        delay(45L)
    }

    fun resumeAfterRecognition() {
        pausedForRecognition = false
    }

    fun isPausedForRecognition(): Boolean = pausedForRecognition

    @SuppressLint("MissingPermission")
    fun startMonitoring(
        ambientMode: Boolean,
        wakeWordMode: Boolean,
        isSpeakingOrBusy: () -> Boolean,
        isSpeakingProvider: () -> Boolean = { false },
        onLiveRms: (Float) -> Unit = {},
        onSpeechOnsetDetected: () -> Unit
    ): Boolean {
        if (!SharedMicSessionController.isOwnedBy(MicOwner.AMBIENT_WAKE)) {
            val activeOwner = SharedMicSessionController.activeOwner.value
            if (activeOwner != MicOwner.NONE &&
                !SharedMicSessionController.canPreempt(MicOwner.AMBIENT_WAKE, activeOwner)
            ) {
                _state.value = _state.value.copy(
                    isActive = false,
                    statusLabel = "মাইক্রোফোন অন্য রেকর্ডিংয়ে ব্যবহৃত হচ্ছে"
                )
                return false
            }
        }
        val started = startMonitoringInternal(
            ambientMode = ambientMode,
            wakeWordMode = wakeWordMode,
            isSpeakingOrBusy = isSpeakingOrBusy,
            isSpeakingProvider = isSpeakingProvider,
            onLiveRms = onLiveRms,
            onSpeechOnsetDetected = onSpeechOnsetDetected
        )
        return started
    }

    @SuppressLint("MissingPermission")
    private fun startMonitoringInternal(
        ambientMode: Boolean,
        wakeWordMode: Boolean,
        isSpeakingOrBusy: () -> Boolean,
        isSpeakingProvider: () -> Boolean = { false },
        onLiveRms: (Float) -> Unit = {},
        onSpeechOnsetDetected: () -> Unit
    ): Boolean {
        pausedForRecognition = false
        if (!ambientMode && !wakeWordMode) {
            stopMonitoring()
            return false
        }
        if (!hasMicPermission()) {
            _state.value = _state.value.copy(
                isActive = false,
                isAmbientMode = false,
                isWakeWordMode = false,
                statusLabel = "মাইক্রোফোন অনুমতি প্রয়োজন"
            )
            return false
        }
        if (monitorJob?.isActive == true) {
            _state.value = _state.value.copy(
                isActive = true,
                isAmbientMode = ambientMode,
                isWakeWordMode = wakeWordMode,
                statusLabel = when {
                    ambientMode -> "নিরবচ্ছিন্ন অ্যাম্বিয়েন্ট লিসেনিং সক্রিয়"
                    else -> "\"Hey AYRA\" ওয়েক ওয়ার্ড প্রস্তুত"
                }
            )
            return true
        }

        _state.value = _state.value.copy(
            isActive = true,
            isAmbientMode = ambientMode,
            isWakeWordMode = wakeWordMode,
            statusLabel = when {
                ambientMode -> "নিরবচ্ছিন্ন অ্যাম্বিয়েন্ট লিসেনিং সক্রিয়"
                else -> "\"Hey AYRA\" ওয়েক ওয়ার্ড প্রস্তুত"
            }
        )

        monitorJob = scope.launch {
            val acquired = SharedMicSessionController.acquire(
                requester = MicOwner.AMBIENT_WAKE,
                preemptLowerPriority = false
            )
            if (!acquired || pausedForRecognition) {
                if (acquired) {
                    SharedMicSessionController.releaseImmediateIfOwner(MicOwner.AMBIENT_WAKE)
                }
                _state.value = _state.value.copy(
                    isActive = false,
                    isAmbientMode = false,
                    isWakeWordMode = false,
                    statusLabel = if (pausedForRecognition) "ভয়েস ইনপুটের জন্য বিরতি" else "মাইক্রোফোন অন্য কাজে ব্যবহৃত হচ্ছে"
                )
                return@launch
            }

            val minBuf = AudioRecord.getMinBufferSize(
                SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT
            ).coerceAtLeast(3200)

            // Acquire ownership BEFORE opening hardware AudioRecord (prevents Mic contention / L3)
            val audioRecord = runCatching {
                AudioRecord(
                    MediaRecorder.AudioSource.VOICE_COMMUNICATION,
                    SAMPLE_RATE,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                    minBuf * 2
                ).takeIf { it.state == AudioRecord.STATE_INITIALIZED }
            }.getOrNull() ?: runCatching {
                AudioRecord(
                    MediaRecorder.AudioSource.VOICE_RECOGNITION,
                    SAMPLE_RATE,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                    minBuf * 2
                )
            }.getOrNull()

            if (audioRecord == null || audioRecord.state != AudioRecord.STATE_INITIALIZED) {
                runCatching { audioRecord?.release() }
                SharedMicSessionController.releaseImmediateIfOwner(MicOwner.AMBIENT_WAKE)
                _state.value = _state.value.copy(
                    isActive = false,
                    isAmbientMode = false,
                    isWakeWordMode = false,
                    statusLabel = "মাইক্রোফোন হার্ডওয়্যার ব্যস্ত বা অপ্রাপ্ত"
                )
                return@launch
            }
            activeAudioRecord = audioRecord

            val sessionId = audioRecord.audioSessionId
            val ns = runCatching {
                if (NoiseSuppressor.isAvailable()) NoiseSuppressor.create(sessionId)?.apply { enabled = true } else null
            }.getOrNull()
            val aec = runCatching {
                if (AcousticEchoCanceler.isAvailable()) AcousticEchoCanceler.create(sessionId)?.apply { enabled = true } else null
            }.getOrNull()

            val buffer = ShortArray(1600) // ~100ms per frame at 16kHz
            var consecutiveVoiceFrames = 0

            try {
                audioRecord.startRecording()
                while (isActive && !pausedForRecognition && SharedMicSessionController.isOwnedBy(MicOwner.AMBIENT_WAKE)) {
                    val now = System.currentTimeMillis()
                    val ayraSpeaking = isSpeakingProvider()
                    val read = audioRecord.read(buffer, 0, buffer.size)

                    // Drain audio frames continuously even while suppressed so kernel ring buffer never delivers stale spikes
                    if ((!ayraSpeaking && isSpeakingOrBusy()) || now < suppressTriggersUntilMs) {
                        consecutiveVoiceFrames = 0
                        onLiveRms(0f)
                        delay(if (read > 0) 30L else 120L)
                        continue
                    }

                    val threshold = if (ayraSpeaking) SPEAKING_BARGE_IN_THRESHOLD else SPEECH_ONSET_THRESHOLD
                    if (read > 0) {
                        val rms = computeAudioFrameRms(buffer, read)
                        onLiveRms((rms * 4.5f).coerceIn(0f, 1f))
                        if (rms >= threshold) {
                            consecutiveVoiceFrames++
                            if (consecutiveVoiceFrames >= REQUIRED_CONSECUTIVE_FRAMES) {
                                consecutiveVoiceFrames = 0
                                suppressTemporarily(BARGE_IN_COOLDOWN_MS)
                                onSpeechOnsetDetected()
                            }
                        } else {
                            consecutiveVoiceFrames = 0
                        }
                    } else {
                        delay(100L)
                    }
                    delay(35L)
                }
            } catch (e: Exception) {
                Log.w(TAG, "Ambient VAD monitor stopped cleanly", e)
            } finally {
                onLiveRms(0f)
                runCatching { audioRecord.stop() }
                runCatching { ns?.release() }
                runCatching { aec?.release() }
                runCatching { audioRecord.release() }
                if (activeAudioRecord === audioRecord) {
                    activeAudioRecord = null
                }
                SharedMicSessionController.releaseImmediateIfOwner(MicOwner.AMBIENT_WAKE)
                _state.value = _state.value.copy(
                    isActive = false,
                    isAmbientMode = false,
                    isWakeWordMode = false,
                    statusLabel = if (pausedForRecognition) "ভয়েস ইনপুটের জন্য বিরতি" else "বন্ধ"
                )
            }
        }
        return true
    }

    fun stopMonitoring() {
        pausedForRecognition = false
        monitorJob?.cancel()
        monitorJob = null
        activeAudioRecord?.let { rec ->
            runCatching { rec.stop() }
            runCatching { rec.release() }
        }
        activeAudioRecord = null
        SharedMicSessionController.releaseImmediateIfOwner(MicOwner.AMBIENT_WAKE)
        _state.value = _state.value.copy(
            isActive = false,
            isAmbientMode = false,
            isWakeWordMode = false,
            statusLabel = "বন্ধ"
        )
    }

    companion object {
        internal const val SPEECH_ONSET_THRESHOLD = 0.060f
        internal const val SPEAKING_BARGE_IN_THRESHOLD = 0.135f
        internal const val REQUIRED_CONSECUTIVE_FRAMES = 3
        internal const val DEFAULT_COOLDOWN_MS = 4500L
        internal const val BARGE_IN_COOLDOWN_MS = 2200L

        fun computeAudioFrameRms(samples: ShortArray, count: Int): Float {
            if (count <= 0) return 0f
            var sumSq = 0.0
            var sampled = 0
            var i = 0
            while (i < count && i < samples.size) {
                val normalized = samples[i].toDouble() / 32768.0
                sumSq += normalized * normalized
                sampled++
                i += 2 // downsample 2x for ultra-low CPU on Nokia C30
            }
            if (sampled == 0) return 0f
            return sqrt(sumSq / sampled).toFloat().coerceIn(0f, 1f)
        }

        fun isHeyAyraWakePhrase(spokenText: String): Boolean {
            val lower = spokenText.lowercase().trim()
            if (lower.isBlank()) return false
            val wakeTriggers = listOf(
                "hey ayra", "hi ayra", "hello ayra", "ok ayra", "ayra wake up",
                "হেই আয়রা", "হে আয়রা", "হেই আয়রা", "হে আয়রা",
                "হাই আয়রা", "হাই আয়রা", "ওকে আয়রা", "ওকে আয়রা",
                "আয়রা ওঠো", "আয়রা ওঠো", "আয়রা শোনো", "আয়রা শোনো"
            )
            return wakeTriggers.any { it in lower } ||
                lower == "ayra" || lower == "আয়রা" || lower == "আয়রা"
        }

        fun stripWakePhrasePrefix(spokenText: String): String {
            return spokenText
                .replace(Regex("(?i)^(hey|hi|hello|ok)?\\s*ayra[,।:\\s-]*"), "")
                .replace(Regex("^(হেই|হে|হাই|ওকে)?\\s*(আয়রা|আয়রা)[,।:\\s-]*"), "")
                .trim()
        }
    }
}
