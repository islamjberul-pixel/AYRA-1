package com.example.session

import android.Manifest
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Log
import com.example.accessibility.ScreenActionResult
import com.example.accessibility.ScreenEngine
import com.example.accessibility.ScreenReadResult
import com.example.action.ActionEngine
import com.example.action.ActionExecutionRecord
import com.example.action.ActionOutcome
import com.example.action.CallControlCapabilities
import com.example.action.CallControlManager
import com.example.action.ContactMatch
import com.example.action.IncomingCallActionResult
import com.example.action.PendingSensitiveAction
import com.example.ai.AIEngine
import com.example.ai.AiProviderDiagnostics
import com.example.ai.AiTurnOutcome
import com.example.ai.AlreadyStreamedException
import com.example.ai.AyraIdentityHelper
import com.example.ai.AyraIntentType
import com.example.ai.AyraTurnPlan
import com.example.ai.IdentityResolution
import com.example.ai.LiveInfoService
import com.example.ai.LiveNewsResult
import com.example.ai.LiveWeatherResult
import com.example.ai.OpenAiCompatibleProviderClient
import com.example.ai.OptionalAiProtocol
import com.example.ai.OptionalProviderPreset
import com.example.ai.RespondingAiRole
import com.example.ai.WebSearchResult
import com.example.ai.WebSearchService
import com.example.data.firebase.BackendStatus
import com.example.data.firebase.FirebaseManager
import com.example.data.local.ActionTimelineEntity
import com.example.data.local.ChatMessageEntity
import com.example.data.local.MemoryEntity
import com.example.data.local.NoteEntity
import com.example.data.local.ReminderEntity
import com.example.data.local.TaskCheckpointEntity
import com.example.data.repository.AiProviderType
import com.example.data.repository.AiRoutingMode
import com.example.data.repository.AyraSettings
import com.example.data.repository.ConversationRepository
import com.example.data.repository.InterruptPolicy
import com.example.data.repository.LanguagePreference
import com.example.data.repository.LowEndModeOption
import com.example.data.repository.MemoryEngine
import com.example.data.repository.ResponseStyle
import com.example.data.repository.SettingsRepository
import com.example.data.repository.TaskRecoveryRepository
import com.example.health.SystemHealthMonitor
import com.example.health.SystemHealthReport
import com.example.location.LocationFetchResult
import com.example.location.LocationHelper
import com.example.notification.NotificationBridge
import com.example.notification.NotificationReadResult
import com.example.overlay.FloatingOrbService
import com.example.permissions.PermissionItemState
import com.example.permissions.PermissionKind
import com.example.permissions.PermissionManager
import com.example.reminder.ReminderManager
import com.example.screen.MissingScreenPermission
import com.example.screen.ScreenCaptureManager
import com.example.screen.ScreenUnderstandingEngine
import com.example.screen.ScreenUnderstandingOutcome
import com.example.security.ApiKeyStore
import com.example.security.ApiProviderKey
import com.example.security.SecretRedactor
import com.example.security.SharedAiProvider
import com.example.engine.*
import com.example.system.ShizukuDiagnosticsState
import com.example.system.ShizukuModule
import android.os.Build
import android.provider.MediaStore
import com.example.data.repository.TtsProviderType
import com.example.voice.AmbientWakeAudioEngine
import com.example.voice.AmbientWakeState
import com.example.voice.AudioDiagnosticSnapshot
import com.example.voice.AudioErrorCategory
import com.example.voice.AudioSessionDiagnostics
import com.example.voice.CartesiaStatus
import com.example.voice.CartesiaVoiceInfo
import com.example.voice.DetectedLanguage
import com.example.voice.ElevenLabsStatus
import com.example.voice.ElevenLabsSubscriptionInfo
import com.example.voice.ElevenLabsVoiceInfo
import com.example.voice.NativeFemaleTtsStatus
import com.example.voice.VoiceCloneClipState
import com.example.voice.VoiceEngine
import com.example.voice.VoiceMessageDraftState
import com.example.voice.VoiceOption
import com.example.voice.VoiceUiState
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

private const val TAG = "AssistantCoordinator"

const val SPECIAL_PERMISSION_ACCESSIBILITY = "AYRA_ACCESSIBILITY_PERMISSION"
const val SPECIAL_PERMISSION_MEDIA_PROJECTION = "AYRA_MEDIA_PROJECTION_PERMISSION"
const val SPECIAL_PERMISSION_OVERLAY = "AYRA_OVERLAY_PERMISSION"

sealed interface VoiceCloneUiState {
    data object Idle : VoiceCloneUiState
    data class Processing(val message: String) : VoiceCloneUiState
    data class Ready(
        val voice: CartesiaVoiceInfo,
        val fromCloning: Boolean,
        val statusText: String
    ) : VoiceCloneUiState
    data class Error(val message: String) : VoiceCloneUiState
}

data class FileMetadataInfo(
    val displayName: String,
    val sizeBytes: Long = -1L,
    val mimeType: String = ""
) {
    fun formattedSummaryBn(): String = buildString {
        append(displayName)
        if (sizeBytes > 0L) {
            append(" (${formatFileSize(sizeBytes)})")
        }
        if (mimeType.isNotBlank()) {
            append(" • $mimeType")
        }
    }

    companion object {
        fun formatFileSize(bytes: Long): String {
            if (bytes < 1024L) return "${bytes} B"
            val kb = bytes / 1024.0
            if (kb < 1024.0) return String.format(java.util.Locale.US, "%.1f KB", kb)
            val mb = kb / 1024.0
            return String.format(java.util.Locale.US, "%.1f MB", mb)
        }
    }
}

data class PendingAttachment(
    val uri: Uri,
    val displayName: String,
    val isImage: Boolean,
    val textSnippet: String? = null,
    val sizeBytes: Long = -1L,
    val mimeType: String = ""
)

sealed interface PendingMediaRequest {
    data class PickPhoto(val query: String) : PendingMediaRequest
    data class PickVideo(val query: String) : PendingMediaRequest
    data class RequestSystemDelete(val uri: Uri, val displayName: String, val isVideo: Boolean) : PendingMediaRequest
}

data class MissingPermissionPrompt(
    val permission: String,
    val reason: String
)

class AssistantCoordinator(
    private val appContext: Context,
    val apiKeyStore: ApiKeyStore,
    val settingsRepo: SettingsRepository,
    val firebaseManager: FirebaseManager,
    val memoryEngine: MemoryEngine,
    val conversationRepo: ConversationRepository,
    val taskRecoveryRepo: TaskRecoveryRepository? = null,
    val actionEngine: ActionEngine,
    val aiEngine: AIEngine,
    val screenUnderstandingEngine: ScreenUnderstandingEngine,
    val webSearchService: WebSearchService,
    val liveInfoService: LiveInfoService,
    val callControlManager: CallControlManager,
    val ambientWakeAudioEngine: AmbientWakeAudioEngine,
    val unifiedSettingsController: UnifiedSettingsController,
    val voiceEngine: VoiceEngine,
    val reminderManager: ReminderManager,
    val permissionManager: PermissionManager,
    val locationHelper: LocationHelper,
    val sessionState: AssistantSessionStateHolder,
    private val systemHealthMonitor: SystemHealthMonitor? = null,
    val shizukuModule: ShizukuModule = ShizukuModule(appContext)
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private val _pageLimit = MutableStateFlow(30)

    @kotlinx.coroutines.ExperimentalCoroutinesApi
    val messages: StateFlow<List<ChatMessageEntity>> = _pageLimit
        .flatMapLatest { limit -> conversationRepo.observeMessages(limit) }
        .stateIn(scope, SharingStarted.WhileSubscribed(5000), emptyList())

    val totalMessageCount: StateFlow<Int> = conversationRepo.observeTotalCount()
        .stateIn(scope, SharingStarted.WhileSubscribed(5000), 0)

    val memories: StateFlow<List<MemoryEntity>> = memoryEngine.allMemories
        .stateIn(scope, SharingStarted.WhileSubscribed(5000), emptyList())

    val notes: StateFlow<List<NoteEntity>> = memoryEngine.allNotes
        .stateIn(scope, SharingStarted.WhileSubscribed(5000), emptyList())

    val reminders: StateFlow<List<ReminderEntity>> = memoryEngine.allReminders
        .stateIn(scope, SharingStarted.WhileSubscribed(5000), emptyList())

    val settings: StateFlow<AyraSettings> = settingsRepo.settingsFlow
        .stateIn(scope, SharingStarted.WhileSubscribed(5000), AyraSettings())

    val backendStatus: StateFlow<BackendStatus> = firebaseManager.status
    val voiceState: StateFlow<VoiceUiState> = voiceEngine.state
    val availableVoices: StateFlow<List<VoiceOption>> = voiceEngine.availableVoices
    val cartesiaStatus: StateFlow<CartesiaStatus> = voiceEngine.cartesiaStatus
    val cartesiaFemaleVoices: StateFlow<List<CartesiaVoiceInfo>> = voiceEngine.cartesiaFemaleVoices
    val elevenLabsStatus: StateFlow<ElevenLabsStatus> = voiceEngine.elevenLabsStatus
    val elevenLabsVoices: StateFlow<List<ElevenLabsVoiceInfo>> = voiceEngine.elevenLabsVoices
    val elevenLabsSubscription: StateFlow<ElevenLabsSubscriptionInfo> = voiceEngine.elevenLabsSubscription
    val audioDiagnostics: StateFlow<AudioDiagnosticSnapshot> = AudioSessionDiagnostics.snapshot
    val voiceCloneClipState: StateFlow<VoiceCloneClipState> = voiceEngine.voiceCloneClipState
    val nativeFemaleStatus: StateFlow<NativeFemaleTtsStatus> = voiceEngine.nativeFemaleStatus
    val isScreenCaptureActive: StateFlow<Boolean> = ScreenCaptureManager.isCaptureActive
    val screenCaptureStatusText: StateFlow<String> = ScreenCaptureManager.statusMessage
    val sessionSnapshot: StateFlow<AssistantSessionSnapshot> = sessionState.snapshot
    val aiDiagnostics: StateFlow<AiProviderDiagnostics> = aiEngine.diagnostics
    val ambientWakeState: StateFlow<AmbientWakeState> = ambientWakeAudioEngine.state

    val cartesiaDetectedModels: StateFlow<List<String>> = voiceEngine.cartesiaDetectedModels

    private val _geminiKeyMasked = MutableStateFlow(apiKeyStore.getMaskedKey(ApiProviderKey.GEMINI))
    val geminiKeyMasked: StateFlow<String> = _geminiKeyMasked.asStateFlow()

    private val _groqKeyMasked = MutableStateFlow(apiKeyStore.getMaskedKey(ApiProviderKey.GROQ))
    val groqKeyMasked: StateFlow<String> = _groqKeyMasked.asStateFlow()

    private val _openRouterKeyMasked = MutableStateFlow(apiKeyStore.getMaskedKey(ApiProviderKey.OPENROUTER))
    val openRouterKeyMasked: StateFlow<String> = _openRouterKeyMasked.asStateFlow()

    private val _openRouterBackupKeyMasked = MutableStateFlow(apiKeyStore.getMaskedKey(ApiProviderKey.OPENROUTER_BACKUP))
    val openRouterBackupKeyMasked: StateFlow<String> = _openRouterBackupKeyMasked.asStateFlow()

    private val _aimlApiKeyMasked = MutableStateFlow(apiKeyStore.getMaskedKey(ApiProviderKey.AIMLAPI))
    val aimlApiKeyMasked: StateFlow<String> = _aimlApiKeyMasked.asStateFlow()

    private val _openAiKeyMasked = MutableStateFlow(apiKeyStore.getMaskedKey(ApiProviderKey.OPENAI))
    val openAiKeyMasked: StateFlow<String> = _openAiKeyMasked.asStateFlow()

    private val _zAiKeyMasked = MutableStateFlow(apiKeyStore.getMaskedKey(ApiProviderKey.ZAI))
    val zAiKeyMasked: StateFlow<String> = _zAiKeyMasked.asStateFlow()

    private val _optionalKeyMasked = MutableStateFlow(apiKeyStore.getMaskedKey(ApiProviderKey.OPTIONAL_AI))
    val optionalKeyMasked: StateFlow<String> = _optionalKeyMasked.asStateFlow()

    private val _cartesiaKeyMasked = MutableStateFlow(apiKeyStore.getMaskedKey(ApiProviderKey.CARTESIA))
    val cartesiaKeyMasked: StateFlow<String> = _cartesiaKeyMasked.asStateFlow()

    private val _elevenLabsKeyMasked = MutableStateFlow(apiKeyStore.getMaskedKey(ApiProviderKey.ELEVENLABS))
    val elevenLabsKeyMasked: StateFlow<String> = _elevenLabsKeyMasked.asStateFlow()

    private val _apiGroupMaskedKeys = MutableStateFlow(snapshotAllGroupMaskedKeys())
    val apiGroupMaskedKeys: StateFlow<Map<Int, Map<SharedAiProvider, String>>> = _apiGroupMaskedKeys.asStateFlow()

    private fun snapshotAllGroupMaskedKeys(): Map<Int, Map<SharedAiProvider, String>> {
        return (1..ApiKeyStore.MAX_API_GROUPS).associateWith { gId ->
            SharedAiProvider.entries.associateWith { provider ->
                apiKeyStore.getMaskedGroupKey(gId, provider)
            }
        }
    }

    private val _callCapabilities = MutableStateFlow(callControlManager.probeCapabilities())
    val callCapabilities: StateFlow<CallControlCapabilities> = _callCapabilities.asStateFlow()

    private val _voiceCloneUiState = MutableStateFlow<VoiceCloneUiState>(VoiceCloneUiState.Idle)
    val voiceCloneUiState: StateFlow<VoiceCloneUiState> = _voiceCloneUiState.asStateFlow()

    private val _isThinking = MutableStateFlow(false)
    val isThinking: StateFlow<Boolean> = _isThinking.asStateFlow()

    private val _streamingText = MutableStateFlow<String?>(null)
    val streamingText: StateFlow<String?> = _streamingText.asStateFlow()

    private val _pendingConfirmation = MutableStateFlow<PendingSensitiveAction?>(null)
    val pendingConfirmation: StateFlow<PendingSensitiveAction?> = _pendingConfirmation.asStateFlow()

    private val _pendingDisambiguation = MutableStateFlow<ActionOutcome.NeedsDisambiguation?>(null)
    val pendingDisambiguation: StateFlow<ActionOutcome.NeedsDisambiguation?> = _pendingDisambiguation.asStateFlow()

    private val _missingPermissionPrompt = MutableStateFlow<MissingPermissionPrompt?>(null)
    val missingPermissionPrompt: StateFlow<MissingPermissionPrompt?> = _missingPermissionPrompt.asStateFlow()

    private val _lastBrowserSearchUrl = MutableStateFlow<String?>(null)
    val lastBrowserSearchUrl: StateFlow<String?> = _lastBrowserSearchUrl.asStateFlow()

    private val _pendingAttachment = MutableStateFlow<PendingAttachment?>(null)
    val pendingAttachment: StateFlow<PendingAttachment?> = _pendingAttachment.asStateFlow()

    private val _pendingMediaRequest = MutableStateFlow<PendingMediaRequest?>(null)
    val pendingMediaRequest: StateFlow<PendingMediaRequest?> = _pendingMediaRequest.asStateFlow()

    private val _lastPickedFileMeta = MutableStateFlow<FileMetadataInfo?>(null)
    val lastPickedFileMeta: StateFlow<FileMetadataInfo?> = _lastPickedFileMeta.asStateFlow()

    private val _permissionItems = MutableStateFlow<List<PermissionItemState>>(emptyList())
    val permissionItems: StateFlow<List<PermissionItemState>> = _permissionItems.asStateFlow()

    private val _toastBanner = MutableStateFlow<String?>(null)
    val toastBanner: StateFlow<String?> = _toastBanner.asStateFlow()

    private val _restorableCheckpoint = MutableStateFlow<TaskCheckpointEntity?>(null)
    val restorableCheckpoint: StateFlow<TaskCheckpointEntity?> = _restorableCheckpoint.asStateFlow()

    val actionTimelineEvents: StateFlow<List<ActionTimelineEntity>> = (
        taskRecoveryRepo?.recentTimelineEvents ?: kotlinx.coroutines.flow.flowOf(emptyList())
    ).stateIn(scope, SharingStarted.WhileSubscribed(5000), emptyList())

    val voiceMessageDraftState: StateFlow<VoiceMessageDraftState> = voiceEngine.voiceMessageDraftState

    val systemHealthReport: StateFlow<SystemHealthReport?> =
        systemHealthMonitor?.latestReport ?: MutableStateFlow(null)

    private val _shizukuStatus = MutableStateFlow(shizukuModule.probeStatus(false))
    val shizukuStatus: StateFlow<ShizukuDiagnosticsState> = _shizukuStatus.asStateFlow()

    val modularEngines: ModularEngineRegistry by lazy {
        val smartCache = SmartContextCache()
        val ctxEngine = screenUnderstandingEngine.screenContextEngine
        val monitor = systemHealthMonitor ?: SystemHealthMonitor(
            context = appContext,
            permissionManager = permissionManager,
            voiceEngine = voiceEngine,
            aiEngine = aiEngine,
            firebaseManager = firebaseManager,
            shizukuModule = shizukuModule
        )
        ModularEngineRegistry(
            webResearchEngine = WebResearchEngine(webSearchService, liveInfoService),
            knowledgeEngine = KnowledgeEngine(),
            multiAgentEngine = MultiAgentEngine(aiEngine.departmentOrchestrator),
            hybridLocalCloudBrain = HybridLocalCloudBrain(),
            multimodalUnderstandingEngine = MultimodalUnderstandingEngine(),
            predictivePlanningEngine = PredictivePlanningEngine(),
            smartRecoveryEngine = SmartRecoveryEngine(taskRecoveryRepo),
            taskQueueEngine = TaskQueueEngine(),
            safetyEngine = SafetyEngine(),
            confidenceDecisionEngine = ConfidenceDecisionEngine(),
            actionHistoryAuditEngine = ActionHistoryAuditEngine(taskRecoveryRepo),
            fastIntentRouter = FastIntentRouter(),
            feedbackLearningEngine = FeedbackLearningEngine(aiEngine.providerManager),
            activePerceptionEngine = ActivePerceptionEngine(ctxEngine),
            longTermMemoryEngine = LongTermMemoryEngine(memoryEngine),
            selfDiagnosticsEngine = SelfDiagnosticsEngine(monitor),
            permissionRecommendationEngine = PermissionRecommendationEngine(permissionManager, shizukuModule),
            adaptiveDeviceCompatibilityEngine = AdaptiveDeviceCompatibilityEngine(appContext),
            parallelContextAnalyzer = ParallelContextAnalyzer(ctxEngine, smartCache),
            smartContextCache = smartCache,
            screenContextEngine = ctxEngine,
            shizukuModule = shizukuModule,
            aiEngine = aiEngine,
            voiceEngine = voiceEngine
        )
    }

    private data class QueuedCommand(
        val text: String,
        val fromVoiceTurn: Boolean,
        val attachment: PendingAttachment? = null
    )

    private val commandQueue = ArrayDeque<QueuedCommand>()

    private var initialized = false
    private var pendingGreetingRetry = false
    private var voiceConversationLoopActive = false
    private var consecutiveVoiceLoopErrors = 0
    private var crossAppOrbHandoffActive = false
    private var activeAutomationJob: Job? = null
    private var activeCheckpointTaskId: String? = null
    private var proactiveIdleJob: Job? = null
    private var lastProactiveOfferedPkg: String = ""
    private var lastProactiveOfferAtMs: Long = 0L
    private var lastNotifDedupeKey: String = ""
    private var lastUserInteractionAtMs: Long = System.currentTimeMillis()
    private var lastSelectedMediaUri: Uri? = null
    private var lastSelectedMediaIsVideo: Boolean = false
    private val emptyScreenTracker = ScreenUnderstandingEngine.EmptyScreenAwarenessTracker()
    private var activeAiTurnJob: Job? = null
    private var lastProcessedCommandText: String = ""
    private var lastProcessedCommandAtMs: Long = 0L

    @Volatile
    private var preferBackupAiForVoiceSession: Boolean = false
    private var lastContextApp: String = ""
    private var lastContextQuery: String = ""
    private var lastContextOrdinal: Int? = null
    private var lastContextContact: String = ""

    fun initializeOnce() {
        if (initialized) return
        initialized = true
        voiceEngine.initializeTtsIfNeeded()
        voiceEngine.onBeforeStartListening = {
            ambientWakeAudioEngine.pauseForRecognition()
        }
        voiceEngine.onTtsPlaybackStarted = { firstAudioMs ->
            aiEngine.recordTtsStartLatency(firstAudioMs)
        }
        voiceEngine.onRecognitionEnded = {
            // Fix C3: Always unpause ambient/wake monitor once SpeechRecognizer finishes its turn
            ambientWakeAudioEngine.resumeAfterRecognition()
            syncAmbientAndWakeWordMonitor(settings.value)

            val errState = voiceEngine.state.value
            val cat = voiceEngine.lastRecognitionErrorCategory
            val snapNow = sessionState.snapshot.value
            val isTransientRecovering = errState !is VoiceUiState.Error && (
                cat == AudioErrorCategory.TRANSIENT_RECOVERABLE ||
                    snapNow.phase == AssistantPhase.RECOVERING
                )

            if (errState is VoiceUiState.Error) {
                systemHealthMonitor?.recordError("SpeechRecognizer", errState.message)
                // Root-cause fix: NEVER treat active THINKING or SPEAKING as permanent voice-loop blockers;
                // maybeResumeVoiceLoopAfterReply() will restart listening right after the active reply finishes.
                val blockedForever = cat in setOf(
                    AudioErrorCategory.PERMISSION_DENIED,
                    AudioErrorCategory.OS_PRIVACY_BLOCKED,
                    AudioErrorCategory.FATAL
                ) || snapNow.shutdownComplete ||
                    snapNow.phase in setOf(AssistantPhase.PAUSED, AssistantPhase.SLEEPING, AssistantPhase.SHUTDOWN) ||
                    settings.value.silentModeEnabled

                if (blockedForever || !voiceConversationLoopActive) {
                    voiceConversationLoopActive = false
                    sessionState.setVoiceConversationActive(false)
                } else if (_isThinking.value || voiceEngine.isCurrentlySpeaking) {
                    // Active AI turn / TTS playback in progress — preserve voiceConversationLoopActive = true
                    // so maybeResumeVoiceLoopAfterReply() restarts the mic immediately after speaking completes.
                    sessionState.setVoiceConversationActive(true)
                } else {
                    consecutiveVoiceLoopErrors++
                    if (consecutiveVoiceLoopErrors >= 8) {
                        // Circuit breaker to protect battery & OS binder when recognizer continuously fails
                        voiceConversationLoopActive = false
                        sessionState.setVoiceConversationActive(false)
                    } else {
                        voiceEngine.markRecoveryCycleStarted()
                        sessionState.setRecovering("মাইক্রোফোন পুনরায় চালু হচ্ছে...")
                        scope.launch {
                            delay(if (cat == AudioErrorCategory.AUDIO_HARDWARE) 80L else 45L)
                            val latest = sessionState.snapshot.value
                            if (voiceConversationLoopActive &&
                                !settings.value.silentModeEnabled &&
                                !latest.shutdownComplete &&
                                latest.phase !in setOf(AssistantPhase.PAUSED, AssistantPhase.SLEEPING, AssistantPhase.SHUTDOWN) &&
                                !_isThinking.value &&
                                !voiceEngine.isCurrentlySpeaking &&
                                !voiceEngine.isCurrentlyListening
                            ) {
                                startVoiceListeningLoopTurn(forceRestart = true)
                            }
                        }
                    }
                }
            } else if (isTransientRecovering &&
                voiceConversationLoopActive &&
                !_isThinking.value &&
                !voiceEngine.isCurrentlySpeaking
            ) {
                // Fix C2: Silent idle/no-match/timeout recovery when VoiceUiState stayed Idle
                val loopInactive = snapNow.shutdownComplete ||
                    snapNow.phase in setOf(AssistantPhase.PAUSED, AssistantPhase.SLEEPING, AssistantPhase.SHUTDOWN) ||
                    settings.value.silentModeEnabled
                if (loopInactive) {
                    voiceConversationLoopActive = false
                    sessionState.setVoiceConversationActive(false)
                } else {
                    consecutiveVoiceLoopErrors++
                    if (consecutiveVoiceLoopErrors >= 8) {
                        voiceConversationLoopActive = false
                        sessionState.setVoiceConversationActive(false)
                        sessionState.setIdle()
                    } else {
                        voiceEngine.markRecoveryCycleStarted()
                        scope.launch {
                            val backoffMs = (40L * consecutiveVoiceLoopErrors).coerceAtMost(320L)
                            delay(backoffMs)
                            val latest = sessionState.snapshot.value
                            if (voiceConversationLoopActive &&
                                !settings.value.silentModeEnabled &&
                                !latest.shutdownComplete &&
                                latest.phase !in setOf(AssistantPhase.PAUSED, AssistantPhase.SLEEPING, AssistantPhase.SHUTDOWN) &&
                                !_isThinking.value &&
                                !voiceEngine.isCurrentlySpeaking &&
                                !voiceEngine.isCurrentlyListening
                            ) {
                                startVoiceListeningLoopTurn(forceRestart = false)
                            }
                        }
                    }
                }
            } else {
                consecutiveVoiceLoopErrors = 0
            }
        }
        refreshPermissions()

        // Pre-warm app launcher index off main thread for fast cold-launch app lookup
        scope.launch(Dispatchers.IO) {
            runCatching { actionEngine.warmUpLauncherIndex() }
        }

        // Safely transition any stale RUNNING tasks to INTERRUPTED without auto-resuming
        scope.launch {
            val recovered = runCatching { taskRecoveryRepo?.restoreOnStartup() }.getOrNull()
            if (recovered != null) {
                _restorableCheckpoint.value = recovered
            }
        }

        scope.launch {
            val initialSettings = settingsRepo.settingsFlow.first()
            ScreenEngine.setUserAssistanceEnabled(initialSettings.screenAssistanceEnabled)
            NotificationBridge.setUserAccessEnabled(initialSettings.notificationAccessEnabled)
            aiEngine.restorePersistedConnections(initialSettings)
            refreshMaskedKeyStates()

            firebaseManager.onAutoSyncRequested = {
                if (settings.value.cloudSyncEnabled) {
                    syncAllFirebaseDataNow()
                }
            }
            firebaseManager.onRemoteDataChanged = {
                if (settings.value.cloudSyncEnabled) {
                    pullRemoteFirebaseDataNow()
                }
            }
            firebaseManager.refreshLocalModeStatus(
                cloudSyncEnabled = initialSettings.cloudSyncEnabled,
                customDbUrl = initialSettings.realtimeDbUrl
            )
            if (initialSettings.cloudSyncEnabled) {
                reconnectBackend(initialSettings.realtimeDbUrl)
            }
            if (initialSettings.silentModeEnabled) {
                sessionState.setSilent()
            }
            // API-first rule: NEVER trigger Cartesia/ElevenLabs API calls on startup unless user already saved a key
            if (apiKeyStore.hasKey(ApiProviderKey.CARTESIA)) {
                voiceEngine.connectCartesia(
                    preferredVoiceId = initialSettings.cartesiaDefaultVoiceId,
                    preferredModelId = initialSettings.cartesiaTtsModelId
                ).onSuccess { det ->
                    settingsRepo.saveCartesiaConnectionMetadata(
                        voiceId = det.selectedVoice.voiceId,
                        voiceName = det.selectedVoice.name,
                        ttsModelId = det.selectedTtsModelId,
                        availableTtsModels = det.availableTtsModels,
                        connected = true
                    )
                }
            }
            if (apiKeyStore.hasKey(ApiProviderKey.ELEVENLABS)) {
                voiceEngine.connectElevenLabs(
                    preferredVoiceId = initialSettings.elevenLabsVoiceId,
                    preferredModelId = initialSettings.elevenLabsModelId
                ).onSuccess { det ->
                    settingsRepo.saveElevenLabsConnectionMetadata(
                        voiceId = det.selectedVoice.voiceId,
                        voiceName = det.selectedVoice.name,
                        modelId = initialSettings.elevenLabsModelId,
                        connected = true
                    )
                }
            }
        }

        // Observe settings & diagnostics to keep operational flags and ambient/wake monitoring in sync
        scope.launch {
            combine(settings, aiDiagnostics) { st, diag -> st to diag }
                .collect { (st, diag) ->
                    val activePhase = sessionState.snapshot.value.phase
                    val inShutdown = activePhase == AssistantPhase.SHUTDOWN || sessionState.snapshot.value.shutdownComplete
                    sessionState.updateOperationalFlags(
                        isSilentMode = st.silentModeEnabled,
                        isProactiveWatching = st.proactiveScreenAwarenessEnabled && !st.silentModeEnabled && !inShutdown,
                        activeProviderLabel = diag.lastUsedProvider?.label ?: "OpenRouter AI (অপেক্ষমাণ)",
                        activeApiGroupId = st.activeApiGroupId,
                        activeDepartmentLabel = diag.activeDepartment.titleBn,
                        primaryAiEnabled = st.openRouterEnabled || st.geminiEnabled || st.groqEnabled,
                        backupAiEnabled = st.openRouterBackupKeyEnabled
                    )
                    if (!inShutdown) {
                        syncAmbientAndWakeWordMonitor(st)
                    }
                }
        }

        // Keep full-duplex barge-in monitor synchronized with speaking & voice loop phase transitions
        scope.launch {
            sessionState.snapshot
                .map { Triple(it.phase, it.isVoiceConversationActive, it.shutdownComplete) }
                .distinctUntilChanged()
                .collect { (_, _, shutdownComplete) ->
                    if (!shutdownComplete) {
                        syncAmbientAndWakeWordMonitor(settings.value)
                    }
                }
        }

        // Proactive opt-in idle screen awareness (checks 10s after screen state transition or idle absence)
        scope.launch {
            ScreenEngine.screenChangeEvents.collect { signal ->
                scheduleIdleScreenCheck(signal.packageName)
            }
        }

        // Proactive opt-in non-sensitive incoming notification reader/offer
        scope.launch {
            NotificationBridge.incomingNotifications.collect { notif ->
                val curSettings = settings.value
                val curSnap = sessionState.snapshot.value
                if (!curSettings.proactiveScreenAwarenessEnabled || curSettings.silentModeEnabled ||
                    curSnap.phase in setOf(
                        AssistantPhase.LISTENING,
                        AssistantPhase.SPEAKING,
                        AssistantPhase.EXECUTING,
                        AssistantPhase.SLEEPING,
                        AssistantPhase.SHUTDOWN
                    )
                ) {
                    return@collect
                }
                val key = "${notif.packageName}|${notif.title}|${notif.postTime / 5000}"
                if (key == lastNotifDedupeKey) return@collect
                lastNotifDedupeKey = key

                val msg = "${notif.appLabel} থেকে ${notif.title}-এর নতুন নোটিফিকেশন এসেছে: ${notif.text.take(90)}। উত্তর দেব কি?"
                saveAndSpeakAssistantReply(
                    reply = msg,
                    languageTag = "bn",
                    actionSummary = "নতুন নোটিফিকেশন",
                    proactive = true
                )
            }
        }

        // Refresh permission list whenever MediaProjection session starts/stops
        scope.launch {
            ScreenCaptureManager.isCaptureActive.collect { active ->
                refreshPermissions()
                if (active && settings.value.proactiveScreenAwarenessEnabled) {
                    scheduleIdleScreenCheck(ScreenEngine.currentForegroundPackage().orEmpty())
                }
            }
        }

        // Retry deferred greeting once voice engine or Cartesia becomes ready
        scope.launch {
            combine(voiceEngine.ttsReady, voiceEngine.cartesiaStatus) { ttsOk, cStatus ->
                ttsOk || cStatus is CartesiaStatus.Connected
            }.collect { anyVoiceReady ->
                if (anyVoiceReady && pendingGreetingRetry) {
                    val snap = sessionState.snapshot.value
                    if (snap.isSessionActive && !snap.hasGreetedInSession && !snap.shutdownComplete) {
                        pendingGreetingRetry = false
                        greetIfNewSession()
                    }
                }
            }
        }
    }

    fun refreshPermissions() {
        _permissionItems.value = permissionManager.collectAllStatuses()
        _callCapabilities.value = callControlManager.probeCapabilities()
        _shizukuStatus.value = shizukuModule.probeStatus(settings.value.shizukuModuleEnabled)
        if (permissionManager.isAccessibilityEnabled() && !ScreenEngine.isUserAssistanceEnabled.value) {
            setScreenAssistanceEnabled(true)
        }
        if (permissionManager.isNotificationListenerEnabled() && !NotificationBridge.isUserAccessEnabled.value) {
            setNotificationAccessEnabled(true)
        }
        syncAmbientAndWakeWordMonitor(settings.value)
    }

    private fun syncAmbientAndWakeWordMonitor(st: AyraSettings) {
        val snap = sessionState.snapshot.value
        val inShutdown = snap.phase == AssistantPhase.SHUTDOWN || snap.shutdownComplete
        val inSleep = snap.phase == AssistantPhase.SLEEPING
        val inPaused = snap.phase == AssistantPhase.PAUSED

        val wantAmbient = st.ambientListeningEnabled && !st.silentModeEnabled && !inShutdown && !inSleep && !inPaused
        val wantWake = st.heyAyraWakeWordEnabled && !inShutdown
        val wantFullDuplexBargeIn = (voiceConversationLoopActive || voiceEngine.isCurrentlySpeaking || snap.phase == AssistantPhase.SPEAKING) &&
            !st.silentModeEnabled && !inShutdown && !inSleep && !inPaused

        if ((!wantAmbient && !wantWake && !wantFullDuplexBargeIn) || !permissionManager.isRuntimeGranted(Manifest.permission.RECORD_AUDIO)) {
            ambientWakeAudioEngine.stopMonitoring()
            sessionState.pulseUserMicMonitoringRms(0f, active = false)
            sessionState.updateOperationalFlags(
                isAmbientListening = false,
                isWakeWordActive = false
            )
            return
        }

        if (ambientWakeAudioEngine.isPausedForRecognition() || voiceEngine.isCurrentlyListening) {
            return
        }

        val started = ambientWakeAudioEngine.startMonitoring(
            ambientMode = wantAmbient || wantFullDuplexBargeIn,
            wakeWordMode = wantWake,
            isSpeakingOrBusy = {
                val cur = sessionState.snapshot.value
                cur.phase == AssistantPhase.LISTENING ||
                    cur.phase == AssistantPhase.THINKING ||
                    _isThinking.value
            },
            isSpeakingProvider = {
                voiceEngine.isCurrentlySpeaking ||
                    sessionState.snapshot.value.phase == AssistantPhase.SPEAKING
            },
            onSpeechOnsetDetected = {
                scope.launch {
                    handleAmbientOrWakeSpeechOnset()
                }
            },
            onLiveRms = { rmsNorm ->
                sessionState.pulseUserMicMonitoringRms(rmsNorm, active = true)
            }
        )
        sessionState.updateOperationalFlags(
            isAmbientListening = started && wantAmbient,
            isWakeWordActive = started && wantWake
        )
    }

    private fun handleAmbientOrWakeSpeechOnset() {
        val cur = sessionState.snapshot.value
        val st = settings.value
        if (cur.shutdownComplete || cur.phase == AssistantPhase.SHUTDOWN) return
        if (cur.phase == AssistantPhase.LISTENING || voiceEngine.isCurrentlyListening) return
        if (!permissionManager.isRuntimeGranted(Manifest.permission.RECORD_AUDIO)) return

        val isSpeakingNow = voiceEngine.isCurrentlySpeaking || cur.phase == AssistantPhase.SPEAKING
        val shouldStopSpeakingFirst = isSpeakingNow && st.interruptPolicy == InterruptPolicy.ANY_SPEECH_INTERRUPTS

        if (shouldStopSpeakingFirst) {
            sessionState.setUserInterrupting("ব্যবহারকারীর কথায় থামছি — শুনছি...")
            activeAiTurnJob?.cancel()
            activeAiTurnJob = null
            _isThinking.value = false
            _streamingText.value = null
            clearCommandQueue()
        } else if (isSpeakingNow) {
            // Explicit-stop-only policy: duck AI speaker volume cleanly while listening for stop phrase
            voiceEngine.setPlaybackDucked(true)
        }

        voiceEngine.startListening(
            preferredLocaleTag = "bn-BD",
            forceRestart = false,
            interruptSpeaking = shouldStopSpeakingFirst
        ) { recognizedText, _ ->
            val clean = recognizedText.trim()
            if (clean.isBlank()) {
                voiceEngine.setPlaybackDucked(false)
                return@startListening
            }
            val snapshotNow = sessionState.snapshot.value
            val stillSpeaking = voiceEngine.isCurrentlySpeaking || snapshotNow.phase == AssistantPhase.SPEAKING
            val activeTtsText = voiceEngine.activeTtsSpokenText
            val recentlySpoke = (System.currentTimeMillis() - voiceEngine.lastTtsFinishedAtMs) < 600L
            if ((stillSpeaking || recentlySpoke) &&
                VoiceEngine.isLikelyOwnTtsEcho(clean, activeTtsText)
            ) {
                voiceEngine.setPlaybackDucked(false)
                return@startListening
            }
            if (stillSpeaking) {
                if (VoiceEngine.shouldInterruptSpeaking(clean, st.interruptPolicy) ||
                    VoiceEngine.isExplicitInterruptPhrase(clean)
                ) {
                    sessionState.setUserInterrupting("নতুন নির্দেশে থামানো হয়েছে")
                    activeAiTurnJob?.cancel()
                    activeAiTurnJob = null
                    voiceEngine.stopSpeaking()
                    sendMessage(clean, fromVoiceTurn = true)
                } else {
                    voiceEngine.setPlaybackDucked(false)
                }
            } else if (VoiceEngine.isExplicitInterruptPhrase(clean)) {
                sendMessage(clean, fromVoiceTurn = true)
            } else if (snapshotNow.phase == AssistantPhase.SLEEPING ||
                (!st.ambientListeningEnabled && !voiceConversationLoopActive && st.heyAyraWakeWordEnabled)
            ) {
                if (AmbientWakeAudioEngine.isHeyAyraWakePhrase(clean)) {
                    val remainder = AmbientWakeAudioEngine.stripWakePhrasePrefix(clean)
                    wakeUpFromSleepOrShutdown()
                    if (remainder.isNotBlank()) {
                        sendMessage(remainder, fromVoiceTurn = true)
                    } else {
                        scope.launch {
                            saveAndSpeakAssistantReply(
                                "বলো, কী করতে পারি?",
                                "bn",
                                actionSummary = "Hey AYRA সক্রিয়"
                            )
                        }
                    }
                } else if (snapshotNow.phase == AssistantPhase.SLEEPING) {
                    sessionState.setSleeping()
                }
            } else {
                sendMessage(clean, fromVoiceTurn = true)
            }
        }
    }

    fun loadMoreMessages() {
        _pageLimit.value += 30
    }

    fun dismissToastBanner() {
        _toastBanner.value = null
    }

    fun postBanner(message: String) {
        _toastBanner.value = message
    }

    fun dismissBrowserUrlOffer() {
        _lastBrowserSearchUrl.value = null
    }

    fun clearMissingPermissionPrompt() {
        _missingPermissionPrompt.value = null
    }

    fun isCrossAppOrbHandoffActive(): Boolean {
        return crossAppOrbHandoffActive ||
            FloatingOrbService.isRunning.value ||
            voiceConversationLoopActive
    }

    fun hideFloatingOrbOnly() {
        crossAppOrbHandoffActive = false
        sessionState.setFloatingOrbAutoActivatedReason(null)
        scope.launch {
            settingsRepo.setFloatingOrbEnabled(false)
        }
    }

    fun endAssistantSession() {
        pendingGreetingRetry = false
        voiceConversationLoopActive = false
        crossAppOrbHandoffActive = false
        clearCommandQueue()
        sessionState.setVoiceConversationActive(false)
        voiceEngine.stopListening()
        voiceEngine.stopSpeaking()
        _isThinking.value = false
        _streamingText.value = null
        sessionState.endSession()
    }

    fun completeOnboardingWithName(name: String) {
        scope.launch {
            val cleanName = name.trim()
            settingsRepo.completeOnboarding(cleanName)
            if (cleanName.isNotBlank()) {
                memoryEngine.saveMemory("ব্যবহারকারীর নাম: $cleanName", "user_name")
            }
            val updated = settingsRepo.settingsFlow.first()
            sessionState.endSession()
            sessionState.startSession()
            triggerGreetingInternal(updated, onComplete = null)
        }
    }

    fun greetIfNewSession() {
        scope.launch {
            val currentSettings = settingsRepo.settingsFlow.first()
            if (!currentSettings.onboardingCompleted) return@launch

            val snap = sessionState.snapshot.value
            // Do not interrupt active listening, speaking, or thinking; never duplicate in same session
            if (snap.hasGreetedInSession ||
                snap.phase == AssistantPhase.LISTENING ||
                snap.phase == AssistantPhase.SPEAKING ||
                snap.phase == AssistantPhase.THINKING
            ) {
                return@launch
            }

            sessionState.startSession()
            if (!currentSettings.greetingEnabled) return@launch

            val voiceReady = voiceEngine.ttsReady.value ||
                voiceEngine.cartesiaStatus.value is CartesiaStatus.Connected ||
                voiceEngine.cartesiaClient.isConfigured()
            if (!voiceReady) {
                pendingGreetingRetry = true
                return@launch
            }
            triggerGreetingInternal(currentSettings, onComplete = null)
        }
    }

    private fun triggerGreetingInternal(currentSettings: AyraSettings, onComplete: (() -> Unit)?) {
        if (sessionState.snapshot.value.hasGreetedInSession) {
            onComplete?.invoke()
            return
        }
        sessionState.markGreeted()
        pendingGreetingRetry = false
        val greeting = SettingsRepository.buildPersonalizedGreeting(currentSettings)
        scope.launch {
            conversationRepo.addMessage(
                ChatMessageEntity(
                    role = "assistant",
                    text = greeting,
                    languageTag = "bn",
                    actionSummary = "সেশন শুরু"
                )
            )
        }
        if (currentSettings.autoSpeakResponses) {
            speakWithSettings(greeting, currentSettings, onComplete = onComplete)
        } else {
            onComplete?.invoke()
        }
    }

    fun startVoiceSession(greetIfFirstTurn: Boolean = true, preferBackupAi: Boolean = false) {
        lastUserInteractionAtMs = System.currentTimeMillis()
        preferBackupAiForVoiceSession = preferBackupAi
        sessionState.setActiveAiMicPreference(preferBackupAi)
        val currentSettings = settings.value
        if (!permissionManager.isRuntimeGranted(Manifest.permission.RECORD_AUDIO)) {
            voiceConversationLoopActive = false
            sessionState.setVoiceConversationActive(false)
            sessionState.startSession()
            val reason = "ভয়েস কমান্ড শুনতে মাইক্রোফোনের অনুমতি প্রয়োজন।"
            _missingPermissionPrompt.value = MissingPermissionPrompt(
                permission = Manifest.permission.RECORD_AUDIO,
                reason = reason
            )
            sessionState.setError(reason)
            return
        }

        val currentSnap = sessionState.snapshot.value
        if (voiceConversationLoopActive &&
            (currentSnap.phase == AssistantPhase.STARTING || voiceEngine.isCurrentlyListening)
        ) {
            AudioSessionDiagnostics.recordDuplicateSessionPrevented()
            return
        }

        val isNew = sessionState.startSession()
        val snap = sessionState.snapshot.value
        voiceConversationLoopActive = true
        consecutiveVoiceLoopErrors = 0
        sessionState.setStarting("ভয়েস সেশন শুরু হচ্ছে...")
        sessionState.setVoiceConversationActive(true)
        sessionState.setActiveAiMicPreference(preferBackupAi)

        val shouldGreet = greetIfFirstTurn &&
            currentSettings.onboardingCompleted &&
            currentSettings.greetingEnabled &&
            !currentSettings.silentModeEnabled &&
            !snap.hasGreetedInSession &&
            (isNew || snap.phase == AssistantPhase.IDLE)

        if (shouldGreet && currentSettings.autoSpeakResponses) {
            scope.launch {
                if (!voiceEngine.ttsReady.value && !voiceEngine.cartesiaClient.isConfigured()) {
                    withTimeoutOrNull(1500L) {
                        while (!voiceEngine.ttsReady.value && !voiceEngine.cartesiaClient.isConfigured()) {
                            delay(80L)
                        }
                    }
                }
                val latestSettings = settings.value
                val latestSnap = sessionState.snapshot.value
                val voiceReadyNow = voiceEngine.ttsReady.value || voiceEngine.cartesiaClient.isConfigured()
                if (voiceReadyNow && !latestSnap.hasGreetedInSession && !latestSnap.shutdownComplete) {
                    triggerGreetingInternal(latestSettings) {
                        if (voiceConversationLoopActive) {
                            startVoiceListeningLoopTurn(forceRestart = false)
                        }
                    }
                } else {
                    startVoiceListeningLoopTurn(forceRestart = false)
                }
            }
            return
        }

        startVoiceListeningLoopTurn(forceRestart = false)
    }

    private fun startVoiceListeningLoopTurn(forceRestart: Boolean = false) {
        val snap = sessionState.snapshot.value
        if (snap.shutdownComplete || snap.phase == AssistantPhase.SHUTDOWN) return
        if (!permissionManager.isRuntimeGranted(Manifest.permission.RECORD_AUDIO)) return
        voiceEngine.startListening(
            preferredLocaleTag = "bn-BD",
            forceRestart = forceRestart,
            interruptSpeaking = false
        ) { recognizedText, _ ->
            consecutiveVoiceLoopErrors = 0
            sendMessage(recognizedText, fromVoiceTurn = true)
        }
    }

    fun stopVoiceInput() {
        voiceConversationLoopActive = false
        sessionState.setVoiceConversationActive(false)
        voiceEngine.stopListening()
    }

    fun interruptSpeaking() {
        voiceEngine.stopSpeaking()
    }

    fun pauseVoiceSession() {
        voiceConversationLoopActive = false
        sessionState.setVoiceConversationActive(false)
        voiceEngine.stopListening()
        voiceEngine.stopSpeaking()
        activeAutomationJob?.cancel()
        activeAutomationJob = null
        sessionState.updateOperationalFlags(isTaskRunning = false)
        val cpId = activeCheckpointTaskId
        if (!cpId.isNullOrBlank()) {
            scope.launch {
                val paused = taskRecoveryRepo?.markPaused(cpId, "ব্যবহারকারীর বিরতিতে")
                if (paused != null) {
                    _restorableCheckpoint.value = paused
                }
            }
        }
        sessionState.setPaused("বিরতিতে আছে")
        syncAmbientAndWakeWordMonitor(settings.value)
    }

    fun resumeFromPause() {
        val snap = sessionState.snapshot.value
        val cp = _restorableCheckpoint.value
        if (cp != null && (snap.phase == AssistantPhase.PAUSED || cp.status in setOf("PAUSED", "INTERRUPTED"))) {
            resumeRestoredCheckpoint()
            return
        }
        sessionState.startSession()
        sessionState.setIdle(keepSessionActive = true)
        syncAmbientAndWakeWordMonitor(settings.value)
        startVoiceSession(greetIfFirstTurn = false)
    }

    fun dismissRestoredCheckpoint() {
        val cp = _restorableCheckpoint.value ?: return
        _restorableCheckpoint.value = null
        scope.launch {
            taskRecoveryRepo?.markCancelled(cp.taskId)
            _toastBanner.value = "অসমাপ্ত কাজ বাতিল করা হয়েছে।"
        }
    }

    fun resumeRestoredCheckpoint() {
        val cp = _restorableCheckpoint.value
        if (cp == null) {
            scope.launch {
                val latest = taskRecoveryRepo?.getLatestRecoverableSync()
                if (latest == null) {
                    _toastBanner.value = "পুনরায় চালানোর মতো কোনো অসমাপ্ত কাজ নেই।"
                } else {
                    _restorableCheckpoint.value = latest
                    executeRecoveredCheckpoint(latest)
                }
            }
            return
        }
        executeRecoveredCheckpoint(cp)
    }

    private fun executeRecoveredCheckpoint(cp: TaskCheckpointEntity) {
        _restorableCheckpoint.value = null
        activeCheckpointTaskId = cp.taskId
        scope.launch {
            sessionState.startSession()
            sessionState.setExecuting("আগের কাজ চালু হচ্ছে: ${cp.title}")
            taskRecoveryRepo?.upsertCheckpoint(
                cp.copy(status = "RUNNING", updatedAtMs = System.currentTimeMillis())
            )
            // Enforce explicit re-confirmation for sensitive actions recovered after interruption
            val cmd = cp.lastUserCommand.trim().ifBlank { cp.queryOrArgsJson.trim() }
            if (cp.requiresSensitiveConfirm || cp.intentName in setOf("WHATSAPP_MESSAGE", "SEND_SMS", "DIAL_NUMBER", "CALL_CONTACT", "WHATSAPP_CALL")) {
                taskRecoveryRepo?.recordTimelineEvent(
                    ActionExecutionRecord(
                        taskId = cp.taskId,
                        stepLabel = "সংবেদনশীল কাজ পুনরায় নিশ্চিতকরণ প্রয়োজন",
                        currentState = cp.title,
                        expectedResult = "ব্যবহারকারীর অনুমতি নিয়ে সম্পন্ন করা"
                    ).toTimelineEntity("WAITING_USER")
                )
                processTurnExecution(cmd, fromVoiceTurn = false, attachment = null)
                return@launch
            }
            if (cmd.isNotBlank()) {
                processTurnExecution(cmd, fromVoiceTurn = false, attachment = null)
            } else {
                taskRecoveryRepo?.markCompleted(cp.taskId, "পুনরুদ্ধার সম্পন্ন")
                saveAndSpeakAssistantReply(
                    "আগের কাজ \"${cp.title}\" আবার পরীক্ষা করা হয়েছে, তবে এতে চালানোর মতো অতিরিক্ত কমান্ড নেই।",
                    "bn",
                    actionSummary = "পুনরুদ্ধার"
                )
            }
        }
    }

    // --- WhatsApp-Style Voice Message Recording, Preview & Whisper/Gemini STT Pipeline ---
    fun startVoiceMessageRecording() {
        if (!permissionManager.isRuntimeGranted(Manifest.permission.RECORD_AUDIO)) {
            _toastBanner.value = "ভয়েস মেসেজ রেকর্ড করতে মাইক্রোফোন অনুমতি দিন।"
            _missingPermissionPrompt.value = MissingPermissionPrompt(
                permission = Manifest.permission.RECORD_AUDIO,
                reason = "ভয়েস মেসেজ রেকর্ড করতে মাইক্রোফোন অনুমতি প্রয়োজন।"
            )
            return
        }
        voiceConversationLoopActive = false
        sessionState.setVoiceConversationActive(false)
        voiceEngine.stopListening()
        voiceEngine.stopSpeaking()
        scope.launch {
            ambientWakeAudioEngine.pauseForRecognition()
            voiceEngine.voiceRecorderHelper.startVoiceMessageRecording()
        }
    }

    fun pauseVoiceMessageRecording() {
        voiceEngine.voiceRecorderHelper.pauseVoiceMessageRecording()
        syncAmbientAndWakeWordMonitor(settings.value)
    }

    fun resumeVoiceMessageRecording() {
        if (!permissionManager.isRuntimeGranted(Manifest.permission.RECORD_AUDIO)) return
        voiceEngine.stopListening()
        voiceEngine.stopSpeaking()
        scope.launch {
            ambientWakeAudioEngine.pauseForRecognition()
            voiceEngine.voiceRecorderHelper.startVoiceMessageRecording()
        }
    }

    fun stopVoiceMessageRecording() {
        voiceEngine.voiceRecorderHelper.stopVoiceMessageRecording()
        syncAmbientAndWakeWordMonitor(settings.value)
    }

    fun toggleVoiceMessagePreview() {
        voiceEngine.voiceRecorderHelper.toggleVoiceMessagePreview()
    }

    fun cancelVoiceMessageRecording() {
        voiceEngine.voiceRecorderHelper.cancelVoiceMessageRecording(deleteFile = true)
        syncAmbientAndWakeWordMonitor(settings.value)
    }

    fun sendVoiceMessageDraft() {
        val currentDraft = voiceEngine.voiceMessageDraftState.value
        val ready = when (currentDraft) {
            is VoiceMessageDraftState.Ready -> currentDraft
            is VoiceMessageDraftState.Paused -> {
                voiceEngine.voiceRecorderHelper.stopVoiceMessageRecording()
                voiceEngine.voiceMessageDraftState.value as? VoiceMessageDraftState.Ready
            }
            else -> null
        } ?: return

        val wavFile = ready.wavFile
        val durationMs = ready.durationMs
        voiceEngine.voiceRecorderHelper.stopVoiceMessagePreview()
        voiceEngine.voiceRecorderHelper.clearVoiceMessageDraft(deleteFile = false)
        syncAmbientAndWakeWordMonitor(settings.value)

        scope.launch {
            sessionState.startSession()
            sessionState.setTranscribing("ভয়েস মেসেজ লেখা হচ্ছে...")

            val st = settings.value
            val transcriptResult = if (aiEngine.groqClient.isConfigured()) {
                val res = aiEngine.groqClient.transcribeAudioWav(wavFile)
                if (res.isSuccess || !aiEngine.geminiClient.isConfigured()) res
                else aiEngine.geminiClient.transcribeAudioWav(
                    audioFile = wavFile,
                    modelId = st.geminiModelId.ifBlank { "gemini-2.5-flash" }
                )
            } else if (aiEngine.geminiClient.isConfigured()) {
                aiEngine.geminiClient.transcribeAudioWav(
                    audioFile = wavFile,
                    modelId = st.geminiModelId.ifBlank { "gemini-2.5-flash" }
                )
            } else {
                Result.failure(
                    IllegalStateException("অফলাইন ভয়েস মেসেজ ট্রান্সক্রিপশন উপলব্ধ নয় — অনুগ্রহ করে সরাসরি লাইভ মাইক্রোফোন ব্যবহার করো।")
                )
            }

            withContext(Dispatchers.IO) { runCatching { wavFile.delete() } }

            transcriptResult.fold(
                onSuccess = { transcript ->
                    val clean = transcript.trim()
                    if (clean.isBlank()) {
                        sessionState.setError("ভয়েস মেসেজে স্পষ্ট কথা পাওয়া যায়নি")
                        saveAndSpeakAssistantReply(
                            "ভয়েস মেসেজে কোনো স্পষ্ট কথা শনাক্ত করা যায়নি। আবার চেষ্টা করো।",
                            "bn",
                            actionSummary = "STT খালি",
                            isError = true
                        )
                    } else {
                        processTurnExecution(
                            text = clean,
                            fromVoiceTurn = false,
                            attachment = null,
                            transcriptSource = "voice_message",
                            voiceDurationMs = durationMs
                        )
                    }
                },
                onFailure = { err ->
                    val errMsg = err.localizedMessage ?: "ভয়েস মেসেজ ট্রান্সক্রিপশন ব্যর্থ হয়েছে।"
                    sessionState.setError(errMsg)
                    saveAndSpeakAssistantReply(
                        errMsg,
                        "bn",
                        actionSummary = "STT ব্যর্থ",
                        isError = true
                    )
                }
            )
        }
    }

    fun verifyCartesiaConnection() {
        scope.launch {
            if (!apiKeyStore.hasKey(ApiProviderKey.CARTESIA)) {
                _toastBanner.value = "Cartesia API Key সংযুক্ত নেই। Settings → API Connect থেকে কী যুক্ত করুন।"
                return@launch
            }
            val cur = settings.value
            val res = voiceEngine.connectCartesia(
                preferredVoiceId = cur.cartesiaDefaultVoiceId,
                preferredModelId = cur.cartesiaTtsModelId
            )
            res.onSuccess { det ->
                settingsRepo.saveCartesiaConnectionMetadata(
                    voiceId = det.selectedVoice.voiceId,
                    voiceName = det.selectedVoice.name,
                    ttsModelId = det.selectedTtsModelId,
                    availableTtsModels = det.availableTtsModels,
                    connected = true
                )
                _toastBanner.value = "Cartesia সংযুক্ত: ${det.selectedVoice.name} (${det.selectedTtsModelId})"
            }.onFailure { err ->
                _toastBanner.value = err.localizedMessage ?: "Cartesia সংযোগ পরীক্ষা ব্যর্থ হয়েছে।"
            }
        }
    }

    fun previewFemaleVoice() {
        val sample = "হ্যালো! আমি আয়রা। তোমাকে কীভাবে সাহায্য করতে পারি?"
        sessionState.startSession()
        speakWithSettings(sample, settings.value, allowRepeat = true)
    }

    fun previewSpecificCartesiaVoice(voiceId: String, isCustom: Boolean = true) {
        val cleanId = voiceId.trim()
        if (cleanId.isBlank()) return
        val sample = "হ্যালো, এটি আমার বাংলা কণ্ঠের একটি নমুনা। আমি আয়রা।"
        sessionState.startSession()
        voiceEngine.speak(
            text = sample,
            languageTag = "bn",
            preferredVoiceName = settings.value.preferredVoiceName,
            preferredCartesiaVoiceId = cleanId,
            ttsModelId = settings.value.cartesiaTtsModelId,
            isCustomVoiceActive = isCustom,
            speechSpeed = settings.value.voiceSpeed,
            allowRepeat = true,
            preferredTtsProvider = TtsProviderType.CARTESIA
        )
    }

    fun selectCartesiaFemaleVoice(voice: CartesiaVoiceInfo) {
        scope.launch {
            settingsRepo.setCartesiaDefaultVoice(voice.voiceId, voice.name)
            settingsRepo.setUseCustomVoice(false)
            _toastBanner.value = "ডিফল্ট ফিমেল ভয়েস নির্বাচিত হয়েছে: ${voice.name}"
        }
    }

    fun startVoiceCloneRecording() {
        if (!permissionManager.isRuntimeGranted(Manifest.permission.RECORD_AUDIO)) {
            _toastBanner.value = "ভয়েস রেকর্ড করতে মাইক্রোফোন অনুমতি দিন।"
            _missingPermissionPrompt.value = MissingPermissionPrompt(
                permission = Manifest.permission.RECORD_AUDIO,
                reason = "ভয়েস ক্লোন করার জন্য অডিও রেকর্ড করতে মাইক্রোফোন অনুমতি প্রয়োজন।"
            )
            return
        }
        voiceEngine.voiceRecorderHelper.startRecording()
    }

    fun stopVoiceCloneRecording() = voiceEngine.voiceRecorderHelper.stopRecording()

    fun toggleVoiceCloneClipPreview() = voiceEngine.voiceRecorderHelper.togglePreviewPlayback()

    fun importVoiceCloneAudioUri(uri: Uri) {
        scope.launch {
            voiceEngine.voiceRecorderHelper.importAudioFromUri(uri)
        }
    }

    fun cancelVoiceCloneFlow() {
        voiceEngine.voiceRecorderHelper.clearClip()
        _voiceCloneUiState.value = VoiceCloneUiState.Idle
    }

    fun createVoiceCloneFromPreparedClip(voiceName: String) {
        val ready = voiceEngine.voiceCloneClipState.value as? VoiceCloneClipState.Ready
        if (ready == null) {
            _voiceCloneUiState.value = VoiceCloneUiState.Error("প্রথমে ৫-৩০ সেকেন্ডের একটি পরিষ্কার অডিও রেকর্ড বা আপলোড করুন।")
            return
        }
        scope.launch {
            _voiceCloneUiState.value = VoiceCloneUiState.Processing("ভয়েস ক্লোন তৈরি হচ্ছে...")
            val result = voiceEngine.cloneVoice(ready.file, voiceName)
            result.fold(
                onSuccess = { cloned ->
                    _voiceCloneUiState.value = VoiceCloneUiState.Ready(
                        voice = cloned,
                        fromCloning = true,
                        statusText = "ভয়েস ক্লোন সফল হয়েছে: ${cloned.name}"
                    )
                    _toastBanner.value = "ভয়েস ক্লোন সফল হয়েছে! প্রিভিউ শুনে 'Use This Voice' চাপুন।"
                },
                onFailure = { err ->
                    _voiceCloneUiState.value = VoiceCloneUiState.Error(
                        err.localizedMessage ?: "ভয়েস ক্লোন তৈরি করা যায়নি।"
                    )
                }
            )
        }
    }

    fun verifyPrivateVoiceId(voiceId: String) {
        val clean = voiceId.trim()
        if (clean.isBlank()) {
            _voiceCloneUiState.value = VoiceCloneUiState.Error("একটি বৈধ Private Voice ID লিখুন।")
            return
        }
        scope.launch {
            _voiceCloneUiState.value = VoiceCloneUiState.Processing("Private Voice ID যাচাই হচ্ছে...")
            voiceEngine.verifyCustomVoiceId(clean).fold(
                onSuccess = { verified ->
                    _voiceCloneUiState.value = VoiceCloneUiState.Ready(
                        voice = verified,
                        fromCloning = false,
                        statusText = "ভয়েস যাচাই সফল: ${verified.name}"
                    )
                    _toastBanner.value = "ভয়েস যাচাই সফল হয়েছে: ${verified.name}"
                },
                onFailure = { err ->
                    _voiceCloneUiState.value = VoiceCloneUiState.Error(
                        err.localizedMessage ?: "Private Voice ID যাচাই করা যায়নি।"
                    )
                }
            )
        }
    }

    fun saveAndUseCustomVoice(voice: CartesiaVoiceInfo, activateNow: Boolean = true) {
        scope.launch {
            settingsRepo.saveCustomVoice(
                voiceId = voice.voiceId,
                voiceName = voice.name,
                activateImmediately = activateNow
            )
            _toastBanner.value = if (activateNow) {
                "কাস্টম ভয়েস সক্রিয় হয়েছে: ${voice.name}"
            } else {
                "কাস্টম ভয়েস সংরক্ষিত হয়েছে: ${voice.name}"
            }
        }
    }

    fun resetToDefaultFemaleVoice() {
        scope.launch {
            settingsRepo.resetToDefaultVoice()
            _toastBanner.value = "ডিফল্ট ফিমেল ভয়েসে ফিরে আসা হয়েছে।"
        }
    }

    fun startMediaProjectionCapture(resultCode: Int, data: android.content.Intent) {
        ScreenCaptureManager.startCaptureSession(appContext, resultCode, data)
        refreshPermissions()
        _toastBanner.value = "স্ক্রিন পড়া ও অন-ডিভাইস OCR সক্রিয় হয়েছে।"
    }

    fun stopMediaProjectionCapture() {
        ScreenCaptureManager.stopCaptureSession(appContext)
        refreshPermissions()
        _toastBanner.value = "স্ক্রিন ক্যাপচার বন্ধ করা হয়েছে।"
    }

    fun triggerQuickScreenRead(query: String = "এই স্ক্রিনে কী কী লেখা আছে সংক্ষেপে পড়ো") {
        if (_isThinking.value) return
        scope.launch {
            sessionState.startSession()
            sessionState.setExecuting("স্ক্রিন দেখা হচ্ছে...")
            handleScreenUnderstanding(query)
        }
    }

    fun updateVoiceSpeed(speed: Float) {
        scope.launch {
            settingsRepo.setVoiceSpeed(speed)
        }
    }

    fun openDeveloperWhatsApp() {
        val outcome = actionEngine.openDeveloperWhatsApp(AyraIdentityHelper.DEVELOPER_WHATSAPP_E164)
        if (outcome is ActionOutcome.Failed) {
            _toastBanner.value = outcome.reason
        }
    }

    fun setCloudSyncEnabled(enabled: Boolean) {
        scope.launch {
            settingsRepo.setCloudSyncEnabled(enabled)
            if (enabled) {
                reconnectBackend(settings.value.realtimeDbUrl)
            } else {
                firebaseManager.disableCloudSync()
            }
        }
    }

    fun reconnectBackend(customUrl: String? = null) {
        scope.launch {
            settingsRepo.setCloudSyncEnabled(true)
            val urlToUse = customUrl ?: settings.value.realtimeDbUrl
            val connected = firebaseManager.initializeAndConnect(urlToUse)
            if (connected) {
                syncAllFirebaseDataNow()
            }
        }
    }

    suspend fun syncAllFirebaseDataNow() {
        firebaseManager.syncDeviceInfo(actionEngine.readDeviceInfo())
        memoryEngine.syncFromCloud()
        conversationRepo.syncWithCloud()
        taskRecoveryRepo?.syncFromCloud()
        firebaseManager.syncSettings(settingsRepo.settingsFlow.first())
        applyRemoteSettingsFromFirebase()
    }

    suspend fun pullRemoteFirebaseDataNow() {
        memoryEngine.pullAndMergeFromCloud()
        conversationRepo.pullAndMergeFromCloud()
        taskRecoveryRepo?.pullAndMergeFromCloud()
        applyRemoteSettingsFromFirebase()
    }

    private suspend fun applyRemoteSettingsFromFirebase() {
        val map = firebaseManager.fetchRemoteSettingsMap()
        if (map.isEmpty()) return
        settingsRepo.applyRemoteSettingsPatch(
            userPreferredName = map["userPreferredName"] as? String,
            responseStyleName = map["responseStyle"] as? String,
            autoSpeak = map["autoSpeakResponses"] as? Boolean,
            primaryProviderName = map["primaryAiProvider"] as? String,
            fallbackProviderName = map["fallbackAiProvider"] as? String,
            geminiModelId = (map["geminiModelId"] ?: map["selectedModel"]) as? String,
            groqModelId = (map["groqModelId"] ?: map["grokModelId"]) as? String,
            optionalModelId = map["optionalModelId"] as? String,
            optionalProviderName = map["optionalProviderName"] as? String,
            openRouterModelId = map["openRouterModelId"] as? String,
            openRouterSecondaryModelId = map["openRouterSecondaryModelId"] as? String,
            openRouterBackupModelId = map["openRouterBackupModelId"] as? String,
            ttsProviderName = map["ttsProviderType"] as? String,
            interruptPolicyName = map["interruptPolicy"] as? String,
            lowEndModeName = map["lowEndModeOption"] as? String
        )
    }

    fun attachImageUri(uri: Uri) {
        val meta = resolveFileMetadata(uri)
        lastSelectedMediaUri = uri
        lastSelectedMediaIsVideo = false
        _lastPickedFileMeta.value = meta
        _pendingAttachment.value = PendingAttachment(
            uri = uri,
            displayName = meta.displayName,
            isImage = true,
            sizeBytes = meta.sizeBytes,
            mimeType = meta.mimeType
        )
    }

    fun clearPendingMediaRequest() {
        _pendingMediaRequest.value = null
    }

    fun requestDeleteLastPickedFile() {
        val uri = lastSelectedMediaUri
        if (uri == null) {
            _pendingMediaRequest.value = PendingMediaRequest.PickPhoto("delete_target")
            return
        }
        scope.launch {
            val outcome = actionEngine.prepareMediaDelete(
                mediaUri = uri,
                displayName = resolveDisplayName(uri),
                isVideo = lastSelectedMediaIsVideo
            )
            handleActionOutcome(outcome)
        }
    }

    fun onPickedMediaFromGallery(uri: Uri, isVideo: Boolean, pickIntentQuery: String = "") {
        val meta = resolveFileMetadata(uri)
        lastSelectedMediaUri = uri
        lastSelectedMediaIsVideo = isVideo
        _lastPickedFileMeta.value = meta
        val name = meta.displayName
        val detailLabel = meta.formattedSummaryBn()
        if (!isVideo && pickIntentQuery != "delete_target") {
            _pendingAttachment.value = PendingAttachment(
                uri = uri,
                displayName = name,
                isImage = true,
                sizeBytes = meta.sizeBytes,
                mimeType = meta.mimeType
            )
            scope.launch {
                saveAndSpeakAssistantReply(
                    "ছবি নির্বাচন করা হয়েছে: $detailLabel। এখন ছবিটি সম্পর্কে জানতে চাও বা 'এই ছবিটি Delete করো' বলো।",
                    "bn",
                    actionSummary = "ছবি নির্বাচিত"
                )
            }
        } else if (pickIntentQuery == "delete_target") {
            scope.launch {
                val prep = actionEngine.prepareMediaDelete(uri, name, isVideo)
                handleActionOutcome(prep)
            }
        } else {
            scope.launch {
                saveAndSpeakAssistantReply(
                    "ভিডিও নির্বাচন করা হয়েছে: $detailLabel। ডিলিট করতে চাইলে বলো 'এই ভিডিওটি Delete করো'।",
                    "bn",
                    actionSummary = "ভিডিও নির্বাচিত"
                )
            }
        }
    }

    fun onSystemMediaDeleteCompleted(deleted: Boolean, displayName: String) {
        scope.launch {
            if (deleted) {
                lastSelectedMediaUri = null
                _lastPickedFileMeta.value = null
                saveAndSpeakAssistantReply(
                    "\"$displayName\" স্থায়ীভাবে মুছে ফেলা হয়েছে।",
                    "bn",
                    actionSummary = "মিডিয়া ডিলিট",
                    showSuccessPulse = true
                )
            } else {
                saveAndSpeakAssistantReply(
                    "\"$displayName\" ডিলিট করা বাতিল রাখা হয়েছে।",
                    "bn",
                    actionSummary = "ডিলিট বাতিল"
                )
            }
        }
    }

    fun attachDocumentUri(uri: Uri) {
        scope.launch {
            val meta = resolveFileMetadata(uri)
            lastSelectedMediaUri = uri
            lastSelectedMediaIsVideo = false
            _lastPickedFileMeta.value = meta
            val name = meta.displayName
            val text = withContext(Dispatchers.IO) {
                runCatching {
                    appContext.contentResolver.openInputStream(uri)?.bufferedReader()?.use { reader ->
                        val chars = CharArray(12_000)
                        val count = reader.read(chars)
                        if (count > 0) String(chars, 0, count) else ""
                    }
                }.getOrNull().orEmpty()
            }
            if (text.isBlank()) {
                _toastBanner.value = "\"${meta.formattedSummaryBn()}\" ফাইল থেকে পাঠযোগ্য লেখা পাওয়া যায়নি। .txt, .md বা .json ফাইল ব্যবহার করো।"
            } else {
                _pendingAttachment.value = PendingAttachment(
                    uri = uri,
                    displayName = name,
                    isImage = false,
                    textSnippet = text,
                    sizeBytes = meta.sizeBytes,
                    mimeType = meta.mimeType
                )
            }
        }
    }

    fun clearAttachment() {
        _pendingAttachment.value = null
    }

    private fun clearCommandQueue() {
        commandQueue.clear()
        sessionState.updateQueueStatus(0, "")
    }

    private fun drainCommandQueueIfReady() {
        val snap = sessionState.snapshot.value
        if (snap.shutdownComplete || snap.phase in setOf(AssistantPhase.SHUTDOWN, AssistantPhase.SLEEPING)) {
            clearCommandQueue()
            return
        }
        if (_isThinking.value || voiceEngine.isCurrentlySpeaking) return
        val next = if (commandQueue.isNotEmpty()) commandQueue.removeFirst() else return
        sessionState.updateQueueStatus(commandQueue.size, commandQueue.firstOrNull()?.text.orEmpty())
        processTurnExecution(next.text, next.fromVoiceTurn, next.attachment)
    }

    fun sendMessage(rawInput: String, fromVoiceTurn: Boolean = false) {
        val now = System.currentTimeMillis()
        lastUserInteractionAtMs = now
        val text = rawInput.trim()
        val attachment = _pendingAttachment.value
        if (text.isBlank() && attachment == null) return

        val stillOrRecentTts = voiceEngine.isCurrentlySpeaking ||
            (now - voiceEngine.lastTtsFinishedAtMs) < 600L
        if (fromVoiceTurn &&
            attachment == null &&
            stillOrRecentTts &&
            VoiceEngine.isLikelyOwnTtsEcho(text, voiceEngine.activeTtsSpokenText)
        ) {
            return
        }

        // Guard against duplicate immediate voice triggers
        if (fromVoiceTurn &&
            attachment == null &&
            text.equals(lastProcessedCommandText, ignoreCase = true) &&
            (now - lastProcessedCommandAtMs) < 1000L
        ) {
            return
        }

        val currentPolicy = settings.value.interruptPolicy
        val wantsInterrupt = attachment == null && (
            VoiceEngine.isExplicitInterruptPhrase(text) ||
                ((voiceEngine.isCurrentlySpeaking || _isThinking.value) &&
                    VoiceEngine.shouldInterruptSpeaking(text, currentPolicy))
            )

        // Smart Full-Duplex Barge-In: immediately cancel active HTTP stream + stop TTS
        if (wantsInterrupt) {
            sessionState.setUserInterrupting("নতুন কথায় থামানো হয়েছে")
            activeAiTurnJob?.cancel()
            activeAiTurnJob = null
            _isThinking.value = false
            _streamingText.value = null
            voiceEngine.stopSpeaking()
            clearCommandQueue()
            if (VoiceEngine.isExplicitInterruptPhrase(text)) {
                _toastBanner.value = "কথা বলা থামানো হয়েছে"
                sessionState.setInterrupted("কথা বলা থামানো হয়েছে")
                if (fromVoiceTurn || voiceConversationLoopActive) {
                    startVoiceListeningLoopTurn(forceRestart = true)
                } else {
                    sessionState.setIdle()
                }
                return
            }
            // Fall through immediately to execute the new interrupting prompt with preserved conversation history
        } else if (_isThinking.value || voiceEngine.isCurrentlySpeaking) {
            // Queue commands when user didn't interrupt (e.g., Explicit-stop policy)
            val isDup = commandQueue.lastOrNull()?.text?.equals(text, ignoreCase = true) == true
            if (!isDup && commandQueue.size < 5) {
                if (attachment != null) {
                    _pendingAttachment.value = null
                }
                commandQueue.addLast(QueuedCommand(text = text, fromVoiceTurn = fromVoiceTurn, attachment = attachment))
                sessionState.updateQueueStatus(commandQueue.size, commandQueue.firstOrNull()?.text.orEmpty())
                _toastBanner.value = "নির্দেশ অপেক্ষমাণ (${commandQueue.size}টি) — বর্তমান কাজ শেষ হলে চলবে"
            }
            return
        }

        _pendingAttachment.value = null
        lastProcessedCommandText = text
        lastProcessedCommandAtMs = now
        processTurnExecution(
            text = text,
            fromVoiceTurn = fromVoiceTurn,
            attachment = attachment,
            transcriptSource = if (fromVoiceTurn) "voice_live" else "text",
            voiceDurationMs = 0L
        )
    }

    private fun processTurnExecution(
        text: String,
        fromVoiceTurn: Boolean,
        attachment: PendingAttachment?,
        transcriptSource: String = if (fromVoiceTurn) "voice_live" else "text",
        voiceDurationMs: Long = 0L
    ) {
        if (fromVoiceTurn) {
            voiceConversationLoopActive = true
            sessionState.setVoiceConversationActive(true)
        }

        sessionState.startSession()
        _lastBrowserSearchUrl.value = null
        _missingPermissionPrompt.value = null
        _pendingDisambiguation.value = null

        val turnTaskId = UUID.randomUUID().toString()
        val currentSettings = settings.value
        val resolvedCommand = resolveFollowUpCommand(text)
        val effectiveText = when {
            resolvedCommand.isNotBlank() -> resolvedCommand
            attachment?.isImage == true -> "এই ছবিটি বিশ্লেষণ করে বাংলায় সংক্ষেপে বলো।"
            else -> "এই ডকুমেন্টটি সংক্ষেপে বাংলায় বুঝিয়ে দাও: ${attachment?.displayName.orEmpty()}"
        }
        val turnActionId = aiEngine.arbitrationController.createActionId()
        val preferBackup = preferBackupAiForVoiceSession || sessionState.snapshot.value.activeBackupMicSelected

        val detectedInputLang = VoiceEngine.detectLanguage(effectiveText)
        val inputLangTag = when (detectedInputLang) {
            DetectedLanguage.BENGALI -> "bn"
            DetectedLanguage.BANGLISH -> "banglish"
            DetectedLanguage.ENGLISH -> "en"
        }

        activeAiTurnJob?.cancel()
        activeAiTurnJob = scope.launch {
            conversationRepo.addMessage(
                ChatMessageEntity(
                    role = "user",
                    text = if (attachment != null && !attachment.isImage) {
                        "$effectiveText\n\n[সংযুক্ত ফাইল: ${attachment.displayName}]"
                    } else {
                        effectiveText
                    },
                    languageTag = inputLangTag,
                    attachmentUri = if (attachment?.isImage == true) attachment.uri.toString() else null,
                    voiceDurationMs = voiceDurationMs,
                    transcriptSource = transcriptSource,
                    timelineTaskId = turnTaskId
                )
            )

            // 1. Deterministic AYRA Identity & Developer Shahin rules (works offline & online)
            if (attachment == null) {
                when (val identity = AyraIdentityHelper.matchIdentityOrDeveloperQuery(effectiveText)) {
                    is IdentityResolution.ReplyOnly -> {
                        saveAndSpeakAssistantReply(
                            reply = identity.reply,
                            languageTag = "bn",
                            actionSummary = "AYRA পরিচয়",
                            showSuccessPulse = true
                        )
                        return@launch
                    }
                    is IdentityResolution.ContactDeveloperWhatsApp -> {
                        val waRes = actionEngine.openDeveloperWhatsApp(identity.whatsappNumber)
                        when (waRes) {
                            is ActionOutcome.Executed ->
                                saveAndSpeakAssistantReply(waRes.message, "bn", actionSummary = "ডেভেলপার হোয়াটসঅ্যাপ", showSuccessPulse = true)
                            is ActionOutcome.Failed -> {
                                sessionState.setError(waRes.reason)
                                saveAndSpeakAssistantReply(waRes.reason, "bn", isError = true)
                            }
                            else -> Unit
                        }
                        return@launch
                    }
                    null -> Unit
                }
            }

            _isThinking.value = true
            _streamingText.value = null
            sessionState.setThinking("চিন্তা করছি...")

            try {
                if (attachment != null) {
                    handleAttachmentTurn(effectiveText, attachment)
                    return@launch
                }

                val online = firebaseManager.refreshInternetState()
                if (!online) {
                    val offlinePlan = actionEngine.tryOfflineCommand(effectiveText, isBengali = true)
                    if (offlinePlan != null) {
                        executeTurnPlan(offlinePlan, actionId = turnActionId)
                    } else {
                        val offlineReply = "তুমি এখন অফলাইনে আছো। ক্লাউড AI উত্তরের জন্য ইন্টারনেট প্রয়োজন, তবে ফোনের অ্যাপ খোলা, ডিভাইস তথ্য, নোট ও রিমাইন্ডার অফলাইনেই চলবে।"
                        saveAndSpeakAssistantReply(offlineReply, "bn", isError = false)
                    }
                    return@launch
                }

                val history = conversationRepo.getRecentHistoryForContext(12)
                val topMemories = memoryEngine.getTopMemories(12)

                // Fast low-latency path: deterministic offline commands run immediately without AI roundtrip
                val instantLocalPlan = actionEngine.tryOfflineCommand(effectiveText, isBengali = true)
                if (instantLocalPlan != null) {
                    executeTurnPlan(instantLocalPlan, actionId = turnActionId)
                    return@launch
                }

                // Low-latency dual-AI arbitrated conversational streaming path (sentence-by-sentence TTS)
                if (AIEngine.looksLikePureConversationalChat(effectiveText)) {
                    when (val streamOutcome = runStreamingConversationalChat(
                        effectiveText = effectiveText,
                        history = history,
                        topMemories = topMemories,
                        currentSettings = currentSettings,
                        preferBackupAi = preferBackup,
                        actionId = turnActionId
                    )) {
                        StreamingChatResult.Success -> {
                            firebaseManager.reportAiResult(success = true)
                            // Fix C1: Clear _isThinking & _streamingText BEFORE maybeResumeVoiceLoopAfterReply()!
                            _isThinking.value = false
                            _streamingText.value = null
                            if (commandQueue.isNotEmpty()) {
                                drainCommandQueueIfReady()
                            } else {
                                maybeResumeVoiceLoopAfterReply(isError = false)
                            }
                            return@launch
                        }
                        is StreamingChatResult.PartialFailure -> {
                            // Never re-run processTurn if partial text/speech already emitted to user!
                            systemHealthMonitor?.recordError("AIStream", streamOutcome.message)
                            firebaseManager.reportAiResult(success = false, errorMessage = streamOutcome.message)
                            sessionState.setError(streamOutcome.message)
                            saveAndSpeakAssistantReply(streamOutcome.message, "bn", isError = true)
                            return@launch
                        }
                        StreamingChatResult.PreStreamFailure -> {
                            // Safe to attempt structured turn planning fallback if nothing was streamed
                        }
                    }
                }

                val arbitrated = aiEngine.processTurnArbitrated(
                    userText = effectiveText,
                    history = history,
                    memories = topMemories,
                    settings = currentSettings,
                    preferBackupAi = preferBackup,
                    actionId = turnActionId
                )
                when (val outcome = arbitrated.outcome) {
                    is AiTurnOutcome.PlanSuccess -> {
                        firebaseManager.reportAiResult(success = true)
                        executeTurnPlan(
                            plan = outcome.plan,
                            actionId = arbitrated.actionId,
                            respondingRole = arbitrated.respondingRole
                        )
                    }
                    is AiTurnOutcome.Error -> {
                        systemHealthMonitor?.recordError("AIEngine", outcome.message)
                        firebaseManager.reportAiResult(success = false, errorMessage = outcome.message)
                        sessionState.setError(outcome.message)
                        saveAndSpeakAssistantReply(
                            outcome.message,
                            "bn",
                            isError = true,
                            respondingRole = arbitrated.respondingRole
                        )
                    }
                }
            } catch (ce: CancellationException) {
                _isThinking.value = false
                _streamingText.value = null
                throw ce
            } catch (e: Exception) {
                val safeErr = SecretRedactor.sanitize(
                    e.localizedMessage ?: "অপ্রত্যাশিত ত্রুটি হয়েছে। আবার চেষ্টা করো।",
                    *apiKeyStore.allSavedKeyValues().toTypedArray()
                )
                systemHealthMonitor?.recordError("AssistantCoordinator", safeErr)
                sessionState.setError(safeErr)
                saveAndSpeakAssistantReply(safeErr, "bn", isError = true)
            } finally {
                _isThinking.value = false
                _streamingText.value = null
                if (!voiceEngine.isCurrentlySpeaking && commandQueue.isNotEmpty()) {
                    drainCommandQueueIfReady()
                }
            }
        }
    }

    private fun resolveFollowUpCommand(raw: String): String {
        val clean = raw.trim()
        val lower = clean.lowercase()
        if (clean.isBlank()) return clean
        val isOrdinalOnly = (ActionEngine.parseBengaliOrEnglishOrdinal(clean) != null) &&
            !lower.contains("youtube") && !lower.contains("ইউটিউব") &&
            !lower.contains("whatsapp") && !lower.contains("হোয়াটস") && !lower.contains("হোয়াটস")
        if (isOrdinalOnly && lastContextApp.isNotBlank()) {
            val ord = ActionEngine.parseBengaliOrEnglishOrdinal(clean) ?: 1
            return when (lastContextApp) {
                "youtube" -> "YouTube-এ ${lastContextQuery.ifBlank { "ভিডিও" }} সার্চ করে $ord নম্বর ভিডিওটা চালাও"
                "whatsapp" -> "WhatsApp-এ $ord নম্বর কন্টাক্ট খোলো"
                else -> clean
            }
        }
        if ((lower == "ওটা চালাও" || lower == "এটা চালাও" || lower == "play that" || lower == "ওটা ওপেন করো") &&
            lastContextQuery.isNotBlank() && lastContextApp == "youtube"
        ) {
            return "YouTube-এ $lastContextQuery সার্চ করে ১ নম্বর ভিডিওটা চালাও"
        }
        return clean
    }

    private sealed interface StreamingChatResult {
        data object Success : StreamingChatResult
        data object PreStreamFailure : StreamingChatResult
        data class PartialFailure(val message: String) : StreamingChatResult
    }

    private suspend fun runStreamingConversationalChat(
        effectiveText: String,
        history: List<ChatMessageEntity>,
        topMemories: List<MemoryEntity>,
        currentSettings: AyraSettings,
        preferBackupAi: Boolean = false,
        actionId: String = aiEngine.arbitrationController.createActionId()
    ): StreamingChatResult {
        val speakStreamed = currentSettings.autoSpeakResponses && !currentSettings.silentModeEnabled
        val targetRole = if (preferBackupAi && aiEngine.isBackupOpenRouterReady(currentSettings)) {
            RespondingAiRole.BACKUP
        } else {
            RespondingAiRole.PRIMARY
        }
        return aiEngine.arbitrationController.withSpeakerLock(targetRole) {
            if (speakStreamed) {
                voiceEngine.beginStreamingSpeechSession(
                    languageTag = "bn",
                    preferredVoiceName = currentSettings.preferredVoiceName,
                    preferredCartesiaVoiceId = currentSettings.effectiveCartesiaVoiceId(),
                    ttsModelId = currentSettings.cartesiaTtsModelId,
                    isCustomVoiceActive = currentSettings.isCustomVoiceActive,
                    speechSpeed = currentSettings.voiceSpeed,
                    preferredTtsProvider = currentSettings.ttsProviderType,
                    preferredElevenLabsVoiceId = currentSettings.elevenLabsVoiceId,
                    elevenLabsModelId = currentSettings.elevenLabsModelId,
                    onCartesiaDefaultResolved = { chosen ->
                        scope.launch {
                            settingsRepo.setCartesiaDefaultVoice(chosen.voiceId, chosen.name)
                        }
                    }
                )
            }

            val arbitrated = aiEngine.streamConversationalReplyArbitrated(
                userText = effectiveText,
                history = history,
                memories = topMemories,
                settings = currentSettings,
                preferBackupAi = preferBackupAi,
                actionId = actionId,
                onPartialDisplay = { partial -> _streamingText.value = partial },
                onSentenceReady = { sentence ->
                    if (speakStreamed) {
                        voiceEngine.enqueueStreamingSentence(sentence)
                    }
                }
            )

            arbitrated.result.fold(
                onSuccess = { (rawFinalReply, provider) ->
                    val finalReply = AIEngine.sanitizeAssistantReplyText(rawFinalReply, effectiveText)
                    if (speakStreamed) {
                        voiceEngine.finishStreamingSpeechSession()
                    }
                    sessionState.setAiResponse(finalReply, arbitrated.respondingRole)
                    conversationRepo.addMessage(
                        ChatMessageEntity(
                            role = "assistant",
                            text = finalReply,
                            languageTag = "bn",
                            actionSummary = "${arbitrated.respondingRole.badgeText} (${provider.label})"
                        )
                    )
                    sessionState.setIdle()
                    StreamingChatResult.Success
                },
                onFailure = { err ->
                    if (speakStreamed) {
                        voiceEngine.stopSpeaking()
                    }
                    if (err is AlreadyStreamedException) {
                        StreamingChatResult.PartialFailure(
                            err.localizedMessage ?: "স্ট্রিম উত্তর সম্পূর্ণ হওয়ার আগেই সংযোগ বিচ্ছিন্ন হয়েছে।"
                        )
                    } else {
                        StreamingChatResult.PreStreamFailure
                    }
                }
            )
        }
    }

    private suspend fun handleAttachmentTurn(
        prompt: String,
        attachment: PendingAttachment
    ) {
        if (!firebaseManager.refreshInternetState()) {
            sessionState.setError("অফলাইন")
            saveAndSpeakAssistantReply(
                "তুমি এখন অফলাইনে আছো। ছবি বা ডকুমেন্ট বিশ্লেষণ করতে ইন্টারনেট সংযোগ প্রয়োজন।",
                "bn",
                isError = true
            )
            return
        }

        val bitmap: Bitmap? = if (attachment.isImage) {
            withContext(Dispatchers.IO) { decodeBitmapFromUri(attachment.uri) }
        } else {
            null
        }

        if (attachment.isImage && bitmap == null) {
            sessionState.setError("ছবি লোড ব্যর্থ")
            saveAndSpeakAssistantReply(
                "নির্বাচিত ছবিটি লোড করা যায়নি (${attachment.displayName})।",
                "bn",
                isError = true
            )
            return
        }

        val fullPrompt = if (!attachment.isImage && !attachment.textSnippet.isNullOrBlank()) {
            "$prompt\n\n--- Document (${attachment.displayName}) ---\n${attachment.textSnippet}"
        } else {
            prompt
        }

        val history = conversationRepo.getRecentHistoryForContext(8)
        val topMemories = memoryEngine.getTopMemories(8)
        val result = aiEngine.streamMultimodalOrTextAnalysis(
            promptText = fullPrompt,
            bitmap = bitmap,
            history = history,
            memories = topMemories,
            settings = settings.value,
            onChunk = { partial -> _streamingText.value = partial }
        )

        _streamingText.value = null
        result.fold(
            onSuccess = { reply ->
                firebaseManager.reportAiResult(success = true)
                saveAndSpeakAssistantReply(reply, "bn", showSuccessPulse = true)
            },
            onFailure = { err ->
                val msg = err.localizedMessage ?: "ফাইল বিশ্লেষণ করা যায়নি।"
                firebaseManager.reportAiResult(success = false, errorMessage = msg)
                sessionState.setError(msg)
                saveAndSpeakAssistantReply(msg, "bn", isError = true)
            }
        )
    }

    private suspend fun executeTurnPlan(
        plan: AyraTurnPlan,
        actionId: String = aiEngine.arbitrationController.createActionId(),
        respondingRole: RespondingAiRole = aiDiagnostics.value.activeRespondingAiRole
    ) {
        if (plan.intent != AyraIntentType.CHAT && !aiEngine.arbitrationController.tryAcquireActionId(actionId)) {
            Log.w(TAG, "Duplicate actionId=$actionId suppressed for intent=${plan.intent}")
            return
        }
        var actionSummary: String? = null
        var finalReply = plan.replyText
        var showSuccess = false

        if (plan.needsClarification) {
            saveAndSpeakAssistantReply(finalReply, "bn", respondingRole = respondingRole)
            return
        }

        val preferredUser = settings.value.userPreferredName.trim().ifBlank { "শাহী" }
        sessionState.setExecuting("কাজ চলছে...")

        when (plan.intent) {
            AyraIntentType.CHAT -> Unit

            AyraIntentType.OPEN_APP -> {
                val target = plan.targetAppOrContact.ifBlank { plan.urlOrQuery }
                when (val match = actionEngine.resolveLaunchableAppCandidate(target)) {
                    is ActionEngine.AppLaunchResolution.Matched -> {
                        lastContextApp = target.lowercase()
                        // Execute Android launch intent immediately without waiting for TTS synthesis/playback
                        val outcome = actionEngine.launchAppByName(target)
                        maybeAutoActivateFloatingOrb("${match.appLabel} খোলা হয়েছে")
                        when (outcome) {
                            is ActionOutcome.Executed -> {
                                actionSummary = outcome.message
                                finalReply = outcome.message
                                showSuccess = true
                            }
                            is ActionOutcome.Failed -> {
                                actionSummary = outcome.reason
                                finalReply = outcome.reason
                                sessionState.setError(outcome.reason)
                            }
                            else -> Unit
                        }
                    }
                    is ActionEngine.AppLaunchResolution.Ambiguous -> {
                        val names = match.candidates.joinToString(" নাকি ") { it.first }
                        actionSummary = "অ্যাপ নিশ্চিত করুন"
                        finalReply = "আমি একাধিক অ্যাপ পেয়েছি: $names — কোনটি খুলতে চাও?"
                    }
                    is ActionEngine.AppLaunchResolution.NotFound -> {
                        actionSummary = "অ্যাপ পাওয়া যায়নি"
                        finalReply = "তোমার ফোনে \"$target\" নামের কোনো অ্যাপ খুঁজে পাওয়া যায়নি।"
                        sessionState.setError(finalReply)
                    }
                }
            }

            AyraIntentType.OPEN_YOUTUBE -> {
                val ordinalIdx = ActionEngine.parseBengaliOrEnglishOrdinal(
                    plan.screenTargetText.ifBlank { plan.replyText }
                )
                lastContextApp = "youtube"
                if (plan.urlOrQuery.isNotBlank()) lastContextQuery = plan.urlOrQuery
                lastContextOrdinal = ordinalIdx
                val cpTaskId = activeCheckpointTaskId ?: UUID.randomUUID().toString()
                activeCheckpointTaskId = cpTaskId
                taskRecoveryRepo?.upsertCheckpoint(
                    TaskCheckpointEntity(
                        taskId = cpTaskId,
                        title = if (plan.urlOrQuery.isNotBlank()) "YouTube: ${plan.urlOrQuery}" else "YouTube চালানো",
                        intentName = plan.intent.name,
                        targetPackage = "com.google.android.youtube",
                        queryOrArgsJson = plan.urlOrQuery,
                        totalSteps = if (ordinalIdx != null) 2 else 1,
                        currentStepLabel = "ইউটিউব চালু হচ্ছে",
                        lastUserCommand = plan.urlOrQuery.ifBlank { plan.screenTargetText },
                        status = "RUNNING"
                    )
                )
                // Execute YouTube action immediately; short voice response follows concurrently
                val outcome = actionEngine.openYouTube(plan.urlOrQuery, ordinalIndex = ordinalIdx)
                maybeAutoActivateFloatingOrb("YouTube খোলা হয়েছে")
                when (outcome) {
                    is ActionOutcome.Executed -> {
                        actionSummary = outcome.message
                        finalReply = outcome.message
                        showSuccess = true
                        taskRecoveryRepo?.markCompleted(cpTaskId, outcome.message)
                        taskRecoveryRepo?.recordTimelineEvent(
                            ActionExecutionRecord(
                                taskId = cpTaskId,
                                stepLabel = if (ordinalIdx != null) "ইউটিউব #${ordinalIdx} ভিডিও প্লে" else "ইউটিউব চালানো",
                                currentState = "com.google.android.youtube",
                                actualResult = outcome.message,
                                verifiedOnScreen = true
                            ).toTimelineEntity("SUCCESS")
                        )
                    }
                    is ActionOutcome.Failed -> {
                        actionSummary = outcome.reason
                        finalReply = outcome.reason
                        sessionState.setError(outcome.reason)
                        taskRecoveryRepo?.markPaused(cpTaskId, outcome.reason)
                        taskRecoveryRepo?.recordTimelineEvent(
                            ActionExecutionRecord(
                                taskId = cpTaskId,
                                stepLabel = "ইউটিউব চালানো",
                                error = outcome.reason
                            ).toTimelineEntity("FAILED")
                        )
                    }
                    else -> Unit
                }
                activeCheckpointTaskId = null
            }

            AyraIntentType.OPEN_BROWSER, AyraIntentType.OPEN_URL -> {
                maybeAutoActivateFloatingOrb("ব্রাউজার খোলা হয়েছে")
                when (val outcome = actionEngine.openBrowser(plan.urlOrQuery)) {
                    is ActionOutcome.Executed -> {
                        actionSummary = outcome.message
                        finalReply = outcome.message
                        showSuccess = true
                    }
                    is ActionOutcome.Failed -> {
                        actionSummary = outcome.reason
                        finalReply = outcome.reason
                        sessionState.setError(outcome.reason)
                    }
                    else -> Unit
                }
            }

            AyraIntentType.OPEN_SETTINGS -> {
                maybeAutoActivateFloatingOrb("সেটিংস খোলা হয়েছে")
                when (val outcome = actionEngine.openSettings(plan.targetAppOrContact)) {
                    is ActionOutcome.Executed -> {
                        actionSummary = outcome.message
                        finalReply = outcome.message
                        showSuccess = true
                    }
                    is ActionOutcome.Failed -> {
                        actionSummary = outcome.reason
                        finalReply = outcome.reason
                        sessionState.setError(outcome.reason)
                    }
                    else -> Unit
                }
            }

            AyraIntentType.OPEN_CAMERA -> {
                maybeAutoActivateFloatingOrb("ক্যামেরা খোলা হয়েছে")
                when (val outcome = actionEngine.openCamera()) {
                    is ActionOutcome.Executed -> {
                        actionSummary = outcome.message
                        finalReply = outcome.message
                        showSuccess = true
                    }
                    is ActionOutcome.Failed -> {
                        actionSummary = outcome.reason
                        finalReply = outcome.reason
                        sessionState.setError(outcome.reason)
                    }
                    else -> Unit
                }
            }

            AyraIntentType.DIAL_NUMBER, AyraIntentType.CALL_CONTACT -> {
                handleActionOutcome(
                    actionEngine.prepareCall(
                        contactOrNumber = plan.targetAppOrContact,
                        explicitNumber = plan.phoneNumber,
                        allowDirectInitiateIfGranted = true
                    )
                )
                return
            }

            AyraIntentType.ANSWER_CALL -> {
                when (val ans = callControlManager.answerIncomingCall()) {
                    is IncomingCallActionResult.Answered -> {
                        actionSummary = "কল রিসিভ"
                        finalReply = ans.message
                        showSuccess = true
                    }
                    is IncomingCallActionResult.MissingPermission -> {
                        _missingPermissionPrompt.value = MissingPermissionPrompt(ans.permission, ans.reason)
                        sessionState.setError(ans.reason)
                        saveAndSpeakAssistantReply(ans.reason, "bn", actionSummary = "অনুমতি প্রয়োজন", isError = true)
                        return
                    }
                    is IncomingCallActionResult.Failed -> {
                        actionSummary = "কল রিসিভ ব্যর্থ"
                        finalReply = ans.reason
                        sessionState.setError(ans.reason)
                    }
                }
            }

            AyraIntentType.CALL_ANSWER_AND_MESSAGE -> {
                val ans = callControlManager.answerIncomingCall()
                val capNote = callControlManager.probeCapabilities().cellularAiAudioLimitationReason
                finalReply = when (ans) {
                    is IncomingCallActionResult.Answered ->
                        "${ans.message} তবে $capNote"
                    is IncomingCallActionResult.MissingPermission -> {
                        _missingPermissionPrompt.value = MissingPermissionPrompt(ans.permission, ans.reason)
                        "${ans.reason} এছাড়াও $capNote"
                    }
                    is IncomingCallActionResult.Failed ->
                        "${ans.reason} $capNote"
                }
                actionSummary = "কল নিয়ন্ত্রণ তথ্য"
            }

            AyraIntentType.SEND_SMS -> {
                handleActionOutcome(actionEngine.prepareSms(plan.targetAppOrContact, plan.phoneNumber, plan.messageBody))
                return
            }

            AyraIntentType.WHATSAPP_MESSAGE -> {
                val trusted = settings.value.trustedWhatsAppSend
                val outcome = actionEngine.prepareWhatsAppMessage(
                    contactOrNumber = plan.targetAppOrContact,
                    explicitNumber = plan.phoneNumber,
                    messageBody = plan.messageBody,
                    isGroupChat = plan.isGroupChat,
                    trustedAutoSend = trusted
                )
                if (trusted && outcome is ActionOutcome.NeedsConfirmation &&
                    outcome.pending is PendingSensitiveAction.WhatsAppPrepare &&
                    ScreenEngine.isUserAssistanceEnabled.value &&
                    ScreenEngine.isServiceEnabledInSystem.value
                ) {
                    val execResult = withContext(Dispatchers.IO) {
                        actionEngine.executeConfirmedAction(outcome.pending)
                    }
                    handleActionOutcome(execResult)
                } else {
                    handleActionOutcome(outcome)
                }
                return
            }

            AyraIntentType.WHATSAPP_CALL -> {
                handleActionOutcome(actionEngine.prepareWhatsAppCall(plan.targetAppOrContact, plan.phoneNumber))
                return
            }

            AyraIntentType.SHARE_LOCATION -> {
                when (val locRes = locationHelper.fetchCurrentLocation()) {
                    is LocationFetchResult.MissingPermission -> {
                        _missingPermissionPrompt.value = MissingPermissionPrompt(
                            permission = locRes.permission,
                            reason = locRes.reason
                        )
                        sessionState.setError(locRes.reason)
                        saveAndSpeakAssistantReply(
                            locRes.reason,
                            "bn",
                            actionSummary = "লোকেশন অনুমতি প্রয়োজন",
                            isError = true
                        )
                        return
                    }
                    is LocationFetchResult.Unavailable -> {
                        sessionState.setError(locRes.reason)
                        saveAndSpeakAssistantReply(
                            locRes.reason,
                            "bn",
                            actionSummary = "লোকেশন পাওয়া যায়নি",
                            isError = true
                        )
                        return
                    }
                    is LocationFetchResult.Success -> {
                        val preferWa = "sms" !in plan.urlOrQuery.lowercase()
                        val outcome = actionEngine.prepareLocationShare(
                            contactOrNumber = plan.targetAppOrContact,
                            explicitNumber = plan.phoneNumber,
                            latitude = locRes.location.latitude,
                            longitude = locRes.location.longitude,
                            mapsUrl = locRes.location.mapsUrl,
                            preferWhatsApp = preferWa
                        )
                        handleActionOutcome(outcome)
                        return
                    }
                }
            }

            AyraIntentType.SET_ALARM -> {
                when (val outcome = actionEngine.setAlarm(plan.alarmHour, plan.alarmMinute, plan.noteTitle)) {
                    is ActionOutcome.Executed -> {
                        actionSummary = outcome.message
                        finalReply = outcome.message
                        showSuccess = true
                    }
                    is ActionOutcome.Failed -> {
                        actionSummary = outcome.reason
                        finalReply = outcome.reason
                        sessionState.setError(outcome.reason)
                    }
                    else -> Unit
                }
            }

            AyraIntentType.CREATE_REMINDER -> {
                val delayMin = plan.reminderMinutesFromNow.coerceAtLeast(1)
                val title = plan.noteTitle.ifBlank { plan.messageBody }.ifBlank { "AYRA AI রিমাইন্ডার" }
                val triggerAt = System.currentTimeMillis() + delayMin * 60_000L
                val created = createAndScheduleReminder(title = title, notes = plan.noteContent, triggerAtMillis = triggerAt)
                actionSummary = created
                finalReply = created
                showSuccess = true
            }

            AyraIntentType.SAVE_MEMORY -> {
                val memText = plan.memoryContent.ifBlank { plan.noteContent }.ifBlank { plan.replyText }
                val category = plan.memoryCategory.ifBlank { "general" }
                if (category.equals("user_name", ignoreCase = true) && memText.isNotBlank()) {
                    settingsRepo.setUserPreferredName(memText)
                }
                val saved = memoryEngine.saveMemory(memText, category)
                actionSummary = "স্মৃতিতে সংরক্ষিত"
                finalReply = "স্মৃতিতে সংরক্ষণ করেছি: \"${saved.content}\""
                showSuccess = true
            }

            AyraIntentType.SAVE_NOTE -> {
                val title = plan.noteTitle.ifBlank { "নতুন নোট" }
                val body = plan.noteContent.ifBlank { plan.messageBody }
                val note = memoryEngine.upsertNote(title, body)
                actionSummary = "নোট সংরক্ষিত"
                finalReply = "নোট সংরক্ষণ করা হয়েছে: \"${note.title}\""
                showSuccess = true
            }

            AyraIntentType.READ_SCREEN -> {
                scope.launch { speakAckIfEnabled("স্ক্রিন পরীক্ষা করছি।") }
                handleScreenUnderstanding(plan.screenTargetText.ifBlank { plan.replyText })
                return
            }

            AyraIntentType.STOP_READING -> {
                voiceEngine.stopSpeaking()
                actionSummary = "পড়া থামানো হয়েছে"
                finalReply = "স্ক্রিন পড়া বন্ধ করা হয়েছে।"
                showSuccess = true
            }

            AyraIntentType.STOP_SCREEN_CAPTURE -> {
                stopMediaProjectionCapture()
                actionSummary = "স্ক্রিন ক্যাপচার বন্ধ"
                finalReply = "স্ক্রিন ক্যাপচার বন্ধ করা হয়েছে।"
                showSuccess = true
            }

            AyraIntentType.SCREEN_CLICK -> {
                val res = ScreenEngine.clickElementByText(plan.screenTargetText.ifBlank { plan.targetAppOrContact })
                finalReply = when (res) {
                    is ScreenActionResult.Success -> {
                        actionSummary = res.message
                        showSuccess = true
                        res.message
                    }
                    is ScreenActionResult.Failed -> {
                        actionSummary = res.reason
                        sessionState.setError(res.reason)
                        res.reason
                    }
                }
            }

            AyraIntentType.SCREEN_SCROLL -> {
                val forward = "up" !in plan.screenTargetText.lowercase() && "back" !in plan.screenTargetText.lowercase() && "উপর" !in plan.screenTargetText
                val res = ScreenEngine.scrollScreen(forward)
                finalReply = when (res) {
                    is ScreenActionResult.Success -> {
                        actionSummary = res.message
                        showSuccess = true
                        res.message
                    }
                    is ScreenActionResult.Failed -> {
                        actionSummary = res.reason
                        res.reason
                    }
                }
            }

            AyraIntentType.SCREEN_TYPE -> {
                val res = ScreenEngine.typeText(plan.messageBody.ifBlank { plan.screenTargetText })
                finalReply = when (res) {
                    is ScreenActionResult.Success -> {
                        actionSummary = res.message
                        showSuccess = true
                        res.message
                    }
                    is ScreenActionResult.Failed -> {
                        actionSummary = res.reason
                        res.reason
                    }
                }
            }

            AyraIntentType.SCREEN_BACK -> {
                val res = ScreenEngine.navigateBack()
                finalReply = when (res) {
                    is ScreenActionResult.Success -> {
                        actionSummary = res.message
                        showSuccess = true
                        res.message
                    }
                    is ScreenActionResult.Failed -> {
                        actionSummary = res.reason
                        res.reason
                    }
                }
            }

            AyraIntentType.READ_NOTIFICATIONS -> {
                when (val res = NotificationBridge.readCurrentNotifications()) {
                    is NotificationReadResult.Success -> {
                        showSuccess = true
                        if (res.items.isEmpty()) {
                            actionSummary = "০টি নোটিফিকেশন"
                            finalReply = "এই মুহূর্তে কোনো নতুন নোটিফিকেশন নেই।"
                        } else {
                            val formatted = res.items.take(8).joinToString("\n") { item ->
                                "• [${item.appLabel}] ${item.title}: ${item.text}"
                            }
                            actionSummary = "${res.items.size}টি নোটিফিকেশন"
                            finalReply = "সক্রিয় নোটিফিকেশন:\n$formatted"
                        }
                    }
                    is NotificationReadResult.Unavailable -> {
                        actionSummary = "নোটিফিকেশন অনুমতি নেই"
                        finalReply = res.reason
                    }
                }
            }

            AyraIntentType.WEB_SEARCH -> {
                val query = plan.urlOrQuery.ifBlank { plan.targetAppOrContact }
                val ackJob = scope.launch { speakAckIfEnabled("খুঁজে দেখছি।") }
                when (val searchRes = webSearchService.search(query, settings.value)) {
                    is WebSearchResult.Success -> {
                        ackJob.cancel()
                        val lines = searchRes.hits.joinToString("\n\n") { hit ->
                            "• ${hit.title}\n${hit.snippet}\n${hit.url}"
                        }
                        actionSummary = "ওয়েব সার্চ (${searchRes.hits.size})"
                        finalReply = "\"${searchRes.query}\"-এর লাইভ ওয়েব ফলাফল:\n\n$lines"
                        showSuccess = true
                    }
                    is WebSearchResult.NotConfigured -> {
                        ackJob.cancel()
                        _lastBrowserSearchUrl.value = searchRes.browserSearchUrl
                        actionSummary = "ব্রাউজারে সার্চ করুন"
                        finalReply = "${plan.replyText}\n\nসরাসরি ওয়েবে দেখতে নিচের 'ব্রাউজারে খুলুন' বাটন ট্যাপ করো।"
                    }
                    is WebSearchResult.Error -> {
                        ackJob.cancel()
                        _lastBrowserSearchUrl.value = searchRes.browserSearchUrl
                        actionSummary = "সার্চ ব্যর্থ"
                        finalReply = "ওয়েব সার্চ করা যায়নি। সরাসরি সার্চ করতে নিচের 'ব্রাউজারে খুলুন' বাটন ট্যাপ করো।"
                    }
                }
            }

            AyraIntentType.TIKTOK_AUTO_SCROLL -> {
                maybeAutoActivateFloatingOrb("TikTok অটো-স্ক্রল")
                startTikTokAutoScrollLoop()
                return
            }

            AyraIntentType.STOP_TASK -> {
                val stopped = stopActiveAutomationTask()
                actionSummary = "কাজ বন্ধ"
                finalReply = if (stopped) {
                    "ঠিক আছে, চলমান অটো স্ক্রল / টাস্ক বন্ধ করেছি।"
                } else {
                    "এই মুহূর্তে কোনো স্বয়ংক্রিয় টাস্ক চলছে না।"
                }
                showSuccess = true
            }

            AyraIntentType.WEATHER_INFO -> {
                val ackJob = scope.launch { speakAckIfEnabled("আবহাওয়া দেখছি।") }
                when (val weatherRes = liveInfoService.fetchLiveWeather(plan.urlOrQuery.ifBlank { plan.replyText })) {
                    is LiveWeatherResult.Success -> {
                        ackJob.cancel()
                        actionSummary = "লাইভ আবহাওয়া (${weatherRes.locationLabel})"
                        finalReply = weatherRes.bengaliSummary
                        showSuccess = true
                    }
                    is LiveWeatherResult.Error -> {
                        ackJob.cancel()
                        actionSummary = "আবহাওয়া ত্রুটি"
                        finalReply = weatherRes.bengaliMessage
                        sessionState.setError(weatherRes.bengaliMessage)
                    }
                }
            }

            AyraIntentType.CURRENT_TIME -> {
                actionSummary = "বর্তমান সময়"
                finalReply = liveInfoService.getCurrentLocalTimeBengali()
                showSuccess = true
            }

            AyraIntentType.NEWS_INFO -> {
                val ackJob = scope.launch { speakAckIfEnabled("সর্বশেষ সংবাদ দেখছি।") }
                when (val newsRes = liveInfoService.fetchLiveNews(plan.urlOrQuery, settings.value)) {
                    is LiveNewsResult.Success -> {
                        actionSummary = "সর্বশেষ সংবাদ"
                        finalReply = newsRes.bengaliSummary
                        showSuccess = true
                    }
                    is LiveNewsResult.FallbackBrowser -> {
                        _lastBrowserSearchUrl.value = newsRes.browserUrl
                        actionSummary = "সংবাদ লিঙ্ক"
                        finalReply = newsRes.bengaliMessage
                    }
                }
            }

            AyraIntentType.SELF_SETTING_CONTROL -> {
                val settingOutcome = unifiedSettingsController.handleVoiceOrTextCommand(
                    rawCommand = plan.screenTargetText.ifBlank { plan.replyText },
                    current = settings.value
                )
                when (settingOutcome) {
                    is SelfSettingOutcome.Applied -> {
                        actionSummary = "সেটিংস আপডেট"
                        finalReply = settingOutcome.bengaliReply
                        showSuccess = true
                    }
                    is SelfSettingOutcome.OpenPermissionScreen -> {
                        openPermissionSettings(settingOutcome.kind)
                        actionSummary = "অনুমতি সেটিংস"
                        finalReply = settingOutcome.bengaliReply
                        showSuccess = true
                    }
                    is SelfSettingOutcome.FloatingOrbAction -> {
                        if (settingOutcome.enableOrb) {
                            maybeAutoActivateFloatingOrb("ব্যবহারকারীর অনুরোধে ফ্লোটিং অর্ভ")
                        } else {
                            hideFloatingOrbOnly()
                            FloatingOrbService.stop(appContext)
                        }
                        actionSummary = "ফ্লোটিং অর্ভ"
                        finalReply = settingOutcome.bengaliReply
                        showSuccess = true
                    }
                    is SelfSettingOutcome.VoiceSessionAction -> {
                        if (settingOutcome.enableListening) {
                            actionSummary = "ভয়েস লিসেনিং চালু"
                            finalReply = settingOutcome.bengaliReply
                            showSuccess = true
                            voiceConversationLoopActive = true
                            sessionState.setVoiceConversationActive(true)
                        } else {
                            stopVoiceInput()
                            actionSummary = "ভয়েস লিসেনিং বন্ধ"
                            finalReply = settingOutcome.bengaliReply
                            showSuccess = true
                        }
                    }
                }
            }

            AyraIntentType.SILENT_MODE -> {
                val turnOn = plan.screenTargetText.lowercase() != "off"
                if (turnOn) {
                    enterSilentMode()
                    return
                } else {
                    exitSilentMode()
                    return
                }
            }

            AyraIntentType.SLEEP_MODE -> {
                enterSleepMode()
                return
            }

            AyraIntentType.FULL_SHUTDOWN -> {
                performGracefulFullShutdown()
                return
            }

            AyraIntentType.DEVICE_INFO -> {
                val summary = actionEngine.formatDeviceInfoSummary()
                actionSummary = "ডিভাইসের তথ্য"
                finalReply = summary
                showSuccess = true
            }

            AyraIntentType.CHECK_CONNECTIVITY -> {
                val online = firebaseManager.refreshInternetState()
                actionSummary = if (online) "অনলাইন" else "অফলাইন"
                finalReply = if (online) {
                    "ইন্টারনেট সংযোগ সক্রিয় ও স্বাভাবিক আছে।"
                } else {
                    "তোমার ডিভাইস এখন অফলাইনে আছে।"
                }
                showSuccess = true
            }

            AyraIntentType.SYSTEM_HEALTH_CHECK -> {
                val ackJob = scope.launch { speakAckIfEnabled("সিস্টেম স্ট্যাটাস পরীক্ষা করছি।") }
                handleSystemHealthCheck(attemptRecovery = true)
                ackJob.cancel()
                return
            }

            AyraIntentType.RESUME_PREVIOUS_TASK -> {
                val latest = _restorableCheckpoint.value ?: taskRecoveryRepo?.getLatestRecoverableSync()
                if (latest == null) {
                    actionSummary = "অসমাপ্ত কাজ নেই"
                    finalReply = "এই মুহূর্তে পুনরায় চালানোর মতো কোনো অসমাপ্ত বা বিরতিতে থাকা কাজ পাওয়া যায়নি।"
                } else {
                    executeRecoveredCheckpoint(latest)
                    return
                }
            }

            AyraIntentType.SWITCH_AI_MODEL -> {
                val targetProvider = parseRequestedProviderType(
                    plan.targetAppOrContact.ifBlank { plan.screenTargetText }
                )
                val requestedModel = plan.urlOrQuery.ifBlank { plan.messageBody }.trim()
                if (requestedModel.isBlank()) {
                    actionSummary = "মডেল তালিকা"
                    finalReply = aiEngine.formatModelsListForVoice(targetProvider, settings.value)
                    showSuccess = true
                } else {
                    val activeProvider = targetProvider
                        ?: aiDiagnostics.value.lastUsedProvider
                        ?: settings.value.primaryAiProvider
                    val previousModel = settings.value.effectiveModelIdFor(activeProvider)
                    val probeResult = aiEngine.probeSpecificModel(activeProvider, requestedModel, settings.value)
                    probeResult.fold(
                        onSuccess = { verifiedModel ->
                            persistSelectedModelForProvider(activeProvider, verifiedModel)
                            actionSummary = "মডেল পরিবর্তন: $verifiedModel"
                            finalReply = "${activeProvider.label}-এর মডেল সফলভাবে \"$verifiedModel\"-এ পরিবর্তন ও যাচাই করা হয়েছে।"
                            showSuccess = true
                        },
                        onFailure = { err ->
                            actionSummary = "মডেল পরিবর্তন ব্যর্থ"
                            finalReply = "${activeProvider.label}-এ \"$requestedModel\" মডেলটি চালু করা যায়নি (${err.localizedMessage ?: "ত্রুটি"})। আগের মডেল \"$previousModel\" অপরিবর্তিত রাখা হয়েছে।"
                            sessionState.setError(finalReply)
                        }
                    )
                }
            }

            AyraIntentType.OPEN_GALLERY -> {
                maybeAutoActivateFloatingOrb("গ্যালারি খোলা হচ্ছে")
                when (val outcome = actionEngine.openGallery()) {
                    is ActionOutcome.Executed -> {
                        actionSummary = outcome.message
                        finalReply = outcome.message
                        showSuccess = true
                    }
                    is ActionOutcome.Failed -> {
                        actionSummary = outcome.reason
                        finalReply = outcome.reason
                        sessionState.setError(outcome.reason)
                    }
                    else -> Unit
                }
            }

            AyraIntentType.FIND_PHOTO -> {
                val query = plan.urlOrQuery.ifBlank { plan.screenTargetText }
                _pendingMediaRequest.value = PendingMediaRequest.PickPhoto(query)
                actionSummary = "ছবি বাছাই (Photo Picker)"
                finalReply = "Play-নিরাপদ Android Photo Picker খুলে দিচ্ছি — অনুগ্রহ করে তোমার পছন্দের ছবিটি বেছে নাও।"
                showSuccess = true
            }

            AyraIntentType.FIND_VIDEO -> {
                val query = plan.urlOrQuery.ifBlank { plan.screenTargetText }
                _pendingMediaRequest.value = PendingMediaRequest.PickVideo(query)
                actionSummary = "ভিডিও বাছাই (Photo Picker)"
                finalReply = "Android Photo Picker খুলে দিচ্ছি — অনুগ্রহ করে ভিডিওটি বেছে নাও।"
                showSuccess = true
            }

            AyraIntentType.DELETE_MEDIA -> {
                val uri = lastSelectedMediaUri
                if (uri != null) {
                    val outcome = actionEngine.prepareMediaDelete(
                        mediaUri = uri,
                        displayName = resolveDisplayName(uri),
                        isVideo = lastSelectedMediaIsVideo
                    )
                    handleActionOutcome(outcome)
                    return
                } else {
                    _pendingMediaRequest.value = PendingMediaRequest.PickPhoto("delete_target")
                    actionSummary = "ডিলিটের জন্য ছবি বাছাই"
                    finalReply = "নিরাপত্তার জন্য প্রথমে Android Photo Picker থেকে যে ছবি বা ফাইল ডিলিট করতে চাও সেটি নির্বাচন করো, তারপর তোমার অনুমতি নিশ্চিত হলেই কেবল ডিলিট করা হবে।"
                }
            }
        }

        saveAndSpeakAssistantReply(
            finalReply,
            "bn",
            actionSummary = actionSummary,
            showSuccessPulse = showSuccess,
            respondingRole = respondingRole
        )
    }

    private fun parseRequestedProviderType(raw: String): AiProviderType? {
        val lower = raw.lowercase().trim()
        if (lower.isBlank()) return null
        return when {
            "gemini" in lower || "জেমিনি" in lower -> AiProviderType.GEMINI
            "groq" in lower || "গ্রক" in lower -> AiProviderType.GROQ
            "openrouter" in lower || "ওপেনরাউটার" in lower -> AiProviderType.OPENROUTER
            "aiml" in lower -> AiProviderType.AIMLAPI
            "openai" in lower || "gpt" in lower -> AiProviderType.OPENAI
            "z.ai" in lower || "zai" in lower || "glm" in lower -> AiProviderType.ZAI
            "optional" in lower -> AiProviderType.OPTIONAL
            else -> null
        }
    }

    private suspend fun persistSelectedModelForProvider(provider: AiProviderType, modelId: String) {
        when (provider) {
            AiProviderType.GEMINI -> {
                val info = aiDiagnostics.value.detectedGeminiModels.firstOrNull { it.id == modelId }
                settingsRepo.setSelectedGeminiModel(modelId, info?.displayName ?: modelId)
                aiEngine.selectGeminiModelDiagnostics(modelId, info?.displayName ?: modelId)
            }
            AiProviderType.GROQ -> {
                settingsRepo.setGroqModelId(modelId)
                aiEngine.selectGroqModelDiagnostics(modelId)
            }
            AiProviderType.OPTIONAL -> {
                settingsRepo.setOptionalModelId(modelId)
                aiEngine.selectOptionalModelDiagnostics(modelId, settings.value.effectiveOptionalProviderLabel())
            }
            else -> {
                settingsRepo.setDedicatedProviderModelId(provider, modelId)
                aiEngine.selectDedicatedProviderModelDiagnostics(provider, modelId)
            }
        }
        firebaseManager.syncSettings(settingsRepo.settingsFlow.first())
    }

    private fun startTikTokAutoScrollLoop() {
        val openRes = actionEngine.openTikTok()
        if (openRes is ActionOutcome.Failed) {
            scope.launch {
                sessionState.setError(openRes.reason)
                saveAndSpeakAssistantReply(openRes.reason, "bn", actionSummary = "TikTok পাওয়া যায়নি", isError = true)
            }
            return
        }
        val accessReady = ScreenEngine.isUserAssistanceEnabled.value && ScreenEngine.isServiceEnabledInSystem.value
        if (!accessReady) {
            scope.launch {
                _missingPermissionPrompt.value = MissingPermissionPrompt(
                    permission = SPECIAL_PERMISSION_ACCESSIBILITY,
                    reason = "টিকটক খুলেছি, তবে স্বয়ংক্রিয়ভাবে ভিডিও স্ক্রল করতে অ্যাক্সেসিবিলিটি অনুমতি চালু করা প্রয়োজন।"
                )
                saveAndSpeakAssistantReply(
                    "টিকটক খুলেছি, তবে স্বয়ংক্রিয় স্ক্রল করতে অ্যাক্সেসিবিলিটি অনুমতি চালু করো।",
                    "bn",
                    actionSummary = "অ্যাক্সেসিবিলিটি প্রয়োজন"
                )
            }
            return
        }

        activeAutomationJob?.cancel()
        sessionState.updateOperationalFlags(isTaskRunning = true)
        activeAutomationJob = scope.launch {
            try {
                saveAndSpeakAssistantReply(
                    "টিকটক খোলা হয়েছে। প্রতি ১৫ সেকেন্ড পরপর পরের ভিডিওতে স্ক্রল করব (নোট: অ্যান্ড্রয়েড অ্যাক্সেসিবিলিটি ভিডিও শেষ হওয়া ১০০% নিশ্চিতভাবে শনাক্ত করতে পারে না)। থামাতে বলো 'কাজ বন্ধ করো'।",
                    "bn",
                    actionSummary = "TikTok অটো-স্ক্রল চালু"
                )
                delay(15_000L)
                var step = 0
                while (isActive && step < 40) {
                    val fg = ScreenEngine.currentForegroundPackage().orEmpty()
                    if (fg.isNotBlank() && "musically" !in fg && "trill" !in fg && "tiktok" !in fg && fg != appContext.packageName) {
                        _toastBanner.value = "টিকটক সামনে না থাকায় অটো-স্ক্রল বন্ধ হয়েছে।"
                        break
                    }
                    val scrollRes = withContext(Dispatchers.Main) {
                        ScreenEngine.scrollScreen(forward = true)
                    }
                    if (scrollRes is ScreenActionResult.Failed) {
                        delay(5_000L)
                    } else {
                        delay(15_000L)
                    }
                    step++
                }
            } catch (_: CancellationException) {
                // Stopped by user
            } finally {
                sessionState.updateOperationalFlags(isTaskRunning = false)
            }
        }
    }

    fun stopActiveAutomationTask(): Boolean {
        val wasRunning = activeAutomationJob?.isActive == true || sessionState.snapshot.value.isTaskRunning
        activeAutomationJob?.cancel()
        activeAutomationJob = null
        sessionState.updateOperationalFlags(isTaskRunning = false)
        val cpId = activeCheckpointTaskId
        if (!cpId.isNullOrBlank()) {
            activeCheckpointTaskId = null
            scope.launch {
                taskRecoveryRepo?.markCancelled(cpId)
            }
        }
        return wasRunning
    }

    fun enterSilentMode() {
        voiceConversationLoopActive = false
        sessionState.setVoiceConversationActive(false)
        scope.launch {
            settingsRepo.setSilentModeEnabled(true)
            voiceEngine.stopSpeaking()
            sessionState.setSilent()
            conversationRepo.addMessage(
                ChatMessageEntity(
                    role = "assistant",
                    text = "নীরব মোড চালু করেছি। দরকার না হলে অযথা কথা বলব না; সরাসরি ডাকলে বা বাটন চাপলে সাড়া দেব।",
                    languageTag = "bn",
                    actionSummary = "নীরব মোড"
                )
            )
            _toastBanner.value = "AYRA নীরব মোডে আছে"
        }
    }

    fun exitSilentMode() {
        scope.launch {
            settingsRepo.setSilentModeEnabled(false)
            sessionState.updateOperationalFlags(isSilentMode = false)
            sessionState.setIdle()
            saveAndSpeakAssistantReply(
                "নীরব মোড বন্ধ করে আবার সক্রিয় হয়েছি। বলো, কী সাহায্য করতে পারি?",
                "bn",
                actionSummary = "নীরব মোড বন্ধ",
                showSuccessPulse = true
            )
        }
    }

    fun enterSleepMode() {
        voiceConversationLoopActive = false
        sessionState.setVoiceConversationActive(false)
        clearCommandQueue()
        stopActiveAutomationTask()
        proactiveIdleJob?.cancel()
        voiceEngine.stopListening()
        voiceEngine.stopSpeaking()
        sessionState.setSleeping()
        scope.launch {
            conversationRepo.addMessage(
                ChatMessageEntity(
                    role = "assistant",
                    text = "ঠিক আছে, আমি এখন স্লিপ মোডে যাচ্ছি। প্রয়োজন হলে Hey AYRA বলো বা অ্যাপ থেকে জাগাও।",
                    languageTag = "bn",
                    actionSummary = "স্লিপ মোড"
                )
            )
            syncAmbientAndWakeWordMonitor(settings.value)
        }
    }

    fun wakeUpFromSleepOrShutdown() {
        sessionState.startSession()
        sessionState.setIdle(keepSessionActive = true)
        syncAmbientAndWakeWordMonitor(settings.value)
        if (settings.value.floatingOrbEnabled) {
            FloatingOrbService.start(appContext)
        }
    }

    fun performGracefulFullShutdown() {
        voiceConversationLoopActive = false
        crossAppOrbHandoffActive = false
        clearCommandQueue()
        sessionState.setVoiceConversationActive(false)
        stopActiveAutomationTask()
        proactiveIdleJob?.cancel()
        voiceEngine.stopListening()
        ambientWakeAudioEngine.stopMonitoring()
        if (ScreenCaptureManager.isCaptureActive.value) {
            ScreenCaptureManager.stopCaptureSession(appContext)
        }
        _isThinking.value = false
        _streamingText.value = null
        _pendingConfirmation.value = null
        _pendingDisambiguation.value = null

        val farewell = "ওকে শাহী, ঠিক আছে বন্ধু। ভালো থেকো। আমি এখন অফ হয়ে যাচ্ছি। পরবর্তীতে যখনই আমাকে প্রয়োজন হবে, শুধু Hey AYRA বলবে অথবা অ্যাপ থেকে চালু করবে।"

        scope.launch {
            settingsRepo.setSilentModeEnabled(false)
            conversationRepo.addMessage(
                ChatMessageEntity(
                    role = "assistant",
                    text = farewell,
                    languageTag = "bn",
                    actionSummary = "পূর্ণ শাটডাউন"
                )
            )
            if (settings.value.autoSpeakResponses) {
                var completed = false
                speakWithSettings(farewell, settings.value, allowRepeat = true) {
                    completed = true
                    finalizeFullShutdownState()
                }
                delay(7_500L)
                if (!completed) {
                    finalizeFullShutdownState()
                }
            } else {
                finalizeFullShutdownState()
            }
        }
    }

    private fun finalizeFullShutdownState() {
        voiceEngine.stopListening()
        voiceEngine.stopSpeaking()
        ambientWakeAudioEngine.stopMonitoring()
        FloatingOrbService.stop(appContext)
        sessionState.setShutdownComplete()
    }

    private suspend fun handleActionOutcome(outcome: ActionOutcome) {
        when (outcome) {
            is ActionOutcome.Executed -> {
                saveAndSpeakAssistantReply(outcome.message, "bn", actionSummary = outcome.message, showSuccessPulse = true)
            }
            is ActionOutcome.Failed -> {
                sessionState.setError(outcome.reason)
                saveAndSpeakAssistantReply(outcome.reason, "bn", actionSummary = outcome.reason, isError = true)
            }
            is ActionOutcome.NeedsConfirmation -> {
                _pendingConfirmation.value = outcome.pending
                saveAndSpeakAssistantReply(
                    outcome.message,
                    "bn",
                    actionSummary = "নিশ্চিতকরণ প্রয়োজন"
                )
            }
            is ActionOutcome.NeedsDisambiguation -> {
                _pendingDisambiguation.value = outcome
                saveAndSpeakAssistantReply(
                    outcome.message,
                    "bn",
                    actionSummary = "কন্টাক্ট বাছাই করুন"
                )
            }
            is ActionOutcome.MissingPermission -> {
                _missingPermissionPrompt.value = MissingPermissionPrompt(outcome.permission, outcome.reason)
                sessionState.setError(outcome.reason)
                saveAndSpeakAssistantReply(
                    outcome.reason,
                    "bn",
                    actionSummary = "অনুমতি প্রয়োজন",
                    isError = true
                )
            }
        }
    }

    fun selectDisambiguatedContact(contact: ContactMatch) {
        val pending = _pendingDisambiguation.value ?: return
        _pendingDisambiguation.value = null
        scope.launch {
            val nextOutcome = actionEngine.buildActionForSelectedContact(
                contact = contact,
                kind = pending.kind,
                messageBody = pending.messageBody,
                trustedWhatsAppSend = settings.value.trustedWhatsAppSend
            )
            handleActionOutcome(nextOutcome)
        }
    }

    fun dismissDisambiguation() {
        val pending = _pendingDisambiguation.value ?: return
        _pendingDisambiguation.value = null
        scope.launch {
            saveAndSpeakAssistantReply(
                "\"${pending.query}\"-এর কন্টাক্ট বাছাই বাতিল করা হয়েছে।",
                "bn",
                actionSummary = "বাতিল"
            )
        }
    }

    fun confirmPendingAction() {
        val pending = _pendingConfirmation.value ?: return
        _pendingConfirmation.value = null
        scope.launch {
            if (pending is PendingSensitiveAction.MediaDelete &&
                pending.mediaUri != null &&
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.R
            ) {
                // On Android 11+, Photo Picker / MediaStore URIs use system delete confirmation IntentSender
                _pendingMediaRequest.value = PendingMediaRequest.RequestSystemDelete(
                    uri = pending.mediaUri,
                    displayName = pending.displayName,
                    isVideo = pending.isVideo
                )
                return@launch
            }
            sessionState.setExecuting("কাজ চলছে...")
            val outcome = withContext(Dispatchers.IO) {
                actionEngine.executeConfirmedAction(pending)
            }
            when (outcome) {
                is ActionOutcome.Executed -> {
                    if (pending is PendingSensitiveAction.MediaDelete) {
                        lastSelectedMediaUri = null
                    }
                    saveAndSpeakAssistantReply(outcome.message, "bn", actionSummary = outcome.message, showSuccessPulse = true)
                }
                is ActionOutcome.Failed -> {
                    sessionState.setError(outcome.reason)
                    saveAndSpeakAssistantReply(outcome.reason, "bn", actionSummary = outcome.reason, isError = true)
                }
                else ->
                    saveAndSpeakAssistantReply("কাজটি সম্পন্ন করা যায়নি।", "bn", actionSummary = "ব্যর্থ", isError = true)
            }
        }
    }

    fun cancelPendingAction() {
        val pending = _pendingConfirmation.value ?: return
        _pendingConfirmation.value = null
        scope.launch {
            saveAndSpeakAssistantReply(
                "বাতিল করা হয়েছে: ${pending.title}",
                "bn",
                actionSummary = "বাতিল"
            )
        }
    }

    private suspend fun saveAndSpeakAssistantReply(
        reply: String,
        languageTag: String = "bn",
        actionSummary: String? = null,
        isError: Boolean = false,
        showSuccessPulse: Boolean = false,
        proactive: Boolean = false,
        respondingRole: RespondingAiRole = aiDiagnostics.value.activeRespondingAiRole
    ) {
        val cleanReply = AIEngine.sanitizeAssistantReplyText(reply)
        if (isError) {
            systemHealthMonitor?.recordError(actionSummary ?: "Assistant", cleanReply)
        }
        sessionState.setAiResponse(cleanReply, respondingRole)
        conversationRepo.addMessage(
            ChatMessageEntity(
                role = "assistant",
                text = cleanReply,
                languageTag = languageTag,
                actionSummary = actionSummary ?: respondingRole.badgeText,
                isError = isError
            )
        )
        _isThinking.value = false
        _streamingText.value = null

        if (!isError && showSuccessPulse) {
            sessionState.setSuccess(actionSummary?.take(48) ?: "সম্পন্ন হয়েছে")
            delay(450L)
        }
        val currentSettings = settings.value
        val curSnap = sessionState.snapshot.value
        val suppressProactiveVoice = proactive && (
            currentSettings.silentModeEnabled ||
                curSnap.phase == AssistantPhase.SLEEPING ||
                curSnap.shutdownComplete
            )
        if (currentSettings.autoSpeakResponses && !suppressProactiveVoice) {
            aiEngine.arbitrationController.withSpeakerLock(respondingRole) {
                speakWithSettings(cleanReply, currentSettings) {
                    if (commandQueue.isNotEmpty()) {
                        drainCommandQueueIfReady()
                    } else if (!proactive) {
                        maybeResumeVoiceLoopAfterReply(isError)
                    }
                }
            }
        } else {
            if (!isError) {
                sessionState.setIdle()
            }
            if (commandQueue.isNotEmpty()) {
                drainCommandQueueIfReady()
            } else if (!proactive) {
                maybeResumeVoiceLoopAfterReply(isError)
            }
        }
    }

    private fun maybeResumeVoiceLoopAfterReply(isError: Boolean) {
        if (isError) {
            consecutiveVoiceLoopErrors++
            if (consecutiveVoiceLoopErrors >= 8) {
                voiceConversationLoopActive = false
                sessionState.setVoiceConversationActive(false)
                return
            }
        } else {
            consecutiveVoiceLoopErrors = 0
        }
        if (!voiceConversationLoopActive) return
        val st = settings.value
        val snap = sessionState.snapshot.value
        if (st.silentModeEnabled ||
            snap.shutdownComplete ||
            snap.phase in setOf(AssistantPhase.SILENT, AssistantPhase.PAUSED, AssistantPhase.SLEEPING, AssistantPhase.SHUTDOWN) ||
            _isThinking.value ||
            _missingPermissionPrompt.value != null ||
            !permissionManager.isRuntimeGranted(Manifest.permission.RECORD_AUDIO) ||
            voiceEngine.isCurrentlyListening
        ) {
            return
        }
        // Zero-delay post-TTS microphone restart for always-on natural flow
        startVoiceListeningLoopTurn(forceRestart = false)
    }

    private suspend fun speakAckIfEnabled(ack: String) {
        val st = settings.value
        if (!st.autoSpeakResponses || st.silentModeEnabled || ack.isBlank()) return
        _isThinking.value = false
        voiceEngine.speakAndAwait(
            text = ack,
            languageTag = "bn",
            preferredVoiceName = st.preferredVoiceName,
            preferredCartesiaVoiceId = st.effectiveCartesiaVoiceId(),
            ttsModelId = st.cartesiaTtsModelId,
            isCustomVoiceActive = st.isCustomVoiceActive,
            speechSpeed = st.voiceSpeed,
            allowRepeat = true,
            preferredTtsProvider = st.ttsProviderType,
            preferredElevenLabsVoiceId = st.elevenLabsVoiceId,
            elevenLabsModelId = st.elevenLabsModelId,
            onCartesiaDefaultResolved = { chosen ->
                scope.launch {
                    settingsRepo.setCartesiaDefaultVoice(chosen.voiceId, chosen.name)
                }
            }
        )
    }

    private fun maybeAutoActivateFloatingOrb(reasonLabel: String) {
        val snap = sessionState.snapshot.value
        if (snap.shutdownComplete || snap.phase == AssistantPhase.SHUTDOWN) return
        crossAppOrbHandoffActive = true
        if (permissionManager.isOverlayGranted()) {
            scope.launch {
                if (!settings.value.floatingOrbEnabled) {
                    settingsRepo.setFloatingOrbEnabled(true)
                }
            }
            sessionState.startSession()
            sessionState.setFloatingOrbAutoActivatedReason(reasonLabel)
            FloatingOrbService.start(appContext)
        } else {
            sessionState.setFloatingOrbAutoActivatedReason(null)
            _missingPermissionPrompt.value = MissingPermissionPrompt(
                permission = SPECIAL_PERMISSION_OVERLAY,
                reason = "অন্য অ্যাপের ওপর ফ্লোটিং অর্ভ চালু রাখতে Display over other apps অনুমতি দিন।"
            )
        }
    }

    fun runSystemHealthCheck(attemptRecovery: Boolean = false) {
        scope.launch {
            handleSystemHealthCheck(attemptRecovery = attemptRecovery, speakResult = false)
        }
    }

    fun clearSystemDiagnostics() {
        systemHealthMonitor?.clearLogs()
        scope.launch {
            systemHealthMonitor?.runFullDiagnostics(settings.value, probeDns = false)
            _toastBanner.value = "সিস্টেম ডায়াগনস্টিক লগ পরিষ্কার করা হয়েছে।"
        }
    }

    fun openBatteryOptimizationSettings() {
        val intent = systemHealthMonitor?.buildBatteryOptimizationDirectIntent()
            ?: permissionManager.buildSettingsIntent(PermissionKind.BATTERY_OPTIMIZATION_SETTINGS)
        runCatching {
            appContext.startActivity(intent)
        }.onFailure {
            openPermissionSettings(PermissionKind.BATTERY_OPTIMIZATION_SETTINGS)
        }
    }

    private suspend fun handleSystemHealthCheck(
        attemptRecovery: Boolean = true,
        speakResult: Boolean = true
    ) {
        val monitor = systemHealthMonitor ?: return
        val recoveryPrefix = if (attemptRecovery) {
            monitor.attemptSafeAutoRecovery(settings.value)
        } else {
            monitor.runFullDiagnostics(settings.value, probeDns = true).spokenSummaryBn
        }
        val report = monitor.latestReport.value ?: monitor.runFullDiagnostics(settings.value, probeDns = true)
        sessionState.updateSystemHealthSummary(report.spokenSummaryBn)
        if (speakResult) {
            conversationRepo.addMessage(
                ChatMessageEntity(
                    role = "assistant",
                    text = report.summaryBn,
                    languageTag = "bn",
                    actionSummary = "সিস্টেম হেলথ রিপোর্ট"
                )
            )
            _isThinking.value = false
            _streamingText.value = null
            if (settings.value.autoSpeakResponses && !settings.value.silentModeEnabled) {
                speakWithSettings(recoveryPrefix, settings.value) {
                    maybeResumeVoiceLoopAfterReply(isError = false)
                }
            } else {
                sessionState.setIdle()
                maybeResumeVoiceLoopAfterReply(isError = false)
            }
        } else {
            _toastBanner.value = "সিস্টেম হেলথ পরীক্ষা সম্পন্ন হয়েছে (${report.errorCount} ত্রুটি, ${report.warningCount} সতর্কতা)।"
        }
    }

    private suspend fun handleScreenUnderstanding(query: String) {
        when (val res = screenUnderstandingEngine.analyzeCurrentScreen(query, settings.value)) {
            is ScreenUnderstandingOutcome.Success -> {
                saveAndSpeakAssistantReply(
                    reply = res.spokenBengaliReply,
                    languageTag = "bn",
                    actionSummary = "স্ক্রিন পড়া হয়েছে (${res.sourceSummary})",
                    showSuccessPulse = true
                )
            }
            is ScreenUnderstandingOutcome.NeedsPermission -> {
                val permKey = when (res.missingPermissionType) {
                    MissingScreenPermission.ACCESSIBILITY -> SPECIAL_PERMISSION_ACCESSIBILITY
                    MissingScreenPermission.MEDIA_PROJECTION -> SPECIAL_PERMISSION_MEDIA_PROJECTION
                }
                _missingPermissionPrompt.value = MissingPermissionPrompt(
                    permission = permKey,
                    reason = res.bengaliPrompt
                )
                sessionState.setError(res.bengaliPrompt)
                saveAndSpeakAssistantReply(
                    reply = res.bengaliPrompt,
                    languageTag = "bn",
                    actionSummary = "অনুমতি প্রয়োজন",
                    isError = true
                )
            }
            is ScreenUnderstandingOutcome.BlockedOrUnavailable -> {
                sessionState.setError(res.bengaliMessage)
                saveAndSpeakAssistantReply(
                    reply = res.bengaliMessage,
                    languageTag = "bn",
                    actionSummary = "সুরক্ষিত বা অপঠনযোগ্য স্ক্রিন",
                    isError = true
                )
            }
        }
    }

    private fun speakWithSettings(
        text: String,
        currentSettings: AyraSettings,
        allowRepeat: Boolean = false,
        onComplete: (() -> Unit)? = null
    ) {
        val activeVoiceId = currentSettings.effectiveCartesiaVoiceId()
        voiceEngine.speak(
            text = text,
            languageTag = "bn",
            preferredVoiceName = currentSettings.preferredVoiceName,
            preferredCartesiaVoiceId = activeVoiceId,
            ttsModelId = currentSettings.cartesiaTtsModelId,
            isCustomVoiceActive = currentSettings.isCustomVoiceActive,
            speechSpeed = currentSettings.voiceSpeed,
            allowRepeat = allowRepeat,
            preferredTtsProvider = currentSettings.ttsProviderType,
            preferredElevenLabsVoiceId = currentSettings.elevenLabsVoiceId,
            elevenLabsModelId = currentSettings.elevenLabsModelId,
            onCartesiaDefaultResolved = { chosen ->
                scope.launch {
                    settingsRepo.setCartesiaDefaultVoice(chosen.voiceId, chosen.name)
                }
            },
            onComplete = onComplete
        )
    }

    // --- Notes & Reminders ---
    fun saveNote(title: String, content: String, existingId: String? = null) {
        scope.launch {
            memoryEngine.upsertNote(title, content, existingId)
        }
    }

    fun deleteNote(id: String) {
        scope.launch {
            memoryEngine.deleteNote(id)
        }
    }

    suspend fun createAndScheduleReminder(title: String, notes: String, triggerAtMillis: Long): String {
        val reminder = ReminderEntity(
            title = title.trim().ifBlank { "AYRA AI রিমাইন্ডার" },
            notes = notes.trim(),
            triggerAtMillis = triggerAtMillis
        )
        memoryEngine.saveReminder(reminder)
        val scheduled = reminderManager.scheduleReminder(reminder)
        return if (scheduled) {
            "\"${reminder.title}\" রিমাইন্ডার সেট করা হয়েছে।"
        } else {
            "\"${reminder.title}\" রিমাইন্ডার সংরক্ষিত হয়েছে, তবে সিস্টেম অ্যালার্ম নিশ্চিত করা যায়নি।"
        }
    }

    fun addReminderFromUi(title: String, notes: String, triggerAtMillis: Long) {
        scope.launch {
            _toastBanner.value = createAndScheduleReminder(title, notes, triggerAtMillis)
        }
    }

    fun toggleReminderComplete(reminder: ReminderEntity) {
        scope.launch {
            val next = !reminder.isCompleted
            memoryEngine.markReminderCompleted(reminder.id, next)
            if (next) reminderManager.cancelReminder(reminder)
        }
    }

    fun cancelReminder(reminder: ReminderEntity) {
        scope.launch {
            reminderManager.cancelReminder(reminder)
            memoryEngine.cancelReminderRecord(reminder.id)
            _toastBanner.value = "\"${reminder.title}\" রিমাইন্ডার বাতিল করা হয়েছে।"
        }
    }

    fun deleteReminder(reminder: ReminderEntity) {
        scope.launch {
            reminderManager.cancelReminder(reminder)
            memoryEngine.deleteReminder(reminder.id)
        }
    }

    fun addManualMemory(content: String, category: String) {
        if (content.isBlank()) return
        scope.launch {
            memoryEngine.saveMemory(content, category)
        }
    }

    fun deleteMemory(id: String) {
        scope.launch {
            memoryEngine.deleteMemory(id)
        }
    }

    fun clearConversationHistory() {
        scope.launch {
            val cloudCleared = conversationRepo.clearConversation()
            modularEngines.smartContextCache.clear()
            screenUnderstandingEngine.screenContextEngine.clear()
            _toastBanner.value = if (cloudCleared) {
                "লোকাল ও ক্লাউড কথোপকথনের ইতিহাস মুছে ফেলা হয়েছে।"
            } else {
                "কথোপকথনের ইতিহাস মুছে ফেলা হয়েছে।"
            }
        }
    }

    fun clearAllMemories() {
        scope.launch {
            memoryEngine.clearAllMemories()
            _toastBanner.value = "সংরক্ষিত সব ব্যক্তিগত স্মৃতি মুছে ফেলা হয়েছে।"
        }
    }

    fun clearActionHistoryAndDiagnostics() {
        scope.launch {
            taskRecoveryRepo?.clearAllHistory()
            clearSystemDiagnostics()
            actionEngine.nonIdempotentGuard.clear()
            _toastBanner.value = "অ্যাকশন ইতিহাস ও ডায়াগনস্টিক লগ মুছে ফেলা হয়েছে।"
        }
    }

    fun clearFeedbackLearningData() {
        scope.launch {
            modularEngines.feedbackLearningEngine.clearAll()
            _toastBanner.value = "অ্যাডাপ্টিভ ফিডব্যাক ও স্কোরিং ইতিহাস রিসেট করা হয়েছে।"
        }
    }

    fun scopeSetFloatingOrb(enabled: Boolean) {
        scope.launch {
            settingsRepo.setFloatingOrbEnabled(enabled)
        }
    }

    fun setScreenAssistanceEnabled(enabled: Boolean) {
        scope.launch {
            settingsRepo.setScreenAssistanceEnabled(enabled)
        }
        ScreenEngine.setUserAssistanceEnabled(enabled)
    }

    fun setNotificationAccessEnabled(enabled: Boolean) {
        scope.launch {
            settingsRepo.setNotificationAccessEnabled(enabled)
        }
        NotificationBridge.setUserAccessEnabled(enabled)
    }

    private fun refreshMaskedKeyStates() {
        _geminiKeyMasked.value = apiKeyStore.getMaskedKey(ApiProviderKey.GEMINI)
        _groqKeyMasked.value = apiKeyStore.getMaskedKey(ApiProviderKey.GROQ)
        _openRouterKeyMasked.value = apiKeyStore.getMaskedKey(ApiProviderKey.OPENROUTER)
        _openRouterBackupKeyMasked.value = apiKeyStore.getMaskedKey(ApiProviderKey.OPENROUTER_BACKUP)
        _aimlApiKeyMasked.value = apiKeyStore.getMaskedKey(ApiProviderKey.AIMLAPI)
        _openAiKeyMasked.value = apiKeyStore.getMaskedKey(ApiProviderKey.OPENAI)
        _zAiKeyMasked.value = apiKeyStore.getMaskedKey(ApiProviderKey.ZAI)
        _optionalKeyMasked.value = apiKeyStore.getMaskedKey(ApiProviderKey.OPTIONAL_AI)
        _cartesiaKeyMasked.value = apiKeyStore.getMaskedKey(ApiProviderKey.CARTESIA)
        _elevenLabsKeyMasked.value = apiKeyStore.getMaskedKey(ApiProviderKey.ELEVENLABS)
        _apiGroupMaskedKeys.value = snapshotAllGroupMaskedKeys()
    }

    fun testFirebaseBackend() {
        scope.launch {
            settingsRepo.setCloudSyncEnabled(true)
            val res = firebaseManager.testFirebaseConnection(settings.value.realtimeDbUrl)
            res.onSuccess { msg ->
                syncAllFirebaseDataNow()
                _toastBanner.value = "$msg — সম্পূর্ণ সিঙ্ক সম্পন্ন"
            }.onFailure { err ->
                _toastBanner.value = err.localizedMessage ?: "Firebase সংযোগ ব্যর্থ হয়েছে।"
            }
        }
    }

    fun connectGeminiApi(rawKey: String) {
        val trimmed = rawKey.trim()
        if (trimmed.length < 10) {
            _toastBanner.value = "অনুগ্রহ করে সঠিক Gemini API Key দিন।"
            return
        }
        scope.launch {
            val res = aiEngine.connectGemini(
                apiKeyOverride = trimmed,
                preferredModelId = settings.value.geminiModelId
            )
            res.onSuccess { conn ->
                apiKeyStore.saveKey(ApiProviderKey.GEMINI, trimmed)
                refreshMaskedKeyStates()
                settingsRepo.saveGeminiConnectionMetadata(
                    selectedModelId = conn.selectedModel.id,
                    displayName = conn.selectedModel.displayName,
                    availableModels = conn.availableModels.map { it.id },
                    connected = true
                )
                firebaseManager.syncSettings(settingsRepo.settingsFlow.first())
                _toastBanner.value = "Gemini সংযুক্ত: ${conn.selectedModel.displayName}"
            }.onFailure { err ->
                _toastBanner.value = err.localizedMessage ?: "Gemini API সংযোগ ব্যর্থ হয়েছে।"
            }
        }
    }

    fun reconnectGeminiApi() {
        val existing = apiKeyStore.getKey(ApiProviderKey.GEMINI).orEmpty()
        if (existing.isBlank()) {
            _toastBanner.value = "সংরক্ষিত Gemini API Key পাওয়া যায়নি।"
            return
        }
        connectGeminiApi(existing)
    }

    fun disconnectGeminiApi() {
        scope.launch {
            apiKeyStore.clearKey(ApiProviderKey.GEMINI)
            refreshMaskedKeyStates()
            settingsRepo.clearGeminiConnectionMetadata()
            aiEngine.disconnectGemini()
            firebaseManager.syncSettings(settingsRepo.settingsFlow.first())
            _toastBanner.value = "Gemini API সংযোগ বিচ্ছিন্ন করা হয়েছে।"
        }
    }

    fun refreshGeminiModels() {
        scope.launch {
            val res = aiEngine.refreshGeminiModels(settings.value.geminiModelId)
            res.onSuccess { list ->
                val chosenId = aiDiagnostics.value.geminiDetectedModel.ifBlank {
                    list.firstOrNull()?.id.orEmpty()
                }
                val chosenName = list.firstOrNull { it.id == chosenId }?.displayName ?: chosenId
                settingsRepo.saveGeminiConnectionMetadata(
                    selectedModelId = chosenId,
                    displayName = chosenName,
                    availableModels = list.map { it.id },
                    connected = true
                )
                _toastBanner.value = "${list.size}টি Gemini মডেল রিফ্রেশ হয়েছে"
            }.onFailure { err ->
                _toastBanner.value = err.localizedMessage ?: "Gemini মডেল তালিকা আনা যায়নি।"
            }
        }
    }

    fun selectGeminiModel(modelId: String) {
        scope.launch {
            val info = aiDiagnostics.value.detectedGeminiModels.firstOrNull { it.id == modelId }
            val displayName = info?.displayName ?: modelId
            settingsRepo.setSelectedGeminiModel(modelId, displayName)
            aiEngine.selectGeminiModelDiagnostics(modelId, displayName)
            firebaseManager.syncSettings(settingsRepo.settingsFlow.first())
            _toastBanner.value = "Gemini মডেল নির্বাচিত: $displayName"
        }
    }

    fun connectGroqApi(rawKey: String) {
        val trimmed = rawKey.trim()
        if (trimmed.length < 8) {
            _toastBanner.value = "অনুগ্রহ করে সঠিক Groq API Key দিন।"
            return
        }
        scope.launch {
            val res = aiEngine.connectGroq(
                apiKeyOverride = trimmed,
                preferredModelId = settings.value.groqModelId
            )
            res.onSuccess { conn ->
                apiKeyStore.saveKey(ApiProviderKey.GROQ, trimmed)
                refreshMaskedKeyStates()
                settingsRepo.saveGroqConnectionMetadata(
                    selectedModelId = conn.selectedModel,
                    availableModels = conn.availableModels,
                    connected = true
                )
                firebaseManager.syncSettings(settingsRepo.settingsFlow.first())
                _toastBanner.value = "Groq সংযুক্ত: ${conn.selectedModel}"
            }.onFailure { err ->
                _toastBanner.value = err.localizedMessage ?: "Groq API সংযোগ ব্যর্থ হয়েছে।"
            }
        }
    }

    fun reconnectGroqApi() {
        val existing = apiKeyStore.getKey(ApiProviderKey.GROQ).orEmpty()
        if (existing.isBlank()) {
            _toastBanner.value = "সংরক্ষিত Groq API Key পাওয়া যায়নি।"
            return
        }
        connectGroqApi(existing)
    }

    fun disconnectGroqApi() {
        scope.launch {
            apiKeyStore.clearKey(ApiProviderKey.GROQ)
            refreshMaskedKeyStates()
            settingsRepo.clearGroqConnectionMetadata()
            aiEngine.disconnectGroq()
            firebaseManager.syncSettings(settingsRepo.settingsFlow.first())
            _toastBanner.value = "Groq API সংযোগ বিচ্ছিন্ন করা হয়েছে।"
        }
    }

    fun refreshGroqModels() {
        scope.launch {
            val res = aiEngine.refreshGroqModels(settings.value.groqModelId)
            res.onSuccess { infos ->
                val ids = infos.map { it.id }
                val chosen = aiDiagnostics.value.groqDetectedModel.ifBlank { ids.firstOrNull().orEmpty() }
                settingsRepo.saveGroqConnectionMetadata(
                    selectedModelId = chosen,
                    availableModels = ids,
                    connected = true
                )
                _toastBanner.value = "${ids.size}টি Groq মডেল রিফ্রেশ হয়েছে"
            }.onFailure { err ->
                _toastBanner.value = err.localizedMessage ?: "Groq মডেল তালিকা আনা যায়নি।"
            }
        }
    }

    fun connectOptionalAiApi(
        rawKey: String,
        preset: OptionalProviderPreset,
        providerName: String,
        baseUrl: String,
        protocol: OptionalAiProtocol,
        manualModelId: String
    ) {
        val keyToUse = rawKey.trim().ifBlank { apiKeyStore.getKey(ApiProviderKey.OPTIONAL_AI).orEmpty() }
        if (keyToUse.length < 8) {
            _toastBanner.value = "অনুগ্রহ করে সঠিক Optional AI API Key দিন।"
            return
        }
        scope.launch {
            val res = aiEngine.connectOptionalAi(
                apiKeyOverride = keyToUse,
                preset = preset,
                providerName = providerName,
                baseUrl = baseUrl,
                protocolOverride = protocol,
                manualModelId = manualModelId,
                preferredModelId = settings.value.optionalModelId
            )
            res.onSuccess { conn ->
                apiKeyStore.saveKey(ApiProviderKey.OPTIONAL_AI, keyToUse)
                refreshMaskedKeyStates()
                settingsRepo.saveOptionalConnectionMetadata(
                    preset = conn.preset,
                    providerName = conn.providerName,
                    baseUrl = conn.baseUrl,
                    protocol = conn.protocol,
                    selectedModelId = conn.selectedModel,
                    availableModels = conn.availableModels.map { it.id },
                    modelsApiSupported = conn.modelsApiSupported,
                    connected = true
                )
                firebaseManager.syncSettings(settingsRepo.settingsFlow.first())
                _toastBanner.value = "${conn.providerName} সংযুক্ত: ${conn.selectedModel}"
            }.onFailure { err ->
                _toastBanner.value = err.localizedMessage ?: "Optional AI সংযোগ ব্যর্থ হয়েছে।"
            }
        }
    }

    fun reconnectOptionalAiApi(
        preset: OptionalProviderPreset,
        providerName: String,
        baseUrl: String,
        protocol: OptionalAiProtocol,
        manualModelId: String
    ) {
        val existing = apiKeyStore.getKey(ApiProviderKey.OPTIONAL_AI).orEmpty()
        if (existing.isBlank()) {
            _toastBanner.value = "সংরক্ষিত Optional AI API Key পাওয়া যায়নি।"
            return
        }
        connectOptionalAiApi(existing, preset, providerName, baseUrl, protocol, manualModelId)
    }

    fun disconnectOptionalAiApi() {
        scope.launch {
            apiKeyStore.clearKey(ApiProviderKey.OPTIONAL_AI)
            refreshMaskedKeyStates()
            settingsRepo.clearOptionalConnectionMetadata()
            aiEngine.disconnectOptionalAi()
            firebaseManager.syncSettings(settingsRepo.settingsFlow.first())
            _toastBanner.value = "Optional AI সংযোগ বিচ্ছিন্ন করা হয়েছে।"
        }
    }

    fun refreshOptionalModels() {
        scope.launch {
            val cur = settings.value
            val res = aiEngine.refreshOptionalModels(cur)
            res.onSuccess { list ->
                val chosen = aiDiagnostics.value.optionalDetectedModel.ifBlank {
                    list.firstOrNull()?.id.orEmpty()
                }
                settingsRepo.saveOptionalConnectionMetadata(
                    preset = cur.optionalProviderPreset,
                    providerName = cur.effectiveOptionalProviderLabel(),
                    baseUrl = cur.effectiveOptionalBaseUrl(),
                    protocol = cur.optionalProtocol,
                    selectedModelId = chosen,
                    availableModels = list.map { it.id },
                    modelsApiSupported = true,
                    connected = cur.optionalConnectedMeta
                )
                _toastBanner.value = "${list.size}টি মডেল রিফ্রেশ হয়েছে"
            }.onFailure { err ->
                _toastBanner.value = err.localizedMessage ?: "মডেল তালিকা রিফ্রেশ করা যায়নি।"
            }
        }
    }

    fun updateOptionalEnabled(enabled: Boolean) {
        scope.launch {
            settingsRepo.setOptionalEnabled(enabled)
        }
    }

    fun selectOptionalModel(modelId: String) {
        scope.launch {
            val clean = modelId.trim()
            settingsRepo.setOptionalModelId(clean)
            aiEngine.selectOptionalModelDiagnostics(clean, settings.value.effectiveOptionalProviderLabel())
            firebaseManager.syncSettings(settingsRepo.settingsFlow.first())
            _toastBanner.value = "Optional AI মডেল নির্ধারিত: $clean"
        }
    }

    fun updateOptionalConfigDraft(
        preset: OptionalProviderPreset,
        providerName: String,
        baseUrl: String,
        protocol: OptionalAiProtocol
    ) {
        scope.launch {
            settingsRepo.updateOptionalConfigDraft(preset, providerName, baseUrl, protocol)
        }
    }

    fun testOptionalConnection() {
        scope.launch {
            val res = aiEngine.testOptionalConnection(settings.value)
            _toastBanner.value = res.getOrElse { it.localizedMessage ?: "Optional AI পরীক্ষা ব্যর্থ" }
        }
    }

    fun connectCartesiaApi(rawKey: String) {
        val trimmed = rawKey.trim()
        if (trimmed.length < 8) {
            _toastBanner.value = "অনুগ্রহ করে সঠিক Cartesia API Key দিন।"
            return
        }
        scope.launch {
            val cur = settings.value
            val res = voiceEngine.connectCartesia(
                apiKeyOverride = trimmed,
                preferredVoiceId = cur.cartesiaDefaultVoiceId,
                preferredModelId = cur.cartesiaTtsModelId
            )
            res.onSuccess { det ->
                apiKeyStore.saveKey(ApiProviderKey.CARTESIA, trimmed)
                refreshMaskedKeyStates()
                settingsRepo.saveCartesiaConnectionMetadata(
                    voiceId = det.selectedVoice.voiceId,
                    voiceName = det.selectedVoice.name,
                    ttsModelId = det.selectedTtsModelId,
                    availableTtsModels = det.availableTtsModels,
                    connected = true
                )
                _toastBanner.value = "Cartesia সংযুক্ত: ${det.selectedVoice.name} (${det.selectedTtsModelId})"
            }.onFailure { err ->
                _toastBanner.value = err.localizedMessage ?: "Cartesia API সংযোগ ব্যর্থ হয়েছে।"
            }
        }
    }

    fun reconnectCartesiaApi() {
        val existing = apiKeyStore.getKey(ApiProviderKey.CARTESIA).orEmpty()
        if (existing.isBlank()) {
            _toastBanner.value = "সংরক্ষিত Cartesia API Key পাওয়া যায়নি।"
            return
        }
        connectCartesiaApi(existing)
    }

    fun disconnectCartesiaApi() {
        scope.launch {
            apiKeyStore.clearKey(ApiProviderKey.CARTESIA)
            refreshMaskedKeyStates()
            voiceEngine.disconnectCartesia()
            settingsRepo.clearCartesiaConnectionMetadata()
            _toastBanner.value = "Cartesia API সংযোগ বিচ্ছিন্ন করা হয়েছে।"
        }
    }

    fun selectCartesiaTtsModel(modelId: String) {
        scope.launch {
            settingsRepo.setCartesiaTtsModelId(modelId)
            _toastBanner.value = "Cartesia TTS মডেল নির্বাচিত: $modelId"
        }
    }

    fun connectElevenLabsApi(rawKey: String) {
        val trimmed = rawKey.trim().ifBlank { apiKeyStore.getKey(ApiProviderKey.ELEVENLABS) }
        if (trimmed.length < 8) {
            _toastBanner.value = "অনুগ্রহ করে সঠিক ElevenLabs API Key দিন।"
            return
        }
        scope.launch {
            val cur = settings.value
            val res = voiceEngine.connectElevenLabs(
                apiKeyOverride = trimmed,
                preferredVoiceId = cur.elevenLabsVoiceId,
                preferredModelId = cur.elevenLabsModelId
            )
            res.onSuccess { det ->
                apiKeyStore.saveKey(ApiProviderKey.ELEVENLABS, trimmed)
                refreshMaskedKeyStates()
                settingsRepo.saveElevenLabsConnectionMetadata(
                    voiceId = det.selectedVoice.voiceId,
                    voiceName = det.selectedVoice.name,
                    modelId = cur.elevenLabsModelId,
                    connected = true
                )
                _toastBanner.value = "ElevenLabs সংযুক্ত: ${det.selectedVoice.name}"
            }.onFailure { err ->
                _toastBanner.value = err.localizedMessage ?: "ElevenLabs API সংযোগ ব্যর্থ হয়েছে।"
            }
        }
    }

    fun reconnectElevenLabsApi() {
        val existing = apiKeyStore.getKey(ApiProviderKey.ELEVENLABS).orEmpty()
        if (existing.isBlank()) {
            _toastBanner.value = "সংরক্ষিত ElevenLabs API Key পাওয়া যায়নি।"
            return
        }
        connectElevenLabsApi(existing)
    }

    fun disconnectElevenLabsApi() {
        scope.launch {
            apiKeyStore.clearKey(ApiProviderKey.ELEVENLABS)
            refreshMaskedKeyStates()
            voiceEngine.disconnectElevenLabs()
            settingsRepo.clearElevenLabsConnectionMetadata()
            _toastBanner.value = "ElevenLabs API সংযোগ বিচ্ছিন্ন করা হয়েছে।"
        }
    }

    fun selectElevenLabsVoice(voice: ElevenLabsVoiceInfo) {
        scope.launch {
            settingsRepo.setElevenLabsVoice(voice.voiceId, voice.name)
            _toastBanner.value = "ElevenLabs ভয়েস নির্বাচিত: ${voice.name}"
        }
    }

    fun previewElevenLabsVoice(voiceId: String? = null) {
        val targetId = (voiceId ?: settings.value.elevenLabsVoiceId).trim()
        val sample = "হ্যালো, আমি আয়রা। এটি ElevenLabs বাংলা ভয়েস নমুনা।"
        sessionState.startSession()
        voiceEngine.speak(
            text = sample,
            languageTag = "bn",
            preferredVoiceName = settings.value.preferredVoiceName,
            preferredCartesiaVoiceId = settings.value.effectiveCartesiaVoiceId(),
            ttsModelId = settings.value.cartesiaTtsModelId,
            isCustomVoiceActive = settings.value.isCustomVoiceActive,
            speechSpeed = settings.value.voiceSpeed,
            allowRepeat = true,
            preferredTtsProvider = TtsProviderType.ELEVENLABS,
            preferredElevenLabsVoiceId = targetId,
            elevenLabsModelId = settings.value.elevenLabsModelId
        )
    }

    fun updateTtsProviderType(provider: TtsProviderType) {
        scope.launch {
            settingsRepo.setTtsProviderType(provider)
            _toastBanner.value = "প্রাথমিক ভয়েস ইঞ্জিন: ${provider.label}"
        }
    }

    fun updateOpenRouterModelSlots(primary: String, secondary: String, backup: String) {
        scope.launch {
            settingsRepo.setOpenRouterModelSlots(primary, secondary, backup)
            if (primary.isNotBlank()) {
                aiEngine.selectDedicatedProviderModelDiagnostics(AiProviderType.OPENROUTER, primary)
            }
            firebaseManager.syncSettings(settingsRepo.settingsFlow.first())
            _toastBanner.value = "OpenRouter মডেল স্লট সংরক্ষিত হয়েছে।"
        }
    }

    fun updateOpenRouterPaidSwitchApproved(approved: Boolean) {
        scope.launch {
            settingsRepo.setOpenRouterPaidSwitchApproved(approved)
            _toastBanner.value = if (approved) {
                "ব্যালেন্স থাকলে OpenRouter পেইড ফলব্যাক অনুমোদিত"
            } else {
                "OpenRouter ফ্রি-সুরক্ষা মোড চালু"
            }
        }
    }

    fun updateResponseStyle(style: ResponseStyle) {
        scope.launch {
            settingsRepo.setResponseStyle(style)
            firebaseManager.syncSettings(settingsRepo.settingsFlow.first())
        }
    }

    fun updateLanguagePreference(pref: LanguagePreference) {
        scope.launch {
            settingsRepo.setLanguagePreference(pref)
            firebaseManager.syncSettings(settingsRepo.settingsFlow.first())
        }
    }

    fun updateAutoSpeak(enabled: Boolean) {
        scope.launch {
            settingsRepo.setAutoSpeak(enabled)
        }
    }

    fun updatePreferredName(name: String) {
        scope.launch {
            settingsRepo.setUserPreferredName(name)
            firebaseManager.syncSettings(settingsRepo.settingsFlow.first())
            _toastBanner.value = "আপনার নাম সংরক্ষণ করা হয়েছে।"
        }
    }

    fun updatePreferredVoice(voiceName: String) {
        scope.launch {
            settingsRepo.setPreferredVoiceName(voiceName)
        }
    }

    fun updateGreetingEnabled(enabled: Boolean) {
        scope.launch {
            settingsRepo.setGreetingEnabled(enabled)
        }
    }

    fun updateTrustedWhatsAppSend(enabled: Boolean) {
        scope.launch {
            settingsRepo.setTrustedWhatsAppSend(enabled)
        }
    }

    fun updatePrimaryAiProvider(provider: AiProviderType) {
        scope.launch {
            settingsRepo.setPrimaryAiProvider(provider)
            firebaseManager.syncSettings(settingsRepo.settingsFlow.first())
            _toastBanner.value = "প্রাথমিক AI প্রোভাইডার: ${provider.label}"
        }
    }

    fun updateFallbackAiProvider(provider: AiProviderType?) {
        scope.launch {
            settingsRepo.setFallbackAiProvider(provider)
            firebaseManager.syncSettings(settingsRepo.settingsFlow.first())
            _toastBanner.value = "ব্যাকআপ AI: ${provider?.label ?: "বন্ধ"}"
        }
    }

    fun updateGeminiEnabled(enabled: Boolean) {
        scope.launch {
            settingsRepo.setGeminiEnabled(enabled)
            firebaseManager.syncSettings(settingsRepo.settingsFlow.first())
        }
    }

    fun updateGroqEnabled(enabled: Boolean) {
        scope.launch {
            settingsRepo.setGroqEnabled(enabled)
            firebaseManager.syncSettings(settingsRepo.settingsFlow.first())
        }
    }

    fun updateGroqModelId(modelId: String) {
        scope.launch {
            val clean = modelId.trim()
            settingsRepo.setGroqModelId(clean)
            aiEngine.selectGroqModelDiagnostics(clean)
            firebaseManager.syncSettings(settingsRepo.settingsFlow.first())
            _toastBanner.value = "Groq মডেল নির্ধারিত হয়েছে: $clean"
        }
    }

    fun testGeminiConnection() {
        scope.launch {
            val res = aiEngine.testGeminiConnection(settings.value)
            _toastBanner.value = res.getOrElse { it.localizedMessage ?: "Gemini পরীক্ষা ব্যর্থ" }
        }
    }

    fun testGroqConnection() {
        scope.launch {
            val res = aiEngine.testGroqConnection(settings.value.groqModelId)
            _toastBanner.value = res.getOrElse { it.localizedMessage ?: "Groq পরীক্ষা ব্যর্থ" }
        }
    }

    fun updateAiRoutingMode(mode: AiRoutingMode) {
        scope.launch {
            settingsRepo.setAiRoutingMode(mode)
            firebaseManager.syncSettings(settingsRepo.settingsFlow.first())
            _toastBanner.value = "AI রাউটিং মোড: ${mode.label}"
        }
    }

    fun moveManualPriority(provider: AiProviderType, moveUp: Boolean) {
        scope.launch {
            val currentOrder = settings.value.manualPriorityOrder.toMutableList()
            val idx = currentOrder.indexOf(provider)
            if (idx < 0) return@launch
            val targetIdx = if (moveUp) idx - 1 else idx + 1
            if (targetIdx !in currentOrder.indices) return@launch
            currentOrder[idx] = currentOrder[targetIdx].also { currentOrder[targetIdx] = currentOrder[idx] }
            settingsRepo.setManualPriorityOrder(currentOrder)
            firebaseManager.syncSettings(settingsRepo.settingsFlow.first())
        }
    }

    private fun apiKeyForProvider(provider: AiProviderType): ApiProviderKey = when (provider) {
        AiProviderType.GEMINI -> ApiProviderKey.GEMINI
        AiProviderType.GROQ -> ApiProviderKey.GROQ
        AiProviderType.OPENROUTER -> ApiProviderKey.OPENROUTER
        AiProviderType.AIMLAPI -> ApiProviderKey.AIMLAPI
        AiProviderType.OPENAI -> ApiProviderKey.OPENAI
        AiProviderType.ZAI -> ApiProviderKey.ZAI
        AiProviderType.OPTIONAL -> ApiProviderKey.OPTIONAL_AI
    }

    fun updateDedicatedProviderEnabled(provider: AiProviderType, enabled: Boolean) {
        scope.launch {
            settingsRepo.setDedicatedProviderEnabled(provider, enabled)
            firebaseManager.syncSettings(settingsRepo.settingsFlow.first())
            _toastBanner.value = "${provider.label}: ${if (enabled) "চালু" else "বন্ধ"}"
        }
    }

    fun saveDedicatedProviderApiKeyOnly(provider: AiProviderType, rawKey: String) {
        val trimmed = rawKey.trim()
        if (trimmed.length < 8) {
            _toastBanner.value = "অনুগ্রহ করে সঠিক ${provider.label} API Key দিন।"
            return
        }
        apiKeyStore.saveKey(apiKeyForProvider(provider), trimmed)
        refreshMaskedKeyStates()
        _toastBanner.value = "${provider.label} API Key নিরাপদে সংরক্ষিত হয়েছে।"
    }

    fun connectDedicatedProviderApi(provider: AiProviderType, rawKey: String) {
        when (provider) {
            AiProviderType.GEMINI -> connectGeminiApi(rawKey)
            AiProviderType.GROQ -> connectGroqApi(rawKey)
            AiProviderType.OPTIONAL -> _toastBanner.value = "Optional AI কার্ড থেকে সংযুক্ত করুন।"
            AiProviderType.OPENROUTER, AiProviderType.AIMLAPI, AiProviderType.OPENAI, AiProviderType.ZAI -> {
                val trimmed = rawKey.trim().ifBlank { apiKeyStore.getKey(apiKeyForProvider(provider)) }
                if (trimmed.length < 8) {
                    _toastBanner.value = "অনুগ্রহ করে সঠিক ${provider.label} API Key দিন।"
                    return
                }
                scope.launch {
                    val res = aiEngine.connectDedicatedOpenAiProvider(
                        provider = provider,
                        apiKeyOverride = trimmed,
                        preferredModelId = settings.value.effectiveModelIdFor(provider)
                    )
                    res.onSuccess { conn ->
                        apiKeyStore.saveKey(apiKeyForProvider(provider), trimmed)
                        refreshMaskedKeyStates()
                        settingsRepo.saveDedicatedProviderConnectionMetadata(
                            provider = provider,
                            selectedModelId = conn.selectedModel,
                            availableModels = conn.availableModels,
                            connected = true
                        )
                        if (provider == AiProviderType.OPENROUTER && conn.openRouterModels.isNotEmpty()) {
                            val freeIds = conn.openRouterModels.filter { it.isFree }.map { it.id }
                            settingsRepo.saveOpenRouterDiscoveryMetadata(
                                selectedModelId = conn.selectedModel,
                                secondaryModelId = settings.value.openRouterSecondaryModelId.ifBlank {
                                    freeIds.firstOrNull { it != conn.selectedModel }.orEmpty()
                                },
                                backupModelId = settings.value.openRouterBackupModelId.ifBlank {
                                    freeIds.filter { it != conn.selectedModel }.getOrNull(1).orEmpty()
                                },
                                availableModels = conn.availableModels,
                                freeModels = freeIds,
                                connected = true
                            )
                        }
                        firebaseManager.syncSettings(settingsRepo.settingsFlow.first())
                        _toastBanner.value = "${provider.label} সংযুক্ত: ${conn.selectedModel}"
                    }.onFailure { err ->
                        _toastBanner.value = err.localizedMessage ?: "${provider.label} সংযোগ ব্যর্থ হয়েছে।"
                    }
                }
            }
        }
    }

    fun testDedicatedProviderConnection(provider: AiProviderType) {
        scope.launch {
            val res = aiEngine.testDedicatedProviderConnection(provider, settings.value)
            _toastBanner.value = res.getOrElse { it.localizedMessage ?: "${provider.label} পরীক্ষা ব্যর্থ" }
        }
    }

    fun refreshDedicatedProviderModels(provider: AiProviderType) {
        when (provider) {
            AiProviderType.GEMINI -> refreshGeminiModels()
            AiProviderType.GROQ -> refreshGroqModels()
            AiProviderType.OPTIONAL -> refreshOptionalModels()
            AiProviderType.OPENROUTER, AiProviderType.AIMLAPI, AiProviderType.OPENAI, AiProviderType.ZAI -> {
                scope.launch {
                    val res = aiEngine.refreshDedicatedProviderModels(provider, settings.value.effectiveModelIdFor(provider))
                    res.onSuccess { models ->
                        val chosen = aiDiagnostics.value.providerStatuses[provider]?.selectedModel
                            .orEmpty()
                            .ifBlank { models.firstOrNull().orEmpty() }
                        settingsRepo.saveDedicatedProviderConnectionMetadata(
                            provider = provider,
                            selectedModelId = chosen,
                            availableModels = models,
                            connected = true
                        )
                        if (provider == AiProviderType.OPENROUTER) {
                            val infos = aiDiagnostics.value.openRouterModelInfos
                            val freeIds = infos.filter { it.isFree }.map { it.id }
                                .ifEmpty { models.filter { OpenAiCompatibleProviderClient.isFreeTierModel(AiProviderType.OPENROUTER, it) } }
                            settingsRepo.saveOpenRouterDiscoveryMetadata(
                                selectedModelId = chosen,
                                secondaryModelId = settings.value.openRouterSecondaryModelId.ifBlank {
                                    freeIds.firstOrNull { it != chosen }.orEmpty()
                                },
                                backupModelId = settings.value.openRouterBackupModelId.ifBlank {
                                    freeIds.filter { it != chosen }.getOrNull(1).orEmpty()
                                },
                                availableModels = models,
                                freeModels = freeIds,
                                connected = true
                            )
                        }
                        _toastBanner.value = "${models.size}টি ${provider.label} মডেল পাওয়া গেছে"
                    }.onFailure { err ->
                        _toastBanner.value = err.localizedMessage ?: "${provider.label} মডেল তালিকা আনা যায়নি।"
                    }
                }
            }
        }
    }

    fun selectDedicatedProviderModel(provider: AiProviderType, modelId: String) {
        val clean = modelId.trim()
        if (clean.isBlank()) return
        when (provider) {
            AiProviderType.GEMINI -> selectGeminiModel(clean)
            AiProviderType.GROQ -> updateGroqModelId(clean)
            AiProviderType.OPTIONAL -> selectOptionalModel(clean)
            AiProviderType.OPENROUTER, AiProviderType.AIMLAPI, AiProviderType.OPENAI, AiProviderType.ZAI -> {
                scope.launch {
                    settingsRepo.setDedicatedProviderModelId(provider, clean)
                    aiEngine.selectDedicatedProviderModelDiagnostics(provider, clean)
                    firebaseManager.syncSettings(settingsRepo.settingsFlow.first())
                    _toastBanner.value = "${provider.label} মডেল নির্ধারিত: $clean"
                }
            }
        }
    }

    fun disconnectDedicatedProviderApi(provider: AiProviderType) {
        when (provider) {
            AiProviderType.GEMINI -> disconnectGeminiApi()
            AiProviderType.GROQ -> disconnectGroqApi()
            AiProviderType.OPTIONAL -> disconnectOptionalAiApi()
            AiProviderType.OPENROUTER, AiProviderType.AIMLAPI, AiProviderType.OPENAI, AiProviderType.ZAI -> {
                scope.launch {
                    apiKeyStore.clearKey(apiKeyForProvider(provider))
                    refreshMaskedKeyStates()
                    settingsRepo.clearDedicatedProviderConnectionMetadata(provider)
                    aiEngine.disconnectDedicatedProvider(provider)
                    firebaseManager.syncSettings(settingsRepo.settingsFlow.first())
                    _toastBanner.value = "${provider.label} API সংযোগ বিচ্ছিন্ন করা হয়েছে।"
                }
            }
        }
    }

    // --- Independent Backup OpenRouter AI (Second API Key + Independent Model Picker) ---
    fun updateBackupOpenRouterEnabled(enabled: Boolean) {
        scope.launch {
            settingsRepo.setOpenRouterBackupKeyEnabled(enabled)
            firebaseManager.syncSettings(settingsRepo.settingsFlow.first())
            _toastBanner.value = "Backup OpenRouter AI: ${if (enabled) "চালু" else "বন্ধ"}"
        }
    }

    fun updateBackupOpenRouterPaidSwitchApproved(approved: Boolean) {
        scope.launch {
            settingsRepo.setOpenRouterBackupKeyPaidSwitchApproved(approved)
            _toastBanner.value = if (approved) {
                "Backup OpenRouter-এ ব্যালেন্স থাকলে পেইড মডেল অনুমোদিত"
            } else {
                "Backup OpenRouter ফ্রি-সুরক্ষা মোড চালু"
            }
        }
    }

    fun saveBackupOpenRouterKeyOnly(rawKey: String) {
        val trimmed = rawKey.trim()
        if (trimmed.length < 8) {
            _toastBanner.value = "অনুগ্রহ করে সঠিক Backup OpenRouter API Key দিন।"
            return
        }
        apiKeyStore.saveKey(ApiProviderKey.OPENROUTER_BACKUP, trimmed)
        refreshMaskedKeyStates()
        _toastBanner.value = "Backup OpenRouter API Key নিরাপদে সংরক্ষিত হয়েছে।"
    }

    fun connectBackupOpenRouterApi(rawKey: String) {
        val trimmed = rawKey.trim().ifBlank { apiKeyStore.getKey(ApiProviderKey.OPENROUTER_BACKUP).orEmpty() }
        if (trimmed.length < 8) {
            _toastBanner.value = "অনুগ্রহ করে সঠিক Backup OpenRouter API Key দিন।"
            return
        }
        scope.launch {
            val res = aiEngine.connectBackupOpenRouter(
                apiKeyOverride = trimmed,
                preferredModelId = settings.value.openRouterBackupKeyModelId
            )
            res.onSuccess { conn ->
                apiKeyStore.saveKey(ApiProviderKey.OPENROUTER_BACKUP, trimmed)
                refreshMaskedKeyStates()
                val freeIds = conn.openRouterModels.filter { it.isFree }.map { it.id }
                settingsRepo.saveOpenRouterBackupKeyDiscoveryMetadata(
                    selectedModelId = conn.selectedModel,
                    availableModels = conn.availableModels,
                    freeModels = freeIds,
                    connected = true
                )
                firebaseManager.syncSettings(settingsRepo.settingsFlow.first())
                _toastBanner.value = "Backup OpenRouter সংযুক্ত: ${conn.selectedModel}"
            }.onFailure { err ->
                _toastBanner.value = err.localizedMessage ?: "Backup OpenRouter সংযোগ ব্যর্থ হয়েছে।"
            }
        }
    }

    fun testBackupOpenRouterConnection() {
        scope.launch {
            val res = aiEngine.testBackupOpenRouterConnection(settings.value)
            _toastBanner.value = res.getOrElse { it.localizedMessage ?: "Backup OpenRouter পরীক্ষা ব্যর্থ" }
        }
    }

    fun refreshBackupOpenRouterModels() {
        scope.launch {
            val res = aiEngine.refreshBackupOpenRouterModels(settings.value.openRouterBackupKeyModelId)
            res.onSuccess { models ->
                val infos = aiDiagnostics.value.openRouterBackupModelInfos
                val freeIds = infos.filter { it.isFree }.map { it.id }
                    .ifEmpty { models.filter { OpenAiCompatibleProviderClient.isFreeTierModel(AiProviderType.OPENROUTER, it) } }
                val chosen = aiDiagnostics.value.openRouterBackupSelectedModel.ifBlank { models.firstOrNull().orEmpty() }
                settingsRepo.saveOpenRouterBackupKeyDiscoveryMetadata(
                    selectedModelId = chosen,
                    availableModels = models,
                    freeModels = freeIds,
                    connected = true
                )
                _toastBanner.value = "${models.size}টি Backup OpenRouter মডেল পাওয়া গেছে"
            }.onFailure { err ->
                _toastBanner.value = err.localizedMessage ?: "Backup OpenRouter মডেল তালিকা আনা যায়নি।"
            }
        }
    }

    fun selectBackupOpenRouterModel(modelId: String) {
        val clean = modelId.trim()
        if (clean.isBlank()) return
        scope.launch {
            settingsRepo.setOpenRouterBackupKeyModelId(clean)
            aiEngine.selectBackupOpenRouterModelDiagnostics(clean)
            firebaseManager.syncSettings(settingsRepo.settingsFlow.first())
            _toastBanner.value = "Backup OpenRouter মডেল নির্ধারিত: $clean"
        }
    }

    fun disconnectBackupOpenRouterApi() {
        scope.launch {
            apiKeyStore.clearKey(ApiProviderKey.OPENROUTER_BACKUP)
            refreshMaskedKeyStates()
            settingsRepo.clearOpenRouterBackupKeyConnection()
            aiEngine.disconnectBackupOpenRouter()
            firebaseManager.syncSettings(settingsRepo.settingsFlow.first())
            _toastBanner.value = "Backup OpenRouter সংযোগ বিচ্ছিন্ন করা হয়েছে।"
        }
    }

    // --- Independent API Key Groups (1..6) for OpenRouter, Gemini, Groq ---
    fun addApiKeyGroup() {
        scope.launch {
            val newId = settingsRepo.addApiGroupSlot()
            refreshMaskedKeyStates()
            _toastBanner.value = "API KEY বিভাগ $newId যুক্ত করা হয়েছে (খালি ও স্বাধীন)।"
        }
    }

    fun activateApiKeyGroup(groupId: Int) {
        scope.launch {
            val clamped = groupId.coerceIn(1, ApiKeyStore.MAX_API_GROUPS)
            settingsRepo.setActiveApiGroup(clamped)
            val updated = settingsRepo.settingsFlow.first()
            aiEngine.syncDiagnosticsWithActiveGroup(updated)
            refreshMaskedKeyStates()
            _toastBanner.value = "API KEY বিভাগ $clamped সক্রিয় করা হয়েছে।"
        }
    }

    fun updateGroupProviderEnabled(groupId: Int, provider: SharedAiProvider, enabled: Boolean) {
        scope.launch {
            settingsRepo.setGroupProviderEnabled(groupId, provider, enabled)
            val updated = settingsRepo.settingsFlow.first()
            if (groupId == updated.activeApiGroupId) {
                aiEngine.restorePersistedConnections(updated)
            }
            _toastBanner.value = "বিভাগ $groupId • ${provider.label}: ${if (enabled) "চালু" else "বন্ধ"}"
        }
    }

    fun saveGroupProviderKeyOnly(groupId: Int, provider: SharedAiProvider, rawKey: String) {
        val trimmed = rawKey.trim()
        if (trimmed.length < 8) {
            _toastBanner.value = "অনুগ্রহ করে সঠিক ${provider.label} API Key দিন।"
            return
        }
        apiKeyStore.saveGroupKey(groupId, provider, trimmed)
        refreshMaskedKeyStates()
        scope.launch {
            val curSlot = settings.value.groupConfigFor(groupId).slotFor(provider)
            settingsRepo.saveGroupProviderConnectionMetadata(
                groupId = groupId,
                provider = provider,
                selectedModelId = curSlot.selectedModelId,
                modelDisplayName = curSlot.modelDisplayName,
                availableModels = curSlot.availableModels,
                freeModels = curSlot.freeModels,
                connected = curSlot.selectedModelId.isNotBlank()
            )
            if (groupId == settings.value.activeApiGroupId) {
                aiEngine.restorePersistedConnections(settingsRepo.settingsFlow.first())
            }
        }
        _toastBanner.value = "বিভাগ $groupId • ${provider.label} API Key নিরাপদে সংরক্ষিত হয়েছে।"
    }

    fun connectGroupProviderApi(groupId: Int, provider: SharedAiProvider, rawKey: String) {
        val clamped = groupId.coerceIn(1, ApiKeyStore.MAX_API_GROUPS)
        val trimmed = rawKey.trim().ifBlank { apiKeyStore.getGroupKey(clamped, provider) }
        if (trimmed.length < 8) {
            _toastBanner.value = "অনুগ্রহ করে সঠিক ${provider.label} API Key দিন।"
            return
        }
        scope.launch {
            val curSlot = settings.value.groupConfigFor(clamped).slotFor(provider)
            val isActive = clamped == settings.value.activeApiGroupId
            val res = aiEngine.connectGroupProvider(
                groupId = clamped,
                provider = provider,
                apiKeyOverride = trimmed,
                preferredModelId = curSlot.selectedModelId,
                isActiveGroup = isActive
            )
            res.onSuccess { conn ->
                apiKeyStore.saveGroupKey(clamped, provider, trimmed)
                refreshMaskedKeyStates()
                val freeIds = conn.openRouterModels.filter { it.isFree }.map { it.id }
                settingsRepo.saveGroupProviderConnectionMetadata(
                    groupId = clamped,
                    provider = provider,
                    selectedModelId = conn.selectedModel,
                    modelDisplayName = conn.selectedModel,
                    availableModels = conn.availableModels,
                    freeModels = freeIds,
                    connected = true
                )
                if (isActive) {
                    aiEngine.restorePersistedConnections(settingsRepo.settingsFlow.first())
                }
                _toastBanner.value = "বিভাগ $clamped • ${provider.label} সংযুক্ত: ${conn.selectedModel}"
            }.onFailure { err ->
                _toastBanner.value = err.localizedMessage ?: "বিভাগ $clamped • ${provider.label} সংযোগ ব্যর্থ হয়েছে।"
            }
        }
    }

    fun testGroupProviderConnection(groupId: Int, provider: SharedAiProvider) {
        scope.launch {
            val res = aiEngine.testGroupProviderConnection(groupId, provider, settings.value)
            _toastBanner.value = res.getOrElse { it.localizedMessage ?: "পরীক্ষা ব্যর্থ" }
        }
    }

    fun refreshGroupProviderModels(groupId: Int, provider: SharedAiProvider) {
        scope.launch {
            val clamped = groupId.coerceIn(1, ApiKeyStore.MAX_API_GROUPS)
            val curSlot = settings.value.groupConfigFor(clamped).slotFor(provider)
            val res = aiEngine.refreshGroupProviderModels(clamped, provider, curSlot.selectedModelId)
            res.onSuccess { models ->
                val chosen = curSlot.selectedModelId.ifBlank { models.firstOrNull().orEmpty() }
                val freeIds = if (provider == SharedAiProvider.OPENROUTER) {
                    models.filter { OpenAiCompatibleProviderClient.isFreeTierModel(AiProviderType.OPENROUTER, it) }
                } else emptyList()
                settingsRepo.saveGroupProviderConnectionMetadata(
                    groupId = clamped,
                    provider = provider,
                    selectedModelId = chosen,
                    modelDisplayName = chosen,
                    availableModels = models,
                    freeModels = freeIds,
                    connected = chosen.isNotBlank()
                )
                _toastBanner.value = "বিভাগ $clamped • ${provider.label}: ${models.size}টি মডেল পাওয়া গেছে"
            }.onFailure { err ->
                _toastBanner.value = err.localizedMessage ?: "মডেল তালিকা আনা যায়নি।"
            }
        }
    }

    fun selectGroupProviderModel(
        groupId: Int,
        provider: SharedAiProvider,
        modelId: String,
        paidApproved: Boolean = false
    ) {
        val clean = modelId.trim()
        if (clean.isBlank()) return
        scope.launch {
            val clamped = groupId.coerceIn(1, ApiKeyStore.MAX_API_GROUPS)
            if (provider == SharedAiProvider.OPENROUTER && paidApproved) {
                settingsRepo.setGroupOpenRouterPaidSwitchApproved(clamped, true)
            }
            settingsRepo.setGroupProviderModelId(clamped, provider, clean, clean)
            if (clamped == settings.value.activeApiGroupId) {
                aiEngine.restorePersistedConnections(settingsRepo.settingsFlow.first())
            }
            _toastBanner.value = "বিভাগ $clamped • ${provider.label} মডেল: $clean"
        }
    }

    fun updateGroupOpenRouterPaidSwitchApproved(groupId: Int, approved: Boolean) {
        scope.launch {
            settingsRepo.setGroupOpenRouterPaidSwitchApproved(groupId, approved)
            _toastBanner.value = if (approved) {
                "বিভাগ $groupId OpenRouter পেইড সুইচ অনুমোদিত"
            } else {
                "বিভাগ $groupId OpenRouter ফ্রি-সুরক্ষা সক্রিয়"
            }
        }
    }

    fun disconnectGroupProviderApi(groupId: Int, provider: SharedAiProvider) {
        scope.launch {
            val clamped = groupId.coerceIn(1, ApiKeyStore.MAX_API_GROUPS)
            apiKeyStore.clearGroupKey(clamped, provider)
            settingsRepo.clearGroupProviderConnectionMetadata(clamped, provider)
            refreshMaskedKeyStates()
            val updated = settingsRepo.settingsFlow.first()
            if (clamped == updated.activeApiGroupId) {
                aiEngine.restorePersistedConnections(updated)
            }
            _toastBanner.value = "বিভাগ $clamped • ${provider.label} সংযোগ বিচ্ছিন্ন হয়েছে।"
        }
    }

    fun updateScreenVisionCloudConsent(granted: Boolean) {
        scope.launch {
            settingsRepo.setScreenVisionCloudConsentGranted(granted)
            _toastBanner.value = if (granted) {
                "Cloud Screen Vision সম্মতি চালু হয়েছে।"
            } else {
                "Cloud Screen Vision সম্মতি বন্ধ করা হয়েছে (শুধু Accessibility/OCR ব্যবহৃত হবে)।"
            }
        }
    }

    fun updateShizukuModuleEnabled(enabled: Boolean) {
        scope.launch {
            settingsRepo.setShizukuModuleEnabled(enabled)
            _shizukuStatus.value = shizukuModule.probeStatus(enabled)
            _toastBanner.value = if (enabled) {
                "ঐচ্ছিক Shizuku মডিউল সক্ষম করা হয়েছে।"
            } else {
                "ঐচ্ছিক Shizuku মডিউল বন্ধ রাখা হয়েছে।"
            }
        }
    }

    fun openShizukuApp() {
        val intent = shizukuModule.buildOpenShizukuAppIntent()
        if (intent != null) {
            runCatching { appContext.startActivity(intent) }
        } else {
            _toastBanner.value = "এই ফোনে Shizuku অ্যাপ ইনস্টল নেই (সম্পূর্ণ ঐচ্ছিক)।"
        }
    }

    fun updateSilentModeEnabled(enabled: Boolean) {
        if (enabled) enterSilentMode() else exitSilentMode()
    }

    fun updateProactiveScreenAwareness(enabled: Boolean) {
        scope.launch {
            settingsRepo.setProactiveScreenAwarenessEnabled(enabled)
            if (enabled) {
                scheduleIdleScreenCheck(ScreenEngine.currentForegroundPackage().orEmpty())
            } else {
                proactiveIdleJob?.cancel()
                emptyScreenTracker.reset()
            }
        }
    }

    private fun scheduleIdleScreenCheck(packageName: String) {
        proactiveIdleJob?.cancel()
        val st = settings.value
        val snap = sessionState.snapshot.value
        if (!st.proactiveScreenAwarenessEnabled || st.silentModeEnabled ||
            snap.phase == AssistantPhase.SLEEPING || snap.shutdownComplete
        ) {
            return
        }
        proactiveIdleJob = scope.launch {
            delay(ScreenUnderstandingEngine.EmptyScreenAwarenessTracker.NO_VISIBLE_CONTENT_DELAY_MS)
            val curSettings = settings.value
            val curSnap = sessionState.snapshot.value
            val inactiveOrSilent = curSettings.silentModeEnabled ||
                curSnap.phase == AssistantPhase.SLEEPING ||
                curSnap.phase == AssistantPhase.SHUTDOWN ||
                curSnap.shutdownComplete
            if (!curSettings.proactiveScreenAwarenessEnabled || !curSettings.screenAssistanceEnabled ||
                inactiveOrSilent ||
                curSnap.phase in setOf(
                    AssistantPhase.LISTENING,
                    AssistantPhase.THINKING,
                    AssistantPhase.SPEAKING,
                    AssistantPhase.EXECUTING
                ) || _isThinking.value || curSnap.isTaskRunning
            ) {
                return@launch
            }

            val canInspect = (ScreenEngine.isUserAssistanceEnabled.value && ScreenEngine.isServiceEnabledInSystem.value) ||
                ScreenCaptureManager.isCaptureActive.value
            if (!canInspect) return@launch

            val hasVisibleContent = screenUnderstandingEngine.hasReadableVisibleContentNow()
            val elapsedSinceSpeech = (System.currentTimeMillis() - lastUserInteractionAtMs).coerceAtLeast(0L)
            val emptyAlert = emptyScreenTracker.evaluateEmptyScreenAlert(
                canInspectScreen = canInspect,
                isSilentOrSleeping = inactiveOrSilent,
                screenHasVisibleContent = hasVisibleContent,
                elapsedNoSpeechMs = elapsedSinceSpeech
            )
            if (emptyAlert != null) {
                saveAndSpeakAssistantReply(
                    reply = emptyAlert,
                    languageTag = "bn",
                    actionSummary = "স্ক্রিনে কোনো কন্টেন্ট পাওয়া যায়নি",
                    proactive = true
                )
                return@launch
            }
            if (!hasVisibleContent) return@launch

            val now = System.currentTimeMillis()
            if (packageName == lastProactiveOfferedPkg && (now - lastProactiveOfferAtMs) < 90_000L) {
                return@launch
            }
            val offer = screenUnderstandingEngine.evaluateProactiveScreenOpportunity(
                foregroundPackage = packageName,
                selfPackage = appContext.packageName,
                settings = curSettings
            ) ?: return@launch

            lastProactiveOfferedPkg = packageName
            lastProactiveOfferAtMs = now
            saveAndSpeakAssistantReply(
                reply = offer,
                languageTag = "bn",
                actionSummary = "প্রোঅ্যাক্টিভ স্ক্রিন সহায়তা",
                proactive = true
            )
        }
    }

    fun updateAmbientListeningEnabled(enabled: Boolean) {
        scope.launch {
            if (enabled && !permissionManager.isRuntimeGranted(Manifest.permission.RECORD_AUDIO)) {
                _missingPermissionPrompt.value = MissingPermissionPrompt(
                    Manifest.permission.RECORD_AUDIO,
                    "অ্যাম্বিয়েন্ট লিসেনিং চালু করতে মাইক্রোফোন অনুমতি দিন।"
                )
                return@launch
            }
            settingsRepo.setAmbientListeningEnabled(enabled)
        }
    }

    fun updateHeyAyraWakeWordEnabled(enabled: Boolean) {
        scope.launch {
            if (enabled && !permissionManager.isRuntimeGranted(Manifest.permission.RECORD_AUDIO)) {
                _missingPermissionPrompt.value = MissingPermissionPrompt(
                    Manifest.permission.RECORD_AUDIO,
                    "\"Hey AYRA\" ওয়েক ওয়ার্ডের জন্য মাইক্রোফোন অনুমতি দিন।"
                )
                return@launch
            }
            settingsRepo.setHeyAyraWakeWordEnabled(enabled)
        }
    }

    fun updateLowEndModeOption(option: LowEndModeOption) {
        scope.launch {
            settingsRepo.setLowEndModeOption(option)
            _toastBanner.value = "ডিভাইস মোড: ${option.label}"
        }
    }

    fun updateInterruptPolicy(policy: InterruptPolicy) {
        scope.launch {
            settingsRepo.setInterruptPolicy(policy)
            _toastBanner.value = "ইন্টারাপশন মোড: ${policy.label}"
        }
    }

    fun updateSearchConfig(endpoint: String, apiKey: String, engineId: String) {
        scope.launch {
            settingsRepo.setSearchConfig(endpoint, apiKey, engineId)
            _toastBanner.value = "ওয়েব সার্চ সেটিং সংরক্ষিত হয়েছে।"
        }
    }

    fun openPermissionSettings(kind: PermissionKind) {
        runCatching {
            appContext.startActivity(permissionManager.buildSettingsIntent(kind))
        }.onFailure {
            _toastBanner.value = "এই অনুমতির সিস্টেম সেটিংস খোলা যায়নি।"
        }
    }

    fun openBrowserUrl(url: String) {
        val outcome = actionEngine.openBrowser(url)
        if (outcome is ActionOutcome.Failed) {
            _toastBanner.value = outcome.reason
        }
    }

    private fun resolveDisplayName(uri: Uri): String = resolveFileMetadata(uri).displayName

    fun resolveFileMetadata(uri: Uri): FileMetadataInfo {
        var displayName: String? = null
        var sizeBytes: Long = -1L
        runCatching {
            appContext.contentResolver.query(
                uri,
                arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE),
                null,
                null,
                null
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (nameIdx >= 0 && !cursor.isNull(nameIdx)) {
                        displayName = cursor.getString(nameIdx)?.takeIf { it.isNotBlank() }
                    }
                    val sizeIdx = cursor.getColumnIndex(OpenableColumns.SIZE)
                    if (sizeIdx >= 0 && !cursor.isNull(sizeIdx)) {
                        sizeBytes = cursor.getLong(sizeIdx)
                    }
                }
            }
        }
        val mimeType = runCatching { appContext.contentResolver.getType(uri).orEmpty() }.getOrDefault("")
        val resolvedName = displayName ?: uri.lastPathSegment?.takeIf { it.isNotBlank() } ?: "ফাইল"
        return FileMetadataInfo(
            displayName = resolvedName,
            sizeBytes = sizeBytes,
            mimeType = mimeType
        )
    }

    private fun decodeBitmapFromUri(uri: Uri): Bitmap? {
        return runCatching {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            appContext.contentResolver.openInputStream(uri)?.use { stream ->
                BitmapFactory.decodeStream(stream, null, bounds)
            }
            var sampleSize = 1
            val maxDim = 1024
            while ((bounds.outWidth / sampleSize) > maxDim || (bounds.outHeight / sampleSize) > maxDim) {
                sampleSize *= 2
            }
            val decodeOpts = BitmapFactory.Options().apply {
                inSampleSize = sampleSize
                inPreferredConfig = Bitmap.Config.RGB_565
            }
            appContext.contentResolver.openInputStream(uri)?.use { stream ->
                BitmapFactory.decodeStream(stream, null, decodeOpts)
            }
        }.onFailure { Log.w(TAG, "Failed to decode bitmap", it) }.getOrNull()
    }

    companion object {
        @Suppress("UNUSED_PARAMETER")
        fun detectExplicitLanguageSwitch(rawInput: String): LanguagePreference? {
            // AYRA AI permanent user-facing language is always Bengali
            return null
        }
    }
}
