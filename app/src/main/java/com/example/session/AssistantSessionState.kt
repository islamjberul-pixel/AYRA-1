package com.example.session

import com.example.ai.RespondingAiRole
import com.example.voice.AudioSessionDiagnostics
import com.example.voice.LipSyncFrame
import com.example.voice.LiveTranscriptProcessor
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class AssistantPhase {
    IDLE,
    STARTING,
    LISTENING,
    TRANSCRIBING,
    THINKING,
    SPEAKING,
    EXECUTING,
    WAITING,
    PAUSED,
    INTERRUPTED,
    USER_INTERRUPTING,
    RECOVERING,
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
    val isUserMicActive: Boolean = false,
    val isAiSpeakerActive: Boolean = false,
    val isBargeInMonitoring: Boolean = false,
    val userMicStatusText: String = "বন্ধ",
    val aiSpeakerStatusText: String = "নীরব",
    val statusText: String = "",
    val liveCaptionText: String = "",
    val livePartialTranscript: String = "",
    val liveFinalTranscript: String = "",
    val livePrimaryUserTranscript: String = "",
    val liveBackupUserTranscript: String = "",
    val aiResponseText: String = "",
    val respondingAiRole: RespondingAiRole = RespondingAiRole.PRIMARY,
    val primaryAiEnabled: Boolean = true,
    val backupAiEnabled: Boolean = false,
    val activeBackupMicSelected: Boolean = false,
    val isTranscriptFinal: Boolean = false,
    val transcriptHeader: String = "",
    val activeTaskSectionText: String = "",
    val isWaitingForUser: Boolean = false,
    val isPaused: Boolean = false,
    val lipSyncFrame: LipSyncFrame = LipSyncFrame(),
    val errorText: String? = null,
    val hasGreetedInSession: Boolean = false,
    val isSilentMode: Boolean = false,
    val isAmbientListening: Boolean = false,
    val isWakeWordActive: Boolean = false,
    val isProactiveWatching: Boolean = false,
    val isTaskRunning: Boolean = false,
    val isVoiceConversationActive: Boolean = false,
    val activeProviderLabel: String = "OpenRouter AI",
    val activeApiGroupId: Int = 1,
    val activeDepartmentLabel: String = "Main Brain AI",
    val latestSystemHealthSummary: String = "",
    val floatingOrbAutoActivatedReason: String? = null,
    val queuedCommandsCount: Int = 0,
    val queuedCommandPreview: String = "",
    val shutdownComplete: Boolean = false
)

class AssistantSessionStateHolder {

    private val _snapshot = MutableStateFlow(AssistantSessionSnapshot())
    val snapshot: StateFlow<AssistantSessionSnapshot> = _snapshot.asStateFlow()

    private val transcriptClearScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var finalTranscriptHoldJob: Job? = null

    private inline fun updateSnapshot(crossinline transform: (AssistantSessionSnapshot) -> AssistantSessionSnapshot) {
        _snapshot.update { current ->
            transform(current)
        }
        AudioSessionDiagnostics.recordSessionPhase(_snapshot.value.phase.name)
    }

    fun startSession(): Boolean {
        var wasAlreadyActive = false
        updateSnapshot { current ->
            wasAlreadyActive = current.isSessionActive
            current.copy(
                isSessionActive = true,
                errorText = null,
                shutdownComplete = false,
                isPaused = false,
                phase = if (current.phase == AssistantPhase.SHUTDOWN || current.phase == AssistantPhase.SLEEPING) {
                    AssistantPhase.IDLE
                } else {
                    current.phase
                }
            )
        }
        return !wasAlreadyActive
    }

    fun setStarting(status: String = "ভয়েস সেশন শুরু হচ্ছে...") {
        finalTranscriptHoldJob?.cancel()
        updateSnapshot { current ->
            current.copy(
                isSessionActive = true,
                phase = AssistantPhase.STARTING,
                micRmsNormalized = 0f,
                speakingEnergy = 0f,
                isMicrophoneLive = false,
                isUserMicActive = true,
                isAiSpeakerActive = false,
                userMicStatusText = "শুরু হচ্ছে...",
                aiSpeakerStatusText = "নীরব",
                isPaused = false,
                statusText = status,
                liveCaptionText = "",
                livePartialTranscript = "",
                liveFinalTranscript = "",
                isTranscriptFinal = false,
                transcriptHeader = "",
                errorText = null,
                shutdownComplete = false
            )
        }
    }

    fun endSession() {
        finalTranscriptHoldJob?.cancel()
        updateSnapshot { current ->
            AssistantSessionSnapshot(
                isSessionActive = false,
                phase = if (current.isSilentMode) AssistantPhase.SILENT else AssistantPhase.IDLE,
                micRmsNormalized = 0f,
                speakingEnergy = 0f,
                isMicrophoneLive = false,
                statusText = if (current.isSilentMode) "নীরব মোড চালু" else "",
                liveCaptionText = "",
                livePartialTranscript = "",
                liveFinalTranscript = "",
                livePrimaryUserTranscript = "",
                liveBackupUserTranscript = "",
                aiResponseText = "",
                respondingAiRole = current.respondingAiRole,
                primaryAiEnabled = current.primaryAiEnabled,
                backupAiEnabled = current.backupAiEnabled,
                activeBackupMicSelected = false,
                isTranscriptFinal = false,
                transcriptHeader = "",
                activeTaskSectionText = "",
                isWaitingForUser = false,
                isPaused = false,
                lipSyncFrame = LipSyncFrame(),
                errorText = null,
                hasGreetedInSession = false,
                isSilentMode = current.isSilentMode,
                isAmbientListening = current.isAmbientListening,
                isWakeWordActive = current.isWakeWordActive,
                isProactiveWatching = current.isProactiveWatching,
                isTaskRunning = false,
                isVoiceConversationActive = false,
                activeProviderLabel = current.activeProviderLabel,
                latestSystemHealthSummary = current.latestSystemHealthSummary,
                floatingOrbAutoActivatedReason = null,
                queuedCommandsCount = 0,
                queuedCommandPreview = "",
                shutdownComplete = false
            )
        }
    }

    fun markGreeted() {
        _snapshot.update { it.copy(hasGreetedInSession = true) }
    }

    fun setVoiceConversationActive(active: Boolean) {
        _snapshot.update { it.copy(isVoiceConversationActive = active) }
    }

    fun setActiveAiMicPreference(preferBackup: Boolean) {
        _snapshot.update {
            it.copy(
                activeBackupMicSelected = preferBackup,
                respondingAiRole = if (preferBackup) RespondingAiRole.BACKUP else RespondingAiRole.PRIMARY
            )
        }
    }

    fun setAiResponse(replyText: String, role: RespondingAiRole) {
        val clean = replyText.trim()
        _snapshot.update {
            it.copy(
                aiResponseText = clean,
                respondingAiRole = role
            )
        }
    }

    fun clearTranscript() {
        finalTranscriptHoldJob?.cancel()
        _snapshot.update {
            it.copy(
                livePartialTranscript = "",
                liveFinalTranscript = "",
                livePrimaryUserTranscript = "",
                liveBackupUserTranscript = "",
                isTranscriptFinal = false,
                transcriptHeader = ""
            )
        }
    }

    fun updatePartialTranscript(text: String, rmsDb: Float = 0f) {
        finalTranscriptHoldJob?.cancel()
        val cleaned = normalizePartialTranscript(text)
        val normalizedRms = ((rmsDb + 2f) / 12f).coerceIn(0f, 1f)
        updateSnapshot { current ->
            val syncedText = if (cleaned.isNotBlank()) cleaned else current.livePrimaryUserTranscript
            current.copy(
                isSessionActive = true,
                phase = AssistantPhase.LISTENING,
                micRmsNormalized = if (rmsDb != 0f) normalizedRms else current.micRmsNormalized,
                speakingEnergy = 0f,
                isMicrophoneLive = true,
                isUserMicActive = true,
                isAiSpeakerActive = false,
                userMicStatusText = "শুনছে",
                aiSpeakerStatusText = "নীরব",
                isPaused = false,
                statusText = cleaned,
                liveCaptionText = "",
                livePartialTranscript = cleaned,
                liveFinalTranscript = if (cleaned.isNotBlank()) "" else current.liveFinalTranscript,
                livePrimaryUserTranscript = syncedText,
                liveBackupUserTranscript = syncedText,
                isTranscriptFinal = false,
                transcriptHeader = if (cleaned.isNotBlank()) HEADER_LISTENING_PARTIAL else "",
                errorText = null,
                shutdownComplete = false
            )
        }
    }

    fun finalizeTranscript(text: String, scheduleHoldClear: Boolean = false) {
        finalTranscriptHoldJob?.cancel()
        val cleaned = LiveTranscriptProcessor.processFinal(text)
        _snapshot.update { current ->
            val syncedText = if (cleaned.isNotBlank()) cleaned else current.livePrimaryUserTranscript
            current.copy(
                livePartialTranscript = "",
                liveFinalTranscript = cleaned,
                livePrimaryUserTranscript = syncedText,
                liveBackupUserTranscript = syncedText,
                isTranscriptFinal = cleaned.isNotBlank(),
                transcriptHeader = if (cleaned.isNotBlank()) HEADER_FINAL_COMMAND else "",
                statusText = if (cleaned.isNotBlank()) cleaned else current.statusText
            )
        }
        if (scheduleHoldClear && cleaned.isNotBlank()) {
            finalTranscriptHoldJob = transcriptClearScope.launch {
                delay(TRANSCRIPT_HOLD_DURATION_MS)
                _snapshot.update { current ->
                    if (current.isTranscriptFinal && current.liveFinalTranscript == cleaned) {
                        current.copy(
                            liveFinalTranscript = "",
                            isTranscriptFinal = false,
                            transcriptHeader = ""
                        )
                    } else {
                        current
                    }
                }
            }
        }
    }

    fun setListening(partialText: String = "", rmsDb: Float = 0f) {
        val normalized = ((rmsDb + 2f) / 12f).coerceIn(0f, 1f)
        val cleanedPartial = normalizePartialTranscript(partialText)
        updateSnapshot { current ->
            val enteringListening = current.phase != AssistantPhase.LISTENING
            val nextPartial = when {
                cleanedPartial.isNotBlank() -> cleanedPartial
                enteringListening -> ""
                else -> current.livePartialTranscript
            }
            val nextHeader = when {
                nextPartial.isNotBlank() -> HEADER_LISTENING_PARTIAL
                enteringListening -> ""
                else -> current.transcriptHeader
            }
            current.copy(
                isSessionActive = true,
                phase = AssistantPhase.LISTENING,
                micRmsNormalized = normalized,
                speakingEnergy = 0f,
                isMicrophoneLive = true,
                isUserMicActive = true,
                isAiSpeakerActive = false,
                userMicStatusText = "শুনছে",
                aiSpeakerStatusText = "নীরব",
                isPaused = false,
                statusText = nextPartial,
                liveCaptionText = "",
                livePartialTranscript = nextPartial,
                liveFinalTranscript = if (enteringListening || nextPartial.isNotBlank()) "" else current.liveFinalTranscript,
                livePrimaryUserTranscript = nextPartial.ifBlank { current.livePrimaryUserTranscript },
                liveBackupUserTranscript = nextPartial.ifBlank { current.liveBackupUserTranscript },
                isTranscriptFinal = if (enteringListening || nextPartial.isNotBlank()) false else current.isTranscriptFinal,
                transcriptHeader = nextHeader,
                lipSyncFrame = LipSyncFrame(),
                errorText = null,
                shutdownComplete = false
            )
        }
    }

    fun setTranscribing(status: String = "ভয়েস ট্রান্সক্রাইব হচ্ছে...") {
        updateSnapshot {
            it.copy(
                isSessionActive = true,
                phase = AssistantPhase.TRANSCRIBING,
                micRmsNormalized = 0f,
                speakingEnergy = 0f,
                isMicrophoneLive = false,
                isPaused = false,
                statusText = status,
                lipSyncFrame = LipSyncFrame(),
                errorText = null,
                shutdownComplete = false
            )
        }
    }

    fun setThinking(status: String = "চিন্তা করছি...") {
        updateSnapshot {
            it.copy(
                isSessionActive = true,
                phase = AssistantPhase.THINKING,
                micRmsNormalized = if (it.isBargeInMonitoring) it.micRmsNormalized else 0f,
                speakingEnergy = 0f,
                isMicrophoneLive = false,
                isUserMicActive = it.isBargeInMonitoring,
                isAiSpeakerActive = false,
                userMicStatusText = if (it.isBargeInMonitoring) "প্রস্তুত" else "অপেক্ষা করছে",
                aiSpeakerStatusText = "নীরব",
                isPaused = false,
                statusText = status,
                liveCaptionText = "",
                lipSyncFrame = LipSyncFrame(),
                errorText = null,
                shutdownComplete = false
            )
        }
    }

    fun setExecuting(status: String = "কাজ চলছে...") {
        updateSnapshot {
            it.copy(
                isSessionActive = true,
                phase = AssistantPhase.EXECUTING,
                micRmsNormalized = if (it.isBargeInMonitoring) it.micRmsNormalized else 0f,
                speakingEnergy = 0f,
                isMicrophoneLive = false,
                isUserMicActive = it.isBargeInMonitoring,
                isAiSpeakerActive = false,
                userMicStatusText = if (it.isBargeInMonitoring) "প্রস্তুত" else "অপেক্ষা করছে",
                aiSpeakerStatusText = "নীরব",
                isPaused = false,
                isTaskRunning = true,
                activeTaskSectionText = status,
                statusText = status,
                lipSyncFrame = LipSyncFrame(),
                errorText = null,
                shutdownComplete = false
            )
        }
    }

    fun setWaiting(prompt: String) {
        updateSnapshot {
            it.copy(
                isSessionActive = true,
                phase = AssistantPhase.WAITING,
                micRmsNormalized = 0f,
                speakingEnergy = 0f,
                isMicrophoneLive = false,
                isUserMicActive = false,
                isAiSpeakerActive = false,
                userMicStatusText = "অপেক্ষা করছে",
                aiSpeakerStatusText = "নীরব",
                isWaitingForUser = true,
                activeTaskSectionText = prompt,
                statusText = prompt,
                lipSyncFrame = LipSyncFrame(),
                errorText = null,
                shutdownComplete = false
            )
        }
    }

    fun setPaused(reason: String = "বিরতিতে আছে") {
        updateSnapshot {
            it.copy(
                isSessionActive = true,
                phase = AssistantPhase.PAUSED,
                micRmsNormalized = 0f,
                speakingEnergy = 0f,
                isMicrophoneLive = false,
                isUserMicActive = false,
                isAiSpeakerActive = false,
                isBargeInMonitoring = false,
                userMicStatusText = "বিরতি",
                aiSpeakerStatusText = "নীরব",
                isPaused = true,
                activeTaskSectionText = reason,
                statusText = reason,
                lipSyncFrame = LipSyncFrame(),
                errorText = null,
                shutdownComplete = false
            )
        }
    }

    fun setInterrupted(reason: String = "কথা বলা থামানো হয়েছে") {
        updateSnapshot {
            it.copy(
                isSessionActive = true,
                phase = AssistantPhase.INTERRUPTED,
                micRmsNormalized = 0f,
                speakingEnergy = 0f,
                isMicrophoneLive = false,
                isAiSpeakerActive = false,
                aiSpeakerStatusText = "থামানো হয়েছে",
                isPaused = false,
                activeTaskSectionText = reason,
                statusText = reason,
                lipSyncFrame = LipSyncFrame(),
                errorText = null,
                shutdownComplete = false
            )
        }
    }

    fun setUserInterrupting(reason: String = "আপনার কথা শুনছি...") {
        updateSnapshot {
            it.copy(
                isSessionActive = true,
                phase = AssistantPhase.USER_INTERRUPTING,
                speakingEnergy = 0f,
                isAiSpeakerActive = false,
                isUserMicActive = true,
                isMicrophoneLive = true,
                userMicStatusText = "বাধা শনাক্ত — শুনছে",
                aiSpeakerStatusText = "থামানো হয়েছে",
                isPaused = false,
                activeTaskSectionText = reason,
                statusText = reason,
                lipSyncFrame = LipSyncFrame(),
                errorText = null,
                shutdownComplete = false
            )
        }
    }

    fun setRecovering(reason: String = "পুনরায় যুক্ত হচ্ছে...") {
        updateSnapshot {
            it.copy(
                isSessionActive = true,
                phase = AssistantPhase.RECOVERING,
                micRmsNormalized = 0f,
                speakingEnergy = 0f,
                isMicrophoneLive = false,
                isAiSpeakerActive = false,
                userMicStatusText = "রিকভার হচ্ছে...",
                aiSpeakerStatusText = "নীরব",
                isPaused = false,
                activeTaskSectionText = reason,
                statusText = reason,
                lipSyncFrame = LipSyncFrame(),
                errorText = null,
                shutdownComplete = false
            )
        }
    }

    fun setSuccess(status: String = "সম্পন্ন হয়েছে") {
        updateSnapshot {
            it.copy(
                isSessionActive = true,
                phase = AssistantPhase.SUCCESS,
                micRmsNormalized = 0f,
                speakingEnergy = 0f,
                isMicrophoneLive = false,
                isAiSpeakerActive = false,
                aiSpeakerStatusText = "নীরব",
                isWaitingForUser = false,
                isPaused = false,
                activeTaskSectionText = status,
                statusText = status,
                lipSyncFrame = LipSyncFrame(),
                errorText = null,
                shutdownComplete = false
            )
        }
    }

    fun setSpeaking(preview: String, energy: Float = 0.6f) {
        updateSnapshot {
            val keepUserMic = it.isBargeInMonitoring || it.isVoiceConversationActive
            it.copy(
                isSessionActive = true,
                phase = AssistantPhase.SPEAKING,
                micRmsNormalized = if (it.isBargeInMonitoring) it.micRmsNormalized else 0f,
                speakingEnergy = energy.coerceIn(0f, 1f),
                isMicrophoneLive = false,
                isUserMicActive = keepUserMic,
                isAiSpeakerActive = true,
                userMicStatusText = if (keepUserMic) "ব্রেক-ইন শুনছে" else "বন্ধ",
                aiSpeakerStatusText = "বলছে...",
                isPaused = false,
                statusText = preview.take(80),
                liveCaptionText = preview,
                errorText = null,
                shutdownComplete = false
            )
        }
    }

    fun pulseUserMicMonitoringRms(rmsNormalized: Float, active: Boolean) {
        val clamped = rmsNormalized.coerceIn(0f, 1f)
        _snapshot.update { current ->
            if (current.phase == AssistantPhase.LISTENING) {
                current
            } else {
                val micLabel = when {
                    !active -> "বন্ধ"
                    current.phase == AssistantPhase.SPEAKING -> "ব্রেক-ইন শুনছে"
                    else -> "প্রস্তুত"
                }
                current.copy(
                    micRmsNormalized = if (active) clamped else 0f,
                    isBargeInMonitoring = active,
                    isUserMicActive = active || current.phase == AssistantPhase.USER_INTERRUPTING,
                    userMicStatusText = micLabel
                )
            }
        }
    }

    fun pulseSpeakingEnergy(energy: Float) {
        _snapshot.update { current ->
            if (current.phase == AssistantPhase.SPEAKING) {
                current.copy(
                    speakingEnergy = energy.coerceIn(0f, 1f),
                    isAiSpeakerActive = true,
                    aiSpeakerStatusText = "বলছে..."
                )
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
                    isAiSpeakerActive = true,
                    aiSpeakerStatusText = "বলছে...",
                    lipSyncFrame = frame
                )
            } else if (current.lipSyncFrame.jawOpen > 0f || current.isAiSpeakerActive) {
                current.copy(
                    speakingEnergy = 0f,
                    isAiSpeakerActive = false,
                    aiSpeakerStatusText = "নীরব",
                    lipSyncFrame = LipSyncFrame()
                )
            } else {
                current
            }
        }
    }

    fun setError(message: String) {
        updateSnapshot {
            it.copy(
                isSessionActive = true,
                phase = AssistantPhase.ERROR,
                micRmsNormalized = 0f,
                speakingEnergy = 0f,
                isMicrophoneLive = false,
                isWaitingForUser = false,
                activeTaskSectionText = message,
                statusText = message,
                lipSyncFrame = LipSyncFrame(),
                errorText = message
            )
        }
    }

    fun setSilent(status: String = "নীরব মোড — সরাসরি ডেকো") {
        finalTranscriptHoldJob?.cancel()
        updateSnapshot {
            it.copy(
                phase = AssistantPhase.SILENT,
                micRmsNormalized = 0f,
                speakingEnergy = 0f,
                isMicrophoneLive = false,
                isSilentMode = true,
                isPaused = false,
                isWaitingForUser = false,
                isVoiceConversationActive = false,
                statusText = status,
                liveCaptionText = "",
                livePartialTranscript = "",
                liveFinalTranscript = "",
                isTranscriptFinal = false,
                transcriptHeader = "",
                lipSyncFrame = LipSyncFrame(),
                errorText = null,
                shutdownComplete = false
            )
        }
    }

    fun setSleeping(status: String = "স্লিপ মোড — Hey AYRA বললে সাড়া দেব") {
        finalTranscriptHoldJob?.cancel()
        updateSnapshot {
            it.copy(
                isSessionActive = false,
                phase = AssistantPhase.SLEEPING,
                micRmsNormalized = 0f,
                speakingEnergy = 0f,
                isMicrophoneLive = false,
                isAmbientListening = false,
                isTaskRunning = false,
                isPaused = false,
                isWaitingForUser = false,
                isVoiceConversationActive = false,
                statusText = status,
                liveCaptionText = "",
                livePartialTranscript = "",
                liveFinalTranscript = "",
                isTranscriptFinal = false,
                transcriptHeader = "",
                lipSyncFrame = LipSyncFrame(),
                errorText = null,
                shutdownComplete = false
            )
        }
    }

    fun setShutdownComplete(status: String = "AYRA AI সম্পূর্ণ বন্ধ হয়েছে") {
        finalTranscriptHoldJob?.cancel()
        updateSnapshot { current ->
            AssistantSessionSnapshot(
                isSessionActive = false,
                phase = AssistantPhase.SHUTDOWN,
                micRmsNormalized = 0f,
                speakingEnergy = 0f,
                isMicrophoneLive = false,
                statusText = status,
                liveCaptionText = "",
                livePartialTranscript = "",
                liveFinalTranscript = "",
                livePrimaryUserTranscript = "",
                liveBackupUserTranscript = "",
                aiResponseText = "",
                isTranscriptFinal = false,
                transcriptHeader = "",
                activeTaskSectionText = "",
                isWaitingForUser = false,
                isPaused = false,
                lipSyncFrame = LipSyncFrame(),
                errorText = null,
                hasGreetedInSession = false,
                isSilentMode = false,
                isAmbientListening = false,
                isWakeWordActive = false,
                isProactiveWatching = false,
                isTaskRunning = false,
                isVoiceConversationActive = false,
                activeProviderLabel = current.activeProviderLabel,
                latestSystemHealthSummary = current.latestSystemHealthSummary,
                floatingOrbAutoActivatedReason = null,
                queuedCommandsCount = 0,
                queuedCommandPreview = "",
                shutdownComplete = true
            )
        }
    }

    fun updateQueueStatus(count: Int, preview: String = "") {
        _snapshot.update {
            it.copy(
                queuedCommandsCount = count.coerceAtLeast(0),
                queuedCommandPreview = if (count > 0) preview.trim().take(80) else ""
            )
        }
    }

    fun updateActiveTaskSection(text: String, waitingForUser: Boolean = false) {
        _snapshot.update {
            it.copy(
                activeTaskSectionText = text.trim(),
                isWaitingForUser = waitingForUser
            )
        }
    }

    fun updateSystemHealthSummary(summary: String) {
        _snapshot.update { it.copy(latestSystemHealthSummary = summary.trim()) }
    }

    fun setFloatingOrbAutoActivatedReason(reason: String?) {
        _snapshot.update { it.copy(floatingOrbAutoActivatedReason = reason?.trim()?.takeIf { r -> r.isNotBlank() }) }
    }

    fun updateOperationalFlags(
        isSilentMode: Boolean? = null,
        isAmbientListening: Boolean? = null,
        isWakeWordActive: Boolean? = null,
        isProactiveWatching: Boolean? = null,
        isTaskRunning: Boolean? = null,
        activeProviderLabel: String? = null,
        activeApiGroupId: Int? = null,
        activeDepartmentLabel: String? = null,
        isVoiceConversationActive: Boolean? = null,
        primaryAiEnabled: Boolean? = null,
        backupAiEnabled: Boolean? = null
    ) {
        _snapshot.update { current ->
            current.copy(
                isSilentMode = isSilentMode ?: current.isSilentMode,
                isAmbientListening = isAmbientListening ?: current.isAmbientListening,
                isWakeWordActive = isWakeWordActive ?: current.isWakeWordActive,
                isProactiveWatching = isProactiveWatching ?: current.isProactiveWatching,
                isTaskRunning = isTaskRunning ?: current.isTaskRunning,
                isVoiceConversationActive = isVoiceConversationActive ?: current.isVoiceConversationActive,
                activeProviderLabel = activeProviderLabel ?: current.activeProviderLabel,
                activeApiGroupId = activeApiGroupId ?: current.activeApiGroupId,
                activeDepartmentLabel = activeDepartmentLabel ?: current.activeDepartmentLabel,
                primaryAiEnabled = primaryAiEnabled ?: current.primaryAiEnabled,
                backupAiEnabled = backupAiEnabled ?: current.backupAiEnabled
            )
        }
    }

    fun setIdle(keepSessionActive: Boolean = true) {
        updateSnapshot { current ->
            val nextPhase = when {
                current.shutdownComplete -> AssistantPhase.SHUTDOWN
                current.phase == AssistantPhase.SLEEPING -> AssistantPhase.SLEEPING
                current.isSilentMode -> AssistantPhase.SILENT
                else -> AssistantPhase.IDLE
            }
            current.copy(
                isSessionActive = keepSessionActive && current.isSessionActive,
                phase = nextPhase,
                micRmsNormalized = if (current.isBargeInMonitoring) current.micRmsNormalized else 0f,
                speakingEnergy = 0f,
                isMicrophoneLive = false,
                isUserMicActive = current.isBargeInMonitoring,
                isAiSpeakerActive = false,
                userMicStatusText = if (current.isBargeInMonitoring) "প্রস্তুত" else "নীরব",
                aiSpeakerStatusText = "নীরব",
                isPaused = false,
                isWaitingForUser = false,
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

    companion object {
        const val HEADER_LISTENING_PARTIAL = "তুমি বলছো:"
        const val HEADER_FINAL_COMMAND = "তোমার নির্দেশ:"
        const val TRANSCRIPT_HOLD_DURATION_MS = 1000L

        fun normalizePartialTranscript(raw: String): String {
            return LiveTranscriptProcessor.deduplicateWordsAndPhrases(raw)
        }

        fun buildTranscriptCardText(snapshot: AssistantSessionSnapshot): String {
            return when {
                snapshot.livePartialTranscript.isNotBlank() && !snapshot.isTranscriptFinal ->
                    "${HEADER_LISTENING_PARTIAL}\n\"${snapshot.livePartialTranscript}\""
                snapshot.liveFinalTranscript.isNotBlank() ->
                    "${HEADER_FINAL_COMMAND}\n\"${snapshot.liveFinalTranscript}\""
                else -> ""
            }
        }
    }
}
