package com.example.session

import com.example.voice.LipSyncFrame
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

enum class AssistantPhase {
    IDLE,
    LISTENING,
    THINKING,
    SPEAKING,
    EXECUTING,
    SUCCESS,
    ERROR,
    SILENT,
    SLEEPING,
    SHUTDOWN
}

data class AssistantSessionSnapshot(
    val isSessionActive: Boolean = false,
    val phase: AssistantPhase = AssistantPhase.IDLE,
    val micRmsNormalized: Float = 0f,
    val speakingEnergy: Float = 0f,
    val isMicrophoneLive: Boolean = false,
    val statusText: String = "",
    val liveCaptionText: String = "",
    val lipSyncFrame: LipSyncFrame = LipSyncFrame(),
    val errorText: String? = null,
    val hasGreetedInSession: Boolean = false,
    val isSilentMode: Boolean = false,
    val isAmbientListening: Boolean = false,
    val isWakeWordActive: Boolean = false,
    val isProactiveWatching: Boolean = false,
    val isTaskRunning: Boolean = false,
    val activeProviderLabel: String = "Gemini",
    val shutdownComplete: Boolean = false
)

class AssistantSessionStateHolder {

    private val _snapshot = MutableStateFlow(AssistantSessionSnapshot())
    val snapshot: StateFlow<AssistantSessionSnapshot> = _snapshot.asStateFlow()

    fun startSession(): Boolean {
        var wasAlreadyActive = false
        _snapshot.update { current ->
            wasAlreadyActive = current.isSessionActive
            current.copy(
                isSessionActive = true,
                errorText = null,
                shutdownComplete = false,
                phase = if (current.phase == AssistantPhase.SHUTDOWN || current.phase == AssistantPhase.SLEEPING) {
                    AssistantPhase.IDLE
                } else {
                    current.phase
                }
            )
        }
        return !wasAlreadyActive
    }

    fun endSession() {
        _snapshot.update { current ->
            AssistantSessionSnapshot(
                isSessionActive = false,
                phase = if (current.isSilentMode) AssistantPhase.SILENT else AssistantPhase.IDLE,
                micRmsNormalized = 0f,
                speakingEnergy = 0f,
                isMicrophoneLive = false,
                statusText = if (current.isSilentMode) "নীরব মোড চালু" else "",
                liveCaptionText = "",
                lipSyncFrame = LipSyncFrame(),
                errorText = null,
                hasGreetedInSession = false,
                isSilentMode = current.isSilentMode,
                isAmbientListening = current.isAmbientListening,
                isWakeWordActive = current.isWakeWordActive,
                isProactiveWatching = current.isProactiveWatching,
                isTaskRunning = false,
                activeProviderLabel = current.activeProviderLabel,
                shutdownComplete = false
            )
        }
    }

    fun markGreeted() {
        _snapshot.update { it.copy(hasGreetedInSession = true) }
    }

    fun setListening(partialText: String = "", rmsDb: Float = 0f) {
        // Android SpeechRecognizer typically outputs -2 dB to +10 dB; normalize cleanly to [0f, 1f]
        val normalized = ((rmsDb + 2f) / 12f).coerceIn(0f, 1f)
        _snapshot.update {
            it.copy(
                isSessionActive = true,
                phase = AssistantPhase.LISTENING,
                micRmsNormalized = normalized,
                speakingEnergy = 0f,
                isMicrophoneLive = true,
                statusText = partialText,
                liveCaptionText = "",
                lipSyncFrame = LipSyncFrame(),
                errorText = null,
                shutdownComplete = false
            )
        }
    }

    fun setThinking(status: String = "চিন্তা করছি...") {
        _snapshot.update {
            it.copy(
                isSessionActive = true,
                phase = AssistantPhase.THINKING,
                micRmsNormalized = 0f,
                speakingEnergy = 0f,
                isMicrophoneLive = false,
                statusText = status,
                liveCaptionText = "",
                lipSyncFrame = LipSyncFrame(),
                errorText = null,
                shutdownComplete = false
            )
        }
    }

    fun setExecuting(status: String = "কাজ চলছে...") {
        _snapshot.update {
            it.copy(
                isSessionActive = true,
                phase = AssistantPhase.EXECUTING,
                micRmsNormalized = 0f,
                speakingEnergy = 0f,
                isMicrophoneLive = false,
                statusText = status,
                lipSyncFrame = LipSyncFrame(),
                errorText = null,
                shutdownComplete = false
            )
        }
    }

    fun setSuccess(status: String = "সম্পন্ন হয়েছে") {
        _snapshot.update {
            it.copy(
                isSessionActive = true,
                phase = AssistantPhase.SUCCESS,
                micRmsNormalized = 0f,
                speakingEnergy = 0f,
                isMicrophoneLive = false,
                statusText = status,
                lipSyncFrame = LipSyncFrame(),
                errorText = null,
                shutdownComplete = false
            )
        }
    }

    fun setSpeaking(preview: String, energy: Float = 0.6f) {
        _snapshot.update {
            it.copy(
                isSessionActive = true,
                phase = AssistantPhase.SPEAKING,
                micRmsNormalized = 0f,
                speakingEnergy = energy.coerceIn(0f, 1f),
                isMicrophoneLive = false,
                statusText = preview.take(80),
                liveCaptionText = preview,
                errorText = null,
                shutdownComplete = false
            )
        }
    }

    fun pulseSpeakingEnergy(energy: Float) {
        _snapshot.update { current ->
            if (current.phase == AssistantPhase.SPEAKING) {
                current.copy(speakingEnergy = energy.coerceIn(0f, 1f))
            } else {
                current
            }
        }
    }

    fun pulseLipSyncFrame(frame: LipSyncFrame) {
        _snapshot.update { current ->
            if (current.phase == AssistantPhase.SPEAKING) {
                current.copy(
                    speakingEnergy = frame.energy.coerceIn(0f, 1f),
                    lipSyncFrame = frame
                )
            } else if (current.lipSyncFrame.jawOpen > 0f) {
                current.copy(
                    speakingEnergy = 0f,
                    lipSyncFrame = LipSyncFrame()
                )
            } else {
                current
            }
        }
    }

    fun setError(message: String) {
        _snapshot.update {
            it.copy(
                isSessionActive = true,
                phase = AssistantPhase.ERROR,
                micRmsNormalized = 0f,
                speakingEnergy = 0f,
                isMicrophoneLive = false,
                statusText = message,
                lipSyncFrame = LipSyncFrame(),
                errorText = message
            )
        }
    }

    fun setSilent(status: String = "নীরব মোড — সরাসরি ডেকো") {
        _snapshot.update {
            it.copy(
                phase = AssistantPhase.SILENT,
                micRmsNormalized = 0f,
                speakingEnergy = 0f,
                isMicrophoneLive = false,
                isSilentMode = true,
                statusText = status,
                liveCaptionText = "",
                lipSyncFrame = LipSyncFrame(),
                errorText = null,
                shutdownComplete = false
            )
        }
    }

    fun setSleeping(status: String = "স্লিপ মোড — Hey AYRA বললে সাড়া দেব") {
        _snapshot.update {
            it.copy(
                isSessionActive = false,
                phase = AssistantPhase.SLEEPING,
                micRmsNormalized = 0f,
                speakingEnergy = 0f,
                isMicrophoneLive = false,
                isAmbientListening = false,
                isTaskRunning = false,
                statusText = status,
                liveCaptionText = "",
                lipSyncFrame = LipSyncFrame(),
                errorText = null,
                shutdownComplete = false
            )
        }
    }

    fun setShutdownComplete(status: String = "AYRA AI সম্পূর্ণ বন্ধ হয়েছে") {
        _snapshot.update { current ->
            AssistantSessionSnapshot(
                isSessionActive = false,
                phase = AssistantPhase.SHUTDOWN,
                micRmsNormalized = 0f,
                speakingEnergy = 0f,
                isMicrophoneLive = false,
                statusText = status,
                liveCaptionText = "",
                lipSyncFrame = LipSyncFrame(),
                errorText = null,
                hasGreetedInSession = false,
                isSilentMode = false,
                isAmbientListening = false,
                isWakeWordActive = false,
                isProactiveWatching = false,
                isTaskRunning = false,
                activeProviderLabel = current.activeProviderLabel,
                shutdownComplete = true
            )
        }
    }

    fun updateOperationalFlags(
        isSilentMode: Boolean? = null,
        isAmbientListening: Boolean? = null,
        isWakeWordActive: Boolean? = null,
        isProactiveWatching: Boolean? = null,
        isTaskRunning: Boolean? = null,
        activeProviderLabel: String? = null
    ) {
        _snapshot.update { current ->
            current.copy(
                isSilentMode = isSilentMode ?: current.isSilentMode,
                isAmbientListening = isAmbientListening ?: current.isAmbientListening,
                isWakeWordActive = isWakeWordActive ?: current.isWakeWordActive,
                isProactiveWatching = isProactiveWatching ?: current.isProactiveWatching,
                isTaskRunning = isTaskRunning ?: current.isTaskRunning,
                activeProviderLabel = activeProviderLabel ?: current.activeProviderLabel
            )
        }
    }

    fun setIdle(keepSessionActive: Boolean = true) {
        _snapshot.update { current ->
            val nextPhase = when {
                current.shutdownComplete -> AssistantPhase.SHUTDOWN
                current.phase == AssistantPhase.SLEEPING -> AssistantPhase.SLEEPING
                current.isSilentMode -> AssistantPhase.SILENT
                else -> AssistantPhase.IDLE
            }
            current.copy(
                isSessionActive = keepSessionActive && current.isSessionActive,
                phase = nextPhase,
                micRmsNormalized = 0f,
                speakingEnergy = 0f,
                isMicrophoneLive = false,
                lipSyncFrame = LipSyncFrame(),
                statusText = when (nextPhase) {
                    AssistantPhase.SILENT -> "নীরব মোড চালু"
                    AssistantPhase.SLEEPING -> "স্লিপ মোড"
                    AssistantPhase.SHUTDOWN -> "সম্পূর্ণ বন্ধ"
                    else -> ""
                },
                errorText = null
            )
        }
    }
}
