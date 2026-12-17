package com.example.voice

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.hardware.SensorPrivacyManager
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.media.AudioRecordingConfiguration
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.core.content.ContextCompat
import com.example.security.SecretRedactor
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.util.concurrent.atomic.AtomicBoolean

enum class AudioInputState {
    IDLE,
    LISTENING,
    RECOVERING,
    BLOCKED_PERMISSION,
    BLOCKED_PRIVACY,
    ERROR
}

enum class AudioOutputState {
    IDLE,
    SPEAKING_CARTESIA,
    SPEAKING_ELEVENLABS,
    SPEAKING_SYSTEM,
    INTERRUPTED,
    ERROR
}

enum class AudioErrorCategory {
    NONE,
    PERMISSION_DENIED,
    OS_PRIVACY_BLOCKED,
    TRANSIENT_RECOVERABLE,
    AUDIO_HARDWARE,
    NETWORK_UNAVAILABLE,
    FATAL
}

data class AudioDiagnosticSnapshot(
    val inputState: AudioInputState = AudioInputState.IDLE,
    val outputState: AudioOutputState = AudioOutputState.IDLE,
    val recognitionState: String = "IDLE",
    val ttsState: String = "IDLE",
    val sessionPhaseName: String = "IDLE",
    val activeInputRoute: String = "Default Mic",
    val activeOutputRoute: String = "Speaker",
    val micPermissionGranted: Boolean = false,
    val osMicPrivacyBlocked: Boolean = false,
    val foregroundServiceActive: Boolean = false,
    val floatingOrbAttached: Boolean = false,
    val notificationVisible: Boolean = false,
    val totalErrorCount: Int = 0,
    val consecutiveFatalErrors: Int = 0,
    val recoveryAttempts: Int = 0,
    val recoverySuccesses: Int = 0,
    val lastRecoveryLatencyMs: Long = 0L,
    val minRecoveryLatencyMs: Long = 0L,
    val avgRecoveryLatencyMs: Long = 0L,
    val maxRecoveryLatencyMs: Long = 0L,
    val droppedTranscriptsCount: Int = 0,
    val duplicateSessionAttemptsPrevented: Int = 0,
    val lastErrorCategory: AudioErrorCategory = AudioErrorCategory.NONE,
    val lastErrorMessage: String = "",
    val lastUpdatedMs: Long = System.currentTimeMillis()
)

/**
 * Runtime diagnostics and telemetry for AYRA AI audio I/O, session transitions,
 * recovery latency, and device routing. Never records raw audio or secrets.
 */
object AudioSessionDiagnostics {

    private val lock = Any()
    private val _snapshot = MutableStateFlow(AudioDiagnosticSnapshot())
    val snapshot: StateFlow<AudioDiagnosticSnapshot> = _snapshot.asStateFlow()

    private val callbacksRegistered = AtomicBoolean(false)
    private var totalRecoveryLatencyMs: Long = 0L
    private var totalRecoveryCount: Long = 0L

    fun attachSystemAudioObservers(context: Context) {
        val appCtx = context.applicationContext
        refreshEnvironmentChecks(appCtx)
        if (!callbacksRegistered.compareAndSet(false, true)) return

        runCatching {
            val am = appCtx.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return
            val mainHandler = Handler(Looper.getMainLooper())
            am.registerAudioDeviceCallback(object : AudioDeviceCallback() {
                override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>?) {
                    refreshAudioRoutes(am)
                }

                override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>?) {
                    refreshAudioRoutes(am)
                }
            }, mainHandler)

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                am.registerAudioRecordingCallback(object : AudioManager.AudioRecordingCallback() {
                    override fun onRecordingConfigChanged(configs: MutableList<AudioRecordingConfiguration>?) {
                        val activeCount = configs?.size ?: 0
                        _snapshot.update {
                            it.copy(
                                recognitionState = if (activeCount > 0) "HARDWARE_ACTIVE($activeCount)" else it.recognitionState,
                                lastUpdatedMs = System.currentTimeMillis()
                            )
                        }
                    }
                }, mainHandler)
            }
            refreshAudioRoutes(am)
        }
    }

    fun refreshEnvironmentChecks(context: Context): AudioDiagnosticSnapshot {
        val permGranted = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
        val privacyBlocked = isOsMicPrivacyBlocked(context)
        val am = runCatching { context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager }.getOrNull()
        if (am != null) {
            refreshAudioRoutes(am)
        }
        _snapshot.update { cur ->
            val nextInput = when {
                !permGranted -> AudioInputState.BLOCKED_PERMISSION
                privacyBlocked -> AudioInputState.BLOCKED_PRIVACY
                cur.inputState == AudioInputState.BLOCKED_PERMISSION || cur.inputState == AudioInputState.BLOCKED_PRIVACY ->
                    AudioInputState.IDLE
                else -> cur.inputState
            }
            cur.copy(
                micPermissionGranted = permGranted,
                osMicPrivacyBlocked = privacyBlocked,
                inputState = nextInput,
                lastUpdatedMs = System.currentTimeMillis()
            )
        }
        return _snapshot.value
    }

    fun isOsSensorPrivacyToggleBlocked(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return false
        return runCatching {
            val spm = context.getSystemService(SensorPrivacyManager::class.java)
            if (spm != null && spm.supportsSensorToggle(SensorPrivacyManager.Sensors.MICROPHONE)) {
                val method = spm.javaClass.methods.firstOrNull {
                    it.name == "isSensorPrivacyEnabled" && it.parameterTypes.size == 2
                }
                if (method != null) {
                    method.invoke(spm, 1, SensorPrivacyManager.Sensors.MICROPHONE) as? Boolean ?: false
                } else {
                    false
                }
            } else {
                false
            }
        }.getOrDefault(false)
    }

    fun isOsMicPrivacyBlocked(context: Context): Boolean {
        if (isOsSensorPrivacyToggleBlocked(context)) return true
        // AudioManager.isMicrophoneMute is software mute; still surface for diagnostics,
        // while callers distinguish hardware SensorPrivacy toggle vs software mute recovery.
        return runCatching {
            val am = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
            am?.isMicrophoneMute == true
        }.getOrDefault(false)
    }

    private fun refreshAudioRoutes(am: AudioManager) {
        val inputs = runCatching { am.getDevices(AudioManager.GET_DEVICES_INPUTS).toList() }.getOrDefault(emptyList())
        val outputs = runCatching { am.getDevices(AudioManager.GET_DEVICES_OUTPUTS).toList() }.getOrDefault(emptyList())

        val inputLabel = when {
            inputs.any { it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO || it.type == AudioDeviceInfo.TYPE_BLE_HEADSET } -> "Bluetooth Mic"
            inputs.any { it.type == AudioDeviceInfo.TYPE_WIRED_HEADSET || it.type == AudioDeviceInfo.TYPE_USB_HEADSET } -> "Wired Headset Mic"
            inputs.any { it.type == AudioDeviceInfo.TYPE_BUILTIN_MIC } -> "Built-in Mic"
            else -> "Default Mic"
        }
        val outputLabel = when {
            outputs.any { it.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP || it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO } -> "Bluetooth Audio"
            outputs.any { it.type == AudioDeviceInfo.TYPE_WIRED_HEADSET || it.type == AudioDeviceInfo.TYPE_WIRED_HEADPHONES || it.type == AudioDeviceInfo.TYPE_USB_HEADSET } -> "Headphones"
            outputs.any { it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER } -> "Phone Speaker"
            else -> "Default Output"
        }
        _snapshot.update {
            it.copy(
                activeInputRoute = inputLabel,
                activeOutputRoute = outputLabel,
                lastUpdatedMs = System.currentTimeMillis()
            )
        }
    }

    fun recordInputState(inputState: AudioInputState, recognitionState: String) {
        _snapshot.update {
            it.copy(
                inputState = inputState,
                recognitionState = recognitionState,
                lastUpdatedMs = System.currentTimeMillis()
            )
        }
    }

    fun recordOutputState(outputState: AudioOutputState, ttsState: String) {
        _snapshot.update {
            it.copy(
                outputState = outputState,
                ttsState = ttsState,
                lastUpdatedMs = System.currentTimeMillis()
            )
        }
    }

    fun recordSessionPhase(phaseName: String) {
        _snapshot.update {
            it.copy(sessionPhaseName = phaseName, lastUpdatedMs = System.currentTimeMillis())
        }
    }

    fun recordServiceStatus(
        foregroundServiceActive: Boolean? = null,
        floatingOrbAttached: Boolean? = null,
        notificationVisible: Boolean? = null
    ) {
        _snapshot.update {
            it.copy(
                foregroundServiceActive = foregroundServiceActive ?: it.foregroundServiceActive,
                floatingOrbAttached = floatingOrbAttached ?: it.floatingOrbAttached,
                notificationVisible = notificationVisible ?: it.notificationVisible,
                lastUpdatedMs = System.currentTimeMillis()
            )
        }
    }

    fun recordError(category: AudioErrorCategory, message: String) {
        val safeMsg = SecretRedactor.sanitize(message)
        val isFatal = category == AudioErrorCategory.FATAL ||
            category == AudioErrorCategory.PERMISSION_DENIED ||
            category == AudioErrorCategory.OS_PRIVACY_BLOCKED ||
            category == AudioErrorCategory.AUDIO_HARDWARE
        _snapshot.update { cur ->
            cur.copy(
                totalErrorCount = cur.totalErrorCount + 1,
                consecutiveFatalErrors = if (isFatal) cur.consecutiveFatalErrors + 1 else 0,
                lastErrorCategory = category,
                lastErrorMessage = safeMsg,
                inputState = when (category) {
                    AudioErrorCategory.PERMISSION_DENIED -> AudioInputState.BLOCKED_PERMISSION
                    AudioErrorCategory.OS_PRIVACY_BLOCKED -> AudioInputState.BLOCKED_PRIVACY
                    AudioErrorCategory.TRANSIENT_RECOVERABLE -> AudioInputState.RECOVERING
                    else -> AudioInputState.ERROR
                },
                lastUpdatedMs = System.currentTimeMillis()
            )
        }
    }

    fun resetFatalStreak() {
        _snapshot.update { it.copy(consecutiveFatalErrors = 0, lastUpdatedMs = System.currentTimeMillis()) }
    }

    fun recordRecoveryAttempt() {
        _snapshot.update { cur ->
            cur.copy(
                recoveryAttempts = cur.recoveryAttempts + 1,
                inputState = AudioInputState.RECOVERING,
                lastUpdatedMs = System.currentTimeMillis()
            )
        }
    }

    fun recordRecoverySuccess(latencyMs: Long) {
        val safeLatency = latencyMs.coerceAtLeast(0L)
        synchronized(lock) {
            totalRecoveryLatencyMs += safeLatency
            totalRecoveryCount++
            val avg = if (totalRecoveryCount > 0) totalRecoveryLatencyMs / totalRecoveryCount else 0L
            _snapshot.update { cur ->
                val nextMin = if (cur.recoverySuccesses == 0) safeLatency else minOf(cur.minRecoveryLatencyMs, safeLatency)
                val nextMax = maxOf(cur.maxRecoveryLatencyMs, safeLatency)
                cur.copy(
                    recoverySuccesses = cur.recoverySuccesses + 1,
                    consecutiveFatalErrors = 0,
                    lastRecoveryLatencyMs = safeLatency,
                    minRecoveryLatencyMs = nextMin,
                    avgRecoveryLatencyMs = avg,
                    maxRecoveryLatencyMs = nextMax,
                    inputState = AudioInputState.LISTENING,
                    lastUpdatedMs = System.currentTimeMillis()
                )
            }
        }
    }

    fun recordDroppedTranscript() {
        _snapshot.update {
            it.copy(
                droppedTranscriptsCount = it.droppedTranscriptsCount + 1,
                lastUpdatedMs = System.currentTimeMillis()
            )
        }
    }

    fun recordDuplicateSessionPrevented() {
        _snapshot.update {
            it.copy(
                duplicateSessionAttemptsPrevented = it.duplicateSessionAttemptsPrevented + 1,
                lastUpdatedMs = System.currentTimeMillis()
            )
        }
    }

    fun resetForTest() {
        synchronized(lock) {
            totalRecoveryLatencyMs = 0L
            totalRecoveryCount = 0L
        }
        _snapshot.value = AudioDiagnosticSnapshot()
    }
}
