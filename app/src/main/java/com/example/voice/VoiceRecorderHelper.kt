package com.example.voice

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaMetadataRetriever
import android.media.MediaPlayer
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.NoiseSuppressor
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile
import kotlin.math.sqrt

private const val TAG = "VoiceRecorderHelper"
private const val SAMPLE_RATE = 24000
private const val VOICE_MSG_SAMPLE_RATE = 16000
private const val MAX_RECORD_SECONDS = 30
private const val MAX_VOICE_MSG_MS = 180_000L
private const val MIN_CLONE_SECONDS = 5
private const val MAX_UPLOAD_BYTES = 16L * 1024L * 1024L

sealed interface VoiceCloneClipState {
    data object Idle : VoiceCloneClipState
    data class Recording(val elapsedSeconds: Int, val level: Float) : VoiceCloneClipState
    data class Ready(
        val file: File,
        val durationSeconds: Int,
        val displayName: String,
        val isRecorded: Boolean,
        val isPreviewPlaying: Boolean = false
    ) : VoiceCloneClipState
    data class Error(val message: String) : VoiceCloneClipState
}

sealed interface VoiceMessageDraftState {
    data object Idle : VoiceMessageDraftState
    data class Recording(
        val elapsedMs: Long,
        val amplitudeBars: List<Float>
    ) : VoiceMessageDraftState
    data class Paused(
        val elapsedMs: Long,
        val amplitudeBars: List<Float>,
        val wavFile: File
    ) : VoiceMessageDraftState
    data class Ready(
        val wavFile: File,
        val durationMs: Long,
        val waveformBars: List<Float>,
        val isPreviewPlaying: Boolean = false,
        val previewProgress: Float = 0f
    ) : VoiceMessageDraftState
    data class Error(val message: String) : VoiceMessageDraftState
}

class VoiceRecorderHelper(private val context: Context) {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private val _clipState = MutableStateFlow<VoiceCloneClipState>(VoiceCloneClipState.Idle)
    val clipState: StateFlow<VoiceCloneClipState> = _clipState.asStateFlow()

    private val _voiceMessageState = MutableStateFlow<VoiceMessageDraftState>(VoiceMessageDraftState.Idle)
    val voiceMessageState: StateFlow<VoiceMessageDraftState> = _voiceMessageState.asStateFlow()

    // --- Voice Clone Recorder state ---
    private var recordJob: Job? = null
    private var timerJob: Job? = null
    @Volatile
    private var isRecordingActive = false
    private var audioRecord: AudioRecord? = null
    private var mediaPlayer: MediaPlayer? = null
    private var currentClipFile: File? = null

    // --- Chat Voice Message Recorder state (WhatsApp-style pause/resume/preview) ---
    private var vmRecordJob: Job? = null
    private var vmPreviewProgressJob: Job? = null
    @Volatile
    private var vmRecordingActive = false
    private var vmAudioRecord: AudioRecord? = null
    private var vmMediaPlayer: MediaPlayer? = null
    private var vmFile: File? = null
    private var vmAccumulatedBytes: Long = 0L
    private var vmAccumulatedElapsedMs: Long = 0L
    private val vmAmplitudeHistory = mutableListOf<Float>()

    init {
        SharedMicSessionController.registerReleaseHook(MicOwner.VOICE_CLONE_RECORDER) {
            if (isRecordingActive) {
                isRecordingActive = false
                timerJob?.cancel()
                recordJob?.cancelAndJoin()
            }
        }
        SharedMicSessionController.registerReleaseHook(MicOwner.VOICE_MESSAGE_RECORDER) {
            if (vmRecordingActive) {
                pauseVoiceMessageRecordingInternal()
            }
        }
    }

    // =========================================================================
    // 1. Voice Clone Clip Recording (Preserved & SharedMic-guarded)
    // =========================================================================

    @SuppressLint("MissingPermission")
    fun startRecording() {
        stopPreview()
        if (isRecordingActive) return

        val minBuf = AudioRecord.getMinBufferSize(
            SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        )
        if (minBuf <= 0) {
            _clipState.value = VoiceCloneClipState.Error("এই ডিভাইসে অডিও রেকর্ডার চালু করা যায়নি।")
            return
        }

        val outFile = File(context.cacheDir, "ayra_voice_clone_rec.wav")
        runCatching { if (outFile.exists()) outFile.delete() }
        currentClipFile = outFile
        isRecordingActive = true

        _clipState.value = VoiceCloneClipState.Recording(elapsedSeconds = 0, level = 0.1f)

        val startTimeMs = System.currentTimeMillis()
        recordJob = scope.launch(Dispatchers.IO) {
            val acquired = SharedMicSessionController.acquire(MicOwner.VOICE_CLONE_RECORDER)
            if (!acquired) {
                isRecordingActive = false
                _clipState.value = VoiceCloneClipState.Error("মাইক্রোফোন এখন খালি নয়।")
                return@launch
            }
            val recorder = try {
                AudioRecord(
                    MediaRecorder.AudioSource.MIC,
                    SAMPLE_RATE,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                    minBuf * 2
                )
            } catch (se: SecurityException) {
                isRecordingActive = false
                SharedMicSessionController.releaseImmediateIfOwner(MicOwner.VOICE_CLONE_RECORDER)
                _clipState.value = VoiceCloneClipState.Error("ভয়েস রেকর্ড করতে মাইক্রোফোন অনুমতি দিন।")
                return@launch
            } catch (e: Exception) {
                isRecordingActive = false
                SharedMicSessionController.releaseImmediateIfOwner(MicOwner.VOICE_CLONE_RECORDER)
                _clipState.value = VoiceCloneClipState.Error("মাইক্রোফোন প্রস্তুত নয়: ${e.localizedMessage ?: "ত্রুটি"}")
                return@launch
            }

            if (recorder.state != AudioRecord.STATE_INITIALIZED) {
                runCatching { recorder.release() }
                isRecordingActive = false
                SharedMicSessionController.releaseImmediateIfOwner(MicOwner.VOICE_CLONE_RECORDER)
                _clipState.value = VoiceCloneClipState.Error("মাইক্রোফোন ইনিশিয়ালাইজ হয়নি।")
                return@launch
            }
            audioRecord = recorder
            val effects = attachHardwareAudioEffects(recorder.audioSessionId)

            val buffer = ByteArray(minBuf)
            var totalAudioBytes = 0L
            try {
                recorder.startRecording()
                FileOutputStream(outFile).use { fos ->
                    fos.write(ByteArray(44))
                    while (isRecordingActive && isActive) {
                        val read = recorder.read(buffer, 0, buffer.size)
                        if (read > 0) {
                            fos.write(buffer, 0, read)
                            totalAudioBytes += read
                            val level = computeMicLevel(buffer, read)
                            val elapsed = ((System.currentTimeMillis() - startTimeMs) / 1000L).toInt()
                            if (isRecordingActive) {
                                _clipState.value = VoiceCloneClipState.Recording(elapsed, level)
                            }
                        }
                    }
                }
                if (totalAudioBytes > 0L) {
                    writeWavHeader(outFile, totalAudioBytes, SAMPLE_RATE, 1, 16)
                }
            } catch (e: Exception) {
                Log.w(TAG, "Recording failed", e)
                _clipState.value = VoiceCloneClipState.Error("অডিও রেকর্ডিং ব্যর্থ হয়েছে।")
            } finally {
                effects.forEach { runCatching { it.release() } }
                runCatching {
                    if (recorder.recordingState == AudioRecord.RECORDSTATE_RECORDING) {
                        recorder.stop()
                    }
                    recorder.release()
                }
                if (audioRecord === recorder) audioRecord = null
                SharedMicSessionController.releaseImmediateIfOwner(MicOwner.VOICE_CLONE_RECORDER)
            }
        }

        timerJob = scope.launch {
            for (sec in 1..MAX_RECORD_SECONDS) {
                delay(1000L)
                if (!isRecordingActive) break
                val currentLevel = (_clipState.value as? VoiceCloneClipState.Recording)?.level ?: 0.15f
                _clipState.value = VoiceCloneClipState.Recording(sec, currentLevel)
                if (sec >= MAX_RECORD_SECONDS) {
                    stopRecording()
                }
            }
        }
    }

    fun stopRecording() {
        if (!isRecordingActive) return
        isRecordingActive = false
        timerJob?.cancel()
        timerJob = null

        scope.launch {
            recordJob?.join()
            recordJob = null
            SharedMicSessionController.release(MicOwner.VOICE_CLONE_RECORDER)
            val file = currentClipFile
            if (file == null || !file.exists() || file.length() <= 44L) {
                _clipState.value = VoiceCloneClipState.Error("কোনো অডিও রেকর্ড হয়নি।")
                return@launch
            }
            val durationSec = (CartesiaTtsClient.readWavDurationSeconds(file) ?: 0f).toInt().coerceAtLeast(1)
            val label = if (durationSec < MIN_CLONE_SECONDS) {
                "রেকর্ড করা অডিও ($durationSec সে.)"
            } else {
                "রেকর্ড করা ভয়েস ক্লিপ ($durationSec সে.)"
            }
            _clipState.value = VoiceCloneClipState.Ready(
                file = file,
                durationSeconds = durationSec,
                displayName = label,
                isRecorded = true
            )
        }
    }

    suspend fun importAudioFromUri(uri: Uri): Result<VoiceCloneClipState.Ready> = withContext(Dispatchers.IO) {
        stopPreview()
        cancelRecordingOnly()
        try {
            val resolver = context.contentResolver
            var displayName = "আপলোড করা অডিও"
            var fileSize = -1L
            resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)
                ?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                        if (nameIdx >= 0) {
                            displayName = cursor.getString(nameIdx).orEmpty().ifBlank { displayName }
                        }
                        val sizeIdx = cursor.getColumnIndex(OpenableColumns.SIZE)
                        if (sizeIdx >= 0 && !cursor.isNull(sizeIdx)) {
                            fileSize = cursor.getLong(sizeIdx)
                        }
                    }
                }

            if (fileSize > MAX_UPLOAD_BYTES) {
                val msg = "অডিও ফাইলটি ১৬ মেগাবাইটের বেশি। ছোট অডিও দিন।"
                _clipState.value = VoiceCloneClipState.Error(msg)
                return@withContext Result.failure(IllegalArgumentException(msg))
            }

            val ext = displayName.substringAfterLast('.', "wav").lowercase().take(5)
            val destFile = File(context.cacheDir, "ayra_voice_clone_upload.$ext")
            resolver.openInputStream(uri)?.use { input ->
                FileOutputStream(destFile).use { output ->
                    val copied = input.copyTo(output)
                    if (copied > MAX_UPLOAD_BYTES) {
                        destFile.delete()
                        val msg = "অডিও ফাইল ১৬ মেগাবাইটের বেশি।"
                        _clipState.value = VoiceCloneClipState.Error(msg)
                        return@withContext Result.failure(IllegalArgumentException(msg))
                    }
                }
            } ?: return@withContext Result.failure(IllegalStateException("অডিও ফাইল খোলা যায়নি।"))

            val durationSec = extractAudioDurationSeconds(destFile)
            currentClipFile = destFile
            val ready = VoiceCloneClipState.Ready(
                file = destFile,
                durationSeconds = durationSec,
                displayName = displayName,
                isRecorded = false
            )
            _clipState.value = ready
            Result.success(ready)
        } catch (e: Exception) {
            val msg = "অডিও ফাইল লোড করা যায়নি: ${e.localizedMessage ?: "ত্রুটি"}"
            _clipState.value = VoiceCloneClipState.Error(msg)
            Result.failure(e)
        }
    }

    fun togglePreviewPlayback() {
        val current = _clipState.value as? VoiceCloneClipState.Ready ?: return
        if (current.isPreviewPlaying) {
            stopPreview()
            return
        }
        stopPreview()
        try {
            val mp = MediaPlayer().apply {
                setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build()
                )
                setDataSource(current.file.absolutePath)
                setOnPreparedListener {
                    it.start()
                    _clipState.value = current.copy(isPreviewPlaying = true)
                }
                setOnCompletionListener { stopPreview() }
                setOnErrorListener { _, _, _ ->
                    stopPreview()
                    true
                }
                prepareAsync()
            }
            mediaPlayer = mp
        } catch (e: Exception) {
            Log.w(TAG, "Preview failed", e)
            _clipState.value = current.copy(isPreviewPlaying = false)
        }
    }

    fun stopPreview() {
        val mp = mediaPlayer
        mediaPlayer = null
        if (mp != null) {
            runCatching {
                if (mp.isPlaying) mp.stop()
                mp.reset()
                mp.release()
            }
        }
        val current = _clipState.value
        if (current is VoiceCloneClipState.Ready && current.isPreviewPlaying) {
            _clipState.value = current.copy(isPreviewPlaying = false)
        }
    }

    fun clearClip() {
        cancelRecordingOnly()
        stopPreview()
        runCatching { currentClipFile?.delete() }
        currentClipFile = null
        _clipState.value = VoiceCloneClipState.Idle
    }

    private fun cancelRecordingOnly() {
        isRecordingActive = false
        timerJob?.cancel()
        timerJob = null
        recordJob?.cancel()
        recordJob = null
        runCatching {
            audioRecord?.stop()
            audioRecord?.release()
        }
        audioRecord = null
        SharedMicSessionController.releaseImmediateIfOwner(MicOwner.VOICE_CLONE_RECORDER)
    }

    // =========================================================================
    // 2. WhatsApp-Style Chat Voice Message Recording / Pause / Resume / Preview
    // =========================================================================

    fun startVoiceMessageRecording() {
        stopVoiceMessagePreview()
        if (vmRecordingActive) return

        val outFile = File(context.cacheDir, "ayra_voice_msg_${System.currentTimeMillis()}.wav")
        runCatching { if (outFile.exists()) outFile.delete() }
        vmFile = outFile
        vmAccumulatedBytes = 0L
        vmAccumulatedElapsedMs = 0L
        synchronized(vmAmplitudeHistory) {
            vmAmplitudeHistory.clear()
        }
        launchVoiceMessageCapture(appendMode = false, targetFile = outFile)
    }

    fun resumeVoiceMessageRecording() {
        val paused = _voiceMessageState.value as? VoiceMessageDraftState.Paused ?: return
        stopVoiceMessagePreview()
        if (vmRecordingActive) return
        vmFile = paused.wavFile
        vmAccumulatedElapsedMs = paused.elapsedMs
        launchVoiceMessageCapture(appendMode = true, targetFile = paused.wavFile)
    }

    @SuppressLint("MissingPermission")
    private fun launchVoiceMessageCapture(appendMode: Boolean, targetFile: File) {
        val minBuf = AudioRecord.getMinBufferSize(
            VOICE_MSG_SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        ).coerceAtLeast(3200)

        vmRecordingActive = true
        val initialBars = synchronized(vmAmplitudeHistory) {
            downsampleAmplitudeBars(vmAmplitudeHistory, 24)
        }
        _voiceMessageState.value = VoiceMessageDraftState.Recording(
            elapsedMs = vmAccumulatedElapsedMs,
            amplitudeBars = initialBars
        )

        val segmentStartMs = System.currentTimeMillis()
        vmRecordJob = scope.launch(Dispatchers.IO) {
            val acquired = SharedMicSessionController.acquire(MicOwner.VOICE_MESSAGE_RECORDER)
            if (!acquired) {
                vmRecordingActive = false
                _voiceMessageState.value = VoiceMessageDraftState.Error("মাইক্রোফোন এখন খালি নয়।")
                return@launch
            }
            val recorder = try {
                AudioRecord(
                    MediaRecorder.AudioSource.MIC,
                    VOICE_MSG_SAMPLE_RATE,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                    minBuf * 2
                )
            } catch (se: SecurityException) {
                vmRecordingActive = false
                SharedMicSessionController.releaseImmediateIfOwner(MicOwner.VOICE_MESSAGE_RECORDER)
                _voiceMessageState.value = VoiceMessageDraftState.Error("ভয়েস মেসেজ রেকর্ড করতে মাইক্রোফোন অনুমতি দিন।")
                return@launch
            } catch (e: Exception) {
                vmRecordingActive = false
                SharedMicSessionController.releaseImmediateIfOwner(MicOwner.VOICE_MESSAGE_RECORDER)
                _voiceMessageState.value = VoiceMessageDraftState.Error("মাইক্রোফোন চালু করা যায়নি: ${e.localizedMessage ?: "ত্রুটি"}")
                return@launch
            }

            if (recorder.state != AudioRecord.STATE_INITIALIZED) {
                runCatching { recorder.release() }
                vmRecordingActive = false
                SharedMicSessionController.releaseImmediateIfOwner(MicOwner.VOICE_MESSAGE_RECORDER)
                _voiceMessageState.value = VoiceMessageDraftState.Error("মাইক্রোফোন ইনিশিয়ালাইজ হয়নি।")
                return@launch
            }

            vmAudioRecord = recorder
            val vmEffects = attachHardwareAudioEffects(recorder.audioSessionId)
            val buffer = ByteArray(minBuf)
            var lastUiEmitMs = 0L
            try {
                recorder.startRecording()
                RandomAccessFile(targetFile, "rw").use { raf ->
                    if (!appendMode || targetFile.length() < 44L) {
                        raf.setLength(0L)
                        raf.write(ByteArray(44))
                        vmAccumulatedBytes = 0L
                    } else {
                        raf.seek(targetFile.length())
                    }
                    while (vmRecordingActive && isActive) {
                        val read = recorder.read(buffer, 0, buffer.size)
                        if (read > 0) {
                            raf.write(buffer, 0, read)
                            vmAccumulatedBytes += read
                            val level = computeMicLevel(buffer, read)
                            val now = System.currentTimeMillis()
                            val totalElapsed = vmAccumulatedElapsedMs + (now - segmentStartMs)
                            if (now - lastUiEmitMs >= 80L) {
                                lastUiEmitMs = now
                                val bars = synchronized(vmAmplitudeHistory) {
                                    vmAmplitudeHistory.add(level)
                                    if (vmAmplitudeHistory.size > 400) vmAmplitudeHistory.removeAt(0)
                                    downsampleAmplitudeBars(vmAmplitudeHistory, 24)
                                }
                                if (vmRecordingActive) {
                                    _voiceMessageState.value = VoiceMessageDraftState.Recording(
                                        elapsedMs = totalElapsed,
                                        amplitudeBars = bars
                                    )
                                }
                            }
                            if (totalElapsed >= MAX_VOICE_MSG_MS) {
                                vmRecordingActive = false
                                break
                            }
                        }
                    }
                }
                if (vmAccumulatedBytes > 0L) {
                    writeWavHeader(targetFile, vmAccumulatedBytes, VOICE_MSG_SAMPLE_RATE, 1, 16)
                }
                vmAccumulatedElapsedMs += (System.currentTimeMillis() - segmentStartMs)
            } catch (e: Exception) {
                Log.w(TAG, "Voice message recording failed", e)
                _voiceMessageState.value = VoiceMessageDraftState.Error("ভয়েস মেসেজ রেকর্ড ব্যর্থ হয়েছে।")
            } finally {
                vmEffects.forEach { runCatching { it.release() } }
                runCatching {
                    if (recorder.recordingState == AudioRecord.RECORDSTATE_RECORDING) {
                        recorder.stop()
                    }
                    recorder.release()
                }
                if (vmAudioRecord === recorder) vmAudioRecord = null
                SharedMicSessionController.releaseImmediateIfOwner(MicOwner.VOICE_MESSAGE_RECORDER)
            }
        }
    }

    fun pauseVoiceMessageRecording() {
        if (!vmRecordingActive) return
        scope.launch {
            pauseVoiceMessageRecordingInternal()
        }
    }

    private suspend fun pauseVoiceMessageRecordingInternal() {
        if (!vmRecordingActive) return
        vmRecordingActive = false
        vmRecordJob?.join()
        vmRecordJob = null
        SharedMicSessionController.release(MicOwner.VOICE_MESSAGE_RECORDER)
        val file = vmFile
        if (file == null || !file.exists() || vmAccumulatedBytes <= 0L) {
            _voiceMessageState.value = VoiceMessageDraftState.Error("কোনো ভয়েস রেকর্ড হয়নি।")
            return
        }
        val bars = synchronized(vmAmplitudeHistory) { downsampleAmplitudeBars(vmAmplitudeHistory, 28) }
        _voiceMessageState.value = VoiceMessageDraftState.Paused(
            elapsedMs = vmAccumulatedElapsedMs.coerceAtLeast(300L),
            amplitudeBars = bars,
            wavFile = file
        )
    }

    fun stopVoiceMessageRecording() {
        val current = _voiceMessageState.value
        if (current is VoiceMessageDraftState.Paused) {
            val durMs = computeWavDurationMs(current.wavFile) ?: current.elapsedMs
            val bars = synchronized(vmAmplitudeHistory) { downsampleAmplitudeBars(vmAmplitudeHistory, 28) }
            _voiceMessageState.value = VoiceMessageDraftState.Ready(
                wavFile = current.wavFile,
                durationMs = durMs.coerceAtLeast(500L),
                waveformBars = bars
            )
            return
        }
        if (!vmRecordingActive) return
        vmRecordingActive = false
        scope.launch {
            vmRecordJob?.join()
            vmRecordJob = null
            SharedMicSessionController.release(MicOwner.VOICE_MESSAGE_RECORDER)
            val file = vmFile
            if (file == null || !file.exists() || file.length() <= 44L) {
                _voiceMessageState.value = VoiceMessageDraftState.Error("কোনো অডিও রেকর্ড হয়নি।")
                return@launch
            }
            val durMs = (computeWavDurationMs(file) ?: vmAccumulatedElapsedMs).coerceAtLeast(500L)
            val bars = synchronized(vmAmplitudeHistory) { downsampleAmplitudeBars(vmAmplitudeHistory, 28) }
            _voiceMessageState.value = VoiceMessageDraftState.Ready(
                wavFile = file,
                durationMs = durMs,
                waveformBars = bars
            )
        }
    }

    fun toggleVoiceMessagePreview() {
        val current = _voiceMessageState.value as? VoiceMessageDraftState.Ready ?: return
        if (current.isPreviewPlaying) {
            stopVoiceMessagePreview()
            return
        }
        stopVoiceMessagePreview()
        try {
            val mp = MediaPlayer().apply {
                setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build()
                )
                setDataSource(current.wavFile.absolutePath)
                setOnPreparedListener { player ->
                    player.start()
                    _voiceMessageState.value = current.copy(isPreviewPlaying = true, previewProgress = 0f)
                    startVoiceMessagePreviewTicker(player)
                }
                setOnCompletionListener { stopVoiceMessagePreview() }
                setOnErrorListener { _, _, _ ->
                    stopVoiceMessagePreview()
                    true
                }
                prepareAsync()
            }
            vmMediaPlayer = mp
        } catch (e: Exception) {
            Log.w(TAG, "Voice message preview failed", e)
            _voiceMessageState.value = current.copy(isPreviewPlaying = false, previewProgress = 0f)
        }
    }

    private fun startVoiceMessagePreviewTicker(player: MediaPlayer) {
        vmPreviewProgressJob?.cancel()
        vmPreviewProgressJob = scope.launch {
            while (isActive) {
                delay(80L)
                val state = _voiceMessageState.value as? VoiceMessageDraftState.Ready ?: break
                if (!state.isPreviewPlaying) break
                val dur = runCatching { player.duration }.getOrDefault(0).coerceAtLeast(1)
                val pos = runCatching { player.currentPosition }.getOrDefault(0)
                val progress = (pos.toFloat() / dur.toFloat()).coerceIn(0f, 1f)
                _voiceMessageState.value = state.copy(previewProgress = progress)
            }
        }
    }

    fun stopVoiceMessagePreview() {
        vmPreviewProgressJob?.cancel()
        vmPreviewProgressJob = null
        val mp = vmMediaPlayer
        vmMediaPlayer = null
        if (mp != null) {
            runCatching {
                if (mp.isPlaying) mp.stop()
                mp.reset()
                mp.release()
            }
        }
        val current = _voiceMessageState.value
        if (current is VoiceMessageDraftState.Ready && current.isPreviewPlaying) {
            _voiceMessageState.value = current.copy(isPreviewPlaying = false, previewProgress = 0f)
        }
    }

    fun cancelVoiceMessageRecording(deleteFile: Boolean = true) {
        vmRecordingActive = false
        vmRecordJob?.cancel()
        vmRecordJob = null
        runCatching {
            vmAudioRecord?.stop()
            vmAudioRecord?.release()
        }
        vmAudioRecord = null
        SharedMicSessionController.releaseImmediateIfOwner(MicOwner.VOICE_MESSAGE_RECORDER)
        stopVoiceMessagePreview()
        if (deleteFile) {
            runCatching { vmFile?.delete() }
        }
        vmFile = null
        vmAccumulatedBytes = 0L
        vmAccumulatedElapsedMs = 0L
        synchronized(vmAmplitudeHistory) { vmAmplitudeHistory.clear() }
        _voiceMessageState.value = VoiceMessageDraftState.Idle
    }

    fun clearVoiceMessageDraft(deleteFile: Boolean = false) {
        cancelVoiceMessageRecording(deleteFile = deleteFile)
    }

    fun release() {
        clearClip()
        cancelVoiceMessageRecording(deleteFile = true)
        scope.cancel()
    }

    private fun extractAudioDurationSeconds(file: File): Int {
        CartesiaTtsClient.readWavDurationSeconds(file)?.let { return it.toInt().coerceAtLeast(1) }
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(file.absolutePath)
            val ms = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
            (ms / 1000L).toInt().coerceAtLeast(1)
        } catch (_: Exception) {
            5
        } finally {
            runCatching { retriever.release() }
        }
    }

    private fun computeWavDurationMs(file: File): Long? {
        val sec = CartesiaTtsClient.readWavDurationSeconds(file) ?: return null
        return (sec * 1000f).toLong().coerceAtLeast(0L)
    }

    private fun computeMicLevel(buffer: ByteArray, length: Int): Float {
        var sumSq = 0.0
        var count = 0
        var i = 0
        while (i + 1 < length) {
            val lo = buffer[i].toInt() and 0xFF
            val hi = buffer[i + 1].toInt()
            val sample = ((hi shl 8) or lo).toShort().toDouble() / 32768.0
            sumSq += sample * sample
            count++
            i += 4
        }
        if (count == 0) return 0.1f
        return (sqrt(sumSq / count).toFloat() * 3.5f).coerceIn(0.05f, 1.0f)
    }

    private fun writeWavHeader(
        file: File,
        totalAudioLen: Long,
        sampleRate: Int,
        channels: Int,
        bitsPerSample: Int
    ) {
        val header = buildWavHeaderBytes(totalAudioLen, sampleRate, channels, bitsPerSample)
        RandomAccessFile(file, "rw").use { raf ->
            raf.seek(0)
            raf.write(header)
        }
    }

    private fun attachHardwareAudioEffects(audioSessionId: Int): List<android.media.audiofx.AudioEffect> {
        val attached = mutableListOf<android.media.audiofx.AudioEffect>()
        runCatching {
            if (NoiseSuppressor.isAvailable()) {
                NoiseSuppressor.create(audioSessionId)?.apply {
                    enabled = true
                    attached += this
                }
            }
        }
        runCatching {
            if (AcousticEchoCanceler.isAvailable()) {
                AcousticEchoCanceler.create(audioSessionId)?.apply {
                    enabled = true
                    attached += this
                }
            }
        }
        return attached
    }

    companion object {
        fun buildWavHeaderBytes(
            totalAudioLen: Long,
            sampleRate: Int = VOICE_MSG_SAMPLE_RATE,
            channels: Int = 1,
            bitsPerSample: Int = 16
        ): ByteArray {
            val totalDataLen = totalAudioLen + 36L
            val byteRate = (sampleRate * channels * bitsPerSample / 8).toLong()
            val blockAlign = (channels * bitsPerSample / 8).toShort()
            val header = ByteArray(44)
            header[0] = 'R'.code.toByte(); header[1] = 'I'.code.toByte(); header[2] = 'F'.code.toByte(); header[3] = 'F'.code.toByte()
            header[4] = (totalDataLen and 0xff).toByte()
            header[5] = ((totalDataLen shr 8) and 0xff).toByte()
            header[6] = ((totalDataLen shr 16) and 0xff).toByte()
            header[7] = ((totalDataLen shr 24) and 0xff).toByte()
            header[8] = 'W'.code.toByte(); header[9] = 'A'.code.toByte(); header[10] = 'V'.code.toByte(); header[11] = 'E'.code.toByte()
            header[12] = 'f'.code.toByte(); header[13] = 'm'.code.toByte(); header[14] = 't'.code.toByte(); header[15] = ' '.code.toByte()
            header[16] = 16; header[17] = 0; header[18] = 0; header[19] = 0
            header[20] = 1; header[21] = 0
            header[22] = channels.toByte(); header[23] = 0
            header[24] = (sampleRate and 0xff).toByte()
            header[25] = ((sampleRate shr 8) and 0xff).toByte()
            header[26] = ((sampleRate shr 16) and 0xff).toByte()
            header[27] = ((sampleRate shr 24) and 0xff).toByte()
            header[28] = (byteRate and 0xff).toByte()
            header[29] = ((byteRate shr 8) and 0xff).toByte()
            header[30] = ((byteRate shr 16) and 0xff).toByte()
            header[31] = ((byteRate shr 24) and 0xff).toByte()
            header[32] = (blockAlign.toInt() and 0xff).toByte()
            header[33] = 0
            header[34] = bitsPerSample.toByte(); header[35] = 0
            header[36] = 'd'.code.toByte(); header[37] = 'a'.code.toByte(); header[38] = 't'.code.toByte(); header[39] = 'a'.code.toByte()
            header[40] = (totalAudioLen and 0xff).toByte()
            header[41] = ((totalAudioLen shr 8) and 0xff).toByte()
            header[42] = ((totalAudioLen shr 16) and 0xff).toByte()
            header[43] = ((totalAudioLen shr 24) and 0xff).toByte()
            return header
        }

        fun downsampleAmplitudeBars(samples: List<Float>, targetCount: Int = 28): List<Float> {
            val safeCount = targetCount.coerceIn(4, 64)
            if (samples.isEmpty()) return List(safeCount) { 0.15f }
            if (samples.size <= safeCount) {
                val pad = List(safeCount - samples.size) { 0.15f }
                return (samples + pad).map { it.coerceIn(0.1f, 1.0f) }
            }
            val step = samples.size.toFloat() / safeCount.toFloat()
            return List(safeCount) { idx ->
                val start = (idx * step).toInt().coerceIn(0, samples.lastIndex)
                val end = (((idx + 1) * step).toInt()).coerceIn(start + 1, samples.size)
                var peak = 0f
                for (i in start until end) {
                    if (samples[i] > peak) peak = samples[i]
                }
                peak.coerceIn(0.12f, 1.0f)
            }
        }

        fun formatDurationMmSs(durationMs: Long): String {
            val totalSec = (durationMs.coerceAtLeast(0L) / 1000L)
            val min = totalSec / 60L
            val sec = totalSec % 60L
            return String.format(java.util.Locale.US, "%d:%02d", min, sec)
        }
    }
}
