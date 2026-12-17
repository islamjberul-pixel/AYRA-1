package com.example.ai

import android.graphics.Bitmap
import android.util.Log
import com.example.data.local.ChatMessageEntity
import com.example.data.local.MemoryEntity
import com.example.data.repository.AiProviderType
import com.example.data.repository.AyraSettings
import com.example.data.repository.ResponseStyle
import com.example.security.ApiKeyStore
import com.example.security.SecretRedactor
import com.example.security.SharedAiProvider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withTimeout
import org.json.JSONObject

private const val TAG = "AIEngine"
private const val PRIMARY_TIMEOUT_MS = 24_000L
private const val FALLBACK_TIMEOUT_MS = 30_000L

private val BENGALI_CHAR_REGEX = Regex("[\\u0980-\\u09FF]")

enum class AyraIntentType {
    CHAT,
    OPEN_APP,
    OPEN_YOUTUBE,
    OPEN_BROWSER,
    OPEN_URL,
    OPEN_SETTINGS,
    OPEN_CAMERA,
    DIAL_NUMBER,
    CALL_CONTACT,
    ANSWER_CALL,
    CALL_ANSWER_AND_MESSAGE,
    SEND_SMS,
    WHATSAPP_MESSAGE,
    WHATSAPP_CALL,
    SHARE_LOCATION,
    SET_ALARM,
    CREATE_REMINDER,
    SAVE_MEMORY,
    SAVE_NOTE,
    READ_SCREEN,
    STOP_READING,
    STOP_SCREEN_CAPTURE,
    SCREEN_CLICK,
    SCREEN_TYPE,
    SCREEN_SCROLL,
    SCREEN_BACK,
    TIKTOK_AUTO_SCROLL,
    STOP_TASK,
    READ_NOTIFICATIONS,
    WEB_SEARCH,
    WEATHER_INFO,
    CURRENT_TIME,
    NEWS_INFO,
    DEVICE_INFO,
    CHECK_CONNECTIVITY,
    SELF_SETTING_CONTROL,
    SILENT_MODE,
    SLEEP_MODE,
    FULL_SHUTDOWN,
    SYSTEM_HEALTH_CHECK,
    RESUME_PREVIOUS_TASK,
    SWITCH_AI_MODEL,
    OPEN_GALLERY,
    FIND_PHOTO,
    FIND_VIDEO,
    DELETE_MEDIA
}

data class AyraTurnPlan(
    val intent: AyraIntentType,
    val replyText: String,
    val responseLanguage: String = "bn",
    val targetAppOrContact: String = "",
    val phoneNumber: String = "",
    val messageBody: String = "",
    val urlOrQuery: String = "",
    val alarmHour: Int = -1,
    val alarmMinute: Int = -1,
    val reminderMinutesFromNow: Int = 0,
    val memoryContent: String = "",
    val memoryCategory: String = "general",
    val noteTitle: String = "",
    val noteContent: String = "",
    val screenTargetText: String = "",
    val isGroupChat: Boolean = false,
    val needsClarification: Boolean = false,
    val usedProvider: AiProviderType = AiProviderType.GEMINI,
    val isConversationalChat: Boolean = false
)

sealed interface ProviderHealthStatus {
    data object Ready : ProviderHealthStatus
    data object Checking : ProviderHealthStatus
    data object Unconfigured : ProviderHealthStatus
    data class Connected(val detail: String) : ProviderHealthStatus
    data class Failed(val error: String) : ProviderHealthStatus
}

data class ProviderUiDiagnostics(
    val provider: AiProviderType,
    val health: ProviderHealthStatus = ProviderHealthStatus.Unconfigured,
    val selectedModel: String = "",
    val availableModels: List<String> = emptyList(),
    val lastTestedAt: Long? = null,
    val lastError: String? = null,
    val usageOrCredits: String = OpenAiCompatibleProviderClient.NO_QUOTA_INFO_BN,
    val cooldownUntilMs: Long = 0L,
    val qualityScore: Int = 70,
    val reliabilityScore: Int = 90,
    val avgLatencyMs: Long = 0L
)

data class AiProviderDiagnostics(
    val geminiHealth: ProviderHealthStatus = ProviderHealthStatus.Unconfigured,
    val geminiDetectedModel: String = "",
    val geminiModelDisplayName: String = "",
    val detectedGeminiModels: List<GeminiModelInfo> = emptyList(),
    val geminiLastTestedAt: Long? = null,
    val geminiLastError: String? = null,

    val groqHealth: ProviderHealthStatus = ProviderHealthStatus.Unconfigured,
    val groqDetectedModel: String = "",
    val detectedGroqModels: List<String> = emptyList(),
    val groqLastTestedAt: Long? = null,
    val groqLastError: String? = null,

    val optionalHealth: ProviderHealthStatus = ProviderHealthStatus.Unconfigured,
    val optionalProviderName: String = "",
    val optionalBaseUrl: String = "",
    val optionalProtocol: OptionalAiProtocol = OptionalAiProtocol.OPENAI_COMPATIBLE,
    val optionalDetectedModel: String = "",
    val detectedOptionalModels: List<OptionalModelInfo> = emptyList(),
    val optionalModelsApiSupported: Boolean = true,
    val optionalLastTestedAt: Long? = null,
    val optionalLastError: String? = null,

    val providerStatuses: Map<AiProviderType, ProviderUiDiagnostics> = emptyMap(),
    val openRouterModelInfos: List<OpenRouterModelInfo> = emptyList(),
    val openRouterHasPositiveBalance: Boolean = false,

    val openRouterBackupHealth: ProviderHealthStatus = ProviderHealthStatus.Unconfigured,
    val openRouterBackupSelectedModel: String = "",
    val openRouterBackupAvailableModels: List<String> = emptyList(),
    val openRouterBackupModelInfos: List<OpenRouterModelInfo> = emptyList(),
    val openRouterBackupHasPositiveBalance: Boolean = false,
    val openRouterBackupLastTestedAt: Long? = null,
    val openRouterBackupLastError: String? = null,
    val openRouterBackupUsageOrCredits: String = OpenAiCompatibleProviderClient.NO_QUOTA_INFO_BN,
    val activeRespondingAiRole: RespondingAiRole = RespondingAiRole.PRIMARY,
    val activeApiGroupId: Int = 1,
    val activeDepartment: AiDepartment = AiDepartment.MAIN_BRAIN,

    val lastUsedProvider: AiProviderType? = null,
    val lastAiTestAt: Long? = null,
    val failoverNotice: String? = null,
    val lastFirstTokenLatencyMs: Long = 0L,
    val lastFullResponseLatencyMs: Long = 0L,
    val lastTtsStartLatencyMs: Long = 0L,
    val lastTotalTurnLatencyMs: Long = 0L
)

sealed interface AiTurnOutcome {
    data class PlanSuccess(val plan: AyraTurnPlan) : AiTurnOutcome
    data class Error(
        val message: String,
        val isQuotaOrRateLimit: Boolean = false,
        val isAppCheckOrConfig: Boolean = false,
        val alreadyStreamedPartial: Boolean = false
    ) : AiTurnOutcome
}

class AIEngine(
    val geminiClient: GeminiClient = GeminiClient(),
    val groqClient: GroqClient = GroqClient(),
    val optionalClient: UniversalOptionalAiClient = UniversalOptionalAiClient(),
    val openAiCompatClient: OpenAiCompatibleProviderClient = OpenAiCompatibleProviderClient(),
    val providerManager: MultiAiProviderManager = MultiAiProviderManager(),
    val arbitrationController: DualAiArbitrationController = DualAiArbitrationController(),
    val departmentOrchestrator: AiDepartmentOrchestrator = AiDepartmentOrchestrator(),
    val apiKeyStore: ApiKeyStore? = geminiClient.apiKeyStore
) {

    private val _diagnostics = MutableStateFlow(
        AiProviderDiagnostics(
            geminiHealth = if (geminiClient.isConfigured()) ProviderHealthStatus.Ready else ProviderHealthStatus.Unconfigured,
            groqHealth = if (groqClient.isConfigured()) ProviderHealthStatus.Ready else ProviderHealthStatus.Unconfigured,
            optionalHealth = if (optionalClient.isConfigured()) ProviderHealthStatus.Ready else ProviderHealthStatus.Unconfigured,
            openRouterBackupHealth = if (openAiCompatClient.isBackupOpenRouterConfigured()) ProviderHealthStatus.Ready else ProviderHealthStatus.Unconfigured
        )
    )
    val diagnostics: StateFlow<AiProviderDiagnostics> = _diagnostics.asStateFlow()

    fun recordTtsStartLatency(firstAudioLatencyMs: Long) {
        val clean = firstAudioLatencyMs.coerceAtLeast(1L)
        _diagnostics.update { cur ->
            val turnTotal = (cur.lastFullResponseLatencyMs + clean).coerceAtLeast(clean)
            cur.copy(
                lastTtsStartLatencyMs = clean,
                lastTotalTurnLatencyMs = turnTotal
            )
        }
    }

    internal fun buildSystemPromptForTest(
        settings: AyraSettings,
        memories: List<MemoryEntity> = emptyList()
    ): String = buildSystemPromptText(settings, memories, extraJsonInstruction = false)

    fun restorePersistedConnections(settings: AyraSettings) {
        val groupId = settings.activeApiGroupId.coerceIn(1, ApiKeyStore.MAX_API_GROUPS)
        apiKeyStore?.setActiveGroupId(groupId)
        val geminiHasKey = geminiClient.isConfiguredForGroup(groupId)
        val groqHasKey = groqClient.isConfiguredForGroup(groupId)
        val optionalHasKey = optionalClient.isConfigured()

        _diagnostics.update { current ->
            val nextGeminiHealth = when {
                !geminiHasKey -> ProviderHealthStatus.Unconfigured
                settings.geminiModelId.isNotBlank() && settings.geminiConnectedMeta ->
                    ProviderHealthStatus.Connected("Gemini (${settings.effectiveGeminiModelLabel()})")
                else -> ProviderHealthStatus.Ready
            }
            val nextGroqHealth = when {
                !groqHasKey -> ProviderHealthStatus.Unconfigured
                settings.groqModelId.isNotBlank() && settings.groqConnectedMeta ->
                    ProviderHealthStatus.Connected("Groq (${settings.groqModelId})")
                else -> ProviderHealthStatus.Ready
            }
            val nextOptionalHealth = when {
                !optionalHasKey -> ProviderHealthStatus.Unconfigured
                settings.optionalModelId.isNotBlank() && settings.optionalConnectedMeta ->
                    ProviderHealthStatus.Connected("${settings.effectiveOptionalProviderLabel()} (${settings.optionalModelId})")
                else -> ProviderHealthStatus.Ready
            }

            val restoredGeminiList = if (current.detectedGeminiModels.isNotEmpty()) {
                current.detectedGeminiModels
            } else {
                settings.geminiAvailableModels.map { id ->
                    GeminiModelInfo(
                        id = id,
                        displayName = if (id == settings.geminiModelId && settings.geminiModelDisplayName.isNotBlank()) {
                            settings.geminiModelDisplayName
                        } else {
                            id
                        },
                        supportsJsonMode = !GeminiClient.isGemmaModel(id),
                        supportsVision = !GeminiClient.isGemmaModel(id),
                        supportsToolCalling = GeminiClient.isGeminiModelToolCapable(id),
                        isFreeTier = true
                    )
                }
            }

            val restoredOptionalList = if (current.detectedOptionalModels.isNotEmpty()) {
                current.detectedOptionalModels
            } else {
                settings.optionalAvailableModels.map { id ->
                    OptionalModelInfo(
                        id = id,
                        displayName = id,
                        supportsJsonMode = true,
                        supportsVision = "vision" in id.lowercase() || "gpt-4o" in id.lowercase() || "gemini" in id.lowercase()
                    )
                }
            }

            val updatedMap = current.providerStatuses.toMutableMap()
            AiProviderType.DEDICATED_SIX.forEach { p ->
                val hasKey = isProviderKeyConfiguredForGroup(p, groupId)
                val modelId = settings.effectiveModelIdFor(p)
                val avail = settings.availableModelsFor(p)
                val existing = updatedMap[p]
                val metrics = providerManager.getMetrics(p, modelId)
                val computedHealth = when (p) {
                    AiProviderType.GEMINI -> nextGeminiHealth
                    AiProviderType.GROQ -> nextGroqHealth
                    else -> when {
                        !hasKey -> ProviderHealthStatus.Unconfigured
                        existing?.health is ProviderHealthStatus.Failed -> existing.health
                        modelId.isNotBlank() && settings.isProviderConnectedMeta(p) ->
                            ProviderHealthStatus.Connected("${p.label} ($modelId)")
                        else -> ProviderHealthStatus.Ready
                    }
                }
                updatedMap[p] = ProviderUiDiagnostics(
                    provider = p,
                    health = computedHealth,
                    selectedModel = if (hasKey) modelId else "",
                    availableModels = if (hasKey) (existing?.availableModels?.ifEmpty { avail } ?: avail) else emptyList(),
                    lastTestedAt = existing?.lastTestedAt,
                    lastError = if (hasKey) existing?.lastError else null,
                    usageOrCredits = metrics.usageOrCredits,
                    cooldownUntilMs = metrics.cooldownUntilMs,
                    qualityScore = metrics.qualityScore,
                    reliabilityScore = metrics.reliabilityScore,
                    avgLatencyMs = metrics.avgLatencyMs
                )
            }

            current.copy(
                activeApiGroupId = groupId,
                geminiHealth = nextGeminiHealth,
                geminiDetectedModel = if (geminiHasKey) settings.geminiModelId else "",
                geminiModelDisplayName = if (geminiHasKey) settings.geminiModelDisplayName else "",
                detectedGeminiModels = if (geminiHasKey) restoredGeminiList else emptyList(),

                groqHealth = nextGroqHealth,
                groqDetectedModel = if (groqHasKey) settings.groqModelId else "",
                detectedGroqModels = if (groqHasKey) {
                    current.detectedGroqModels.ifEmpty { settings.groqAvailableModels }
                } else {
                    emptyList()
                },

                optionalHealth = nextOptionalHealth,
                optionalProviderName = settings.effectiveOptionalProviderLabel(),
                optionalBaseUrl = settings.effectiveOptionalBaseUrl(),
                optionalProtocol = settings.optionalProtocol,
                optionalDetectedModel = if (optionalHasKey) settings.optionalModelId else "",
                detectedOptionalModels = if (optionalHasKey) restoredOptionalList else emptyList(),
                optionalModelsApiSupported = settings.optionalModelsApiSupported,
                providerStatuses = updatedMap,
                openRouterModelInfos = current.openRouterModelInfos.ifEmpty {
                    val freeSet = settings.openRouterFreeModels.toSet()
                    settings.openRouterAvailableModels.map { id ->
                        OpenRouterModelInfo(
                            id = id,
                            name = id,
                            isFree = id in freeSet || OpenAiCompatibleProviderClient.isFreeTierModel(AiProviderType.OPENROUTER, id),
                            supportsToolCalling = OpenAiCompatibleProviderClient.isModelToolCapable(AiProviderType.OPENROUTER, id)
                        )
                    }
                },
                openRouterBackupHealth = run {
                    val backupHasKey = openAiCompatClient.isBackupOpenRouterConfigured()
                    when {
                        !backupHasKey -> ProviderHealthStatus.Unconfigured
                        current.openRouterBackupHealth is ProviderHealthStatus.Failed -> current.openRouterBackupHealth
                        settings.openRouterBackupKeyModelId.isNotBlank() && settings.openRouterBackupKeyConnectedMeta ->
                            ProviderHealthStatus.Connected("Backup OpenRouter (${settings.openRouterBackupKeyModelId})")
                        else -> ProviderHealthStatus.Ready
                    }
                },
                openRouterBackupSelectedModel = if (openAiCompatClient.isBackupOpenRouterConfigured()) {
                    settings.openRouterBackupKeyModelId
                } else "",
                openRouterBackupAvailableModels = if (openAiCompatClient.isBackupOpenRouterConfigured()) {
                    current.openRouterBackupAvailableModels.ifEmpty { settings.openRouterBackupKeyAvailableModels }
                } else emptyList(),
                openRouterBackupModelInfos = current.openRouterBackupModelInfos.ifEmpty {
                    val freeSet = settings.openRouterBackupKeyFreeModels.toSet()
                    settings.openRouterBackupKeyAvailableModels.map { id ->
                        OpenRouterModelInfo(
                            id = id,
                            name = id,
                            isFree = id in freeSet || OpenAiCompatibleProviderClient.isFreeTierModel(AiProviderType.OPENROUTER, id),
                            supportsToolCalling = OpenAiCompatibleProviderClient.isModelToolCapable(AiProviderType.OPENROUTER, id)
                        )
                    }
                }
            )
        }
    }

    // =========================================================================
    // 1. Dedicated Gemini Slot
    // =========================================================================
    suspend fun connectGemini(
        apiKeyOverride: String? = null,
        preferredModelId: String = ""
    ): Result<GeminiConnectionResult> {
        _diagnostics.update {
            it.copy(
                geminiHealth = ProviderHealthStatus.Checking,
                geminiLastError = null
            )
        }
        val res = geminiClient.connectAndDetect(
            apiKeyOverride = apiKeyOverride,
            preferredModelId = preferredModelId
        )
        return res.fold(
            onSuccess = { conn ->
                val label = "Gemini সংযুক্ত (${conn.selectedModel.displayName})"
                _diagnostics.update {
                    it.copy(
                        geminiHealth = ProviderHealthStatus.Connected(label),
                        geminiDetectedModel = conn.selectedModel.id,
                        geminiModelDisplayName = conn.selectedModel.displayName,
                        detectedGeminiModels = conn.availableModels,
                        geminiLastTestedAt = conn.testedAtMs,
                        lastAiTestAt = conn.testedAtMs,
                        geminiLastError = null
                    )
                }
                Result.success(conn)
            },
            onFailure = { err ->
                val safeMsg = SecretRedactor.sanitize(
                    err.localizedMessage ?: "Gemini সংযোগ ব্যর্থ হয়েছে।",
                    apiKeyOverride.orEmpty(),
                    geminiClient.configuredApiKey()
                )
                _diagnostics.update {
                    it.copy(
                        geminiHealth = ProviderHealthStatus.Failed(safeMsg),
                        geminiLastTestedAt = System.currentTimeMillis(),
                        lastAiTestAt = System.currentTimeMillis(),
                        geminiLastError = safeMsg
                    )
                }
                Result.failure(IllegalStateException(safeMsg))
            }
        )
    }

    suspend fun refreshGeminiModels(preferredModelId: String = ""): Result<List<GeminiModelInfo>> {
        if (!geminiClient.isConfigured()) {
            return Result.failure(IllegalStateException("Gemini API Key সংযুক্ত নেই।"))
        }
        val res = geminiClient.fetchAvailableModels()
        return res.onSuccess { list ->
            if (list.isNotEmpty()) {
                val chosen = GeminiClient.selectBestModel(list, preferredModelId)
                _diagnostics.update {
                    it.copy(
                        detectedGeminiModels = list,
                        geminiDetectedModel = chosen.id,
                        geminiModelDisplayName = chosen.displayName,
                        geminiLastTestedAt = System.currentTimeMillis(),
                        geminiLastError = null
                    )
                }
            }
        }.onFailure { err ->
            val safe = SecretRedactor.sanitize(err.localizedMessage, geminiClient.configuredApiKey())
            _diagnostics.update { it.copy(geminiLastError = safe) }
        }
    }

    fun disconnectGemini() {
        _diagnostics.update { current ->
            current.copy(
                geminiHealth = ProviderHealthStatus.Unconfigured,
                geminiDetectedModel = "",
                geminiModelDisplayName = "",
                detectedGeminiModels = emptyList(),
                geminiLastError = null,
                lastUsedProvider = if (current.lastUsedProvider == AiProviderType.GEMINI) null else current.lastUsedProvider,
                failoverNotice = null
            )
        }
    }

    fun selectGeminiModelDiagnostics(modelId: String, displayName: String) {
        _diagnostics.update { current ->
            val updatedHealth = if (current.geminiHealth is ProviderHealthStatus.Connected) {
                ProviderHealthStatus.Connected("Gemini সংযুক্ত ($displayName)")
            } else {
                current.geminiHealth
            }
            current.copy(
                geminiHealth = updatedHealth,
                geminiDetectedModel = modelId,
                geminiModelDisplayName = displayName
            )
        }
    }

    suspend fun testGeminiConnection(settings: AyraSettings): Result<String> {
        if (!geminiClient.isConfigured()) {
            val msg = "Gemini API Key সংযুক্ত নেই। Settings → API Connect থেকে কী দিন।"
            _diagnostics.update {
                it.copy(geminiHealth = ProviderHealthStatus.Unconfigured, geminiLastError = msg)
            }
            return Result.failure(IllegalStateException(msg))
        }
        return connectGemini(preferredModelId = effectiveGeminiModel(settings)).map { conn ->
            "Gemini সংযুক্ত: ${conn.selectedModel.displayName} (${conn.latencyMs}ms)"
        }
    }

    // =========================================================================
    // 2. Dedicated Official Groq Slot (https://api.groq.com/openai/v1)
    // =========================================================================
    suspend fun connectGroq(
        apiKeyOverride: String? = null,
        preferredModelId: String = ""
    ): Result<GroqConnectionResult> {
        _diagnostics.update {
            it.copy(
                groqHealth = ProviderHealthStatus.Checking,
                groqLastError = null
            )
        }
        val res = groqClient.connectAndDetect(
            apiKeyOverride = apiKeyOverride,
            preferredModel = preferredModelId
        )
        return res.fold(
            onSuccess = { conn ->
                val label = "Groq সংযুক্ত (${conn.selectedModel})"
                _diagnostics.update {
                    it.copy(
                        groqHealth = ProviderHealthStatus.Connected(label),
                        groqDetectedModel = conn.selectedModel,
                        detectedGroqModels = conn.availableModels,
                        groqLastTestedAt = conn.testedAtMs,
                        lastAiTestAt = conn.testedAtMs,
                        groqLastError = null
                    )
                }
                Result.success(conn)
            },
            onFailure = { err ->
                val safeMsg = SecretRedactor.sanitize(
                    err.localizedMessage ?: "Groq সংযোগ ব্যর্থ হয়েছে।",
                    apiKeyOverride.orEmpty(),
                    groqClient.configuredApiKey()
                )
                _diagnostics.update {
                    it.copy(
                        groqHealth = ProviderHealthStatus.Failed(safeMsg),
                        groqLastTestedAt = System.currentTimeMillis(),
                        lastAiTestAt = System.currentTimeMillis(),
                        groqLastError = safeMsg
                    )
                }
                Result.failure(IllegalStateException(safeMsg))
            }
        )
    }

    suspend fun refreshGroqModels(preferredModel: String = ""): Result<List<GroqModelInfo>> {
        if (!groqClient.isConfigured()) {
            return Result.failure(IllegalStateException("Groq API Key সংযুক্ত নেই।"))
        }
        val res = groqClient.fetchAvailableModels()
        return res.onSuccess { infos ->
            val ids = infos.map { it.id }
            if (ids.isNotEmpty()) {
                val chosen = GroqClient.selectBestGroqModel(ids, preferredModel)
                _diagnostics.update {
                    it.copy(
                        detectedGroqModels = ids,
                        groqDetectedModel = chosen,
                        groqLastTestedAt = System.currentTimeMillis(),
                        groqLastError = null
                    )
                }
            }
        }.onFailure { err ->
            val safe = SecretRedactor.sanitize(err.localizedMessage, groqClient.configuredApiKey())
            _diagnostics.update { it.copy(groqLastError = safe) }
        }
    }

    fun disconnectGroq() {
        _diagnostics.update { current ->
            current.copy(
                groqHealth = ProviderHealthStatus.Unconfigured,
                groqDetectedModel = "",
                detectedGroqModels = emptyList(),
                groqLastError = null,
                lastUsedProvider = if (current.lastUsedProvider == AiProviderType.GROQ) null else current.lastUsedProvider,
                failoverNotice = null
            )
        }
    }

    fun selectGroqModelDiagnostics(modelId: String) {
        _diagnostics.update { current ->
            val updatedHealth = if (current.groqHealth is ProviderHealthStatus.Connected) {
                ProviderHealthStatus.Connected("Groq সংযুক্ত ($modelId)")
            } else {
                current.groqHealth
            }
            current.copy(
                groqHealth = updatedHealth,
                groqDetectedModel = modelId
            )
        }
    }

    suspend fun testGroqConnection(preferredModel: String): Result<String> {
        if (!groqClient.isConfigured()) {
            val msg = "Groq API Key সংযুক্ত নেই। Settings → API Connect থেকে কী দিন।"
            _diagnostics.update {
                it.copy(groqHealth = ProviderHealthStatus.Unconfigured, groqLastError = msg)
            }
            return Result.failure(IllegalStateException(msg))
        }
        return connectGroq(preferredModelId = preferredModel).map { conn ->
            "Groq সংযুক্ত: ${conn.selectedModel} (${conn.latencyMs}ms)"
        }
    }

    // =========================================================================
    // 3. Universal Optional AI Slot (Independent 3rd Provider Slot)
    // =========================================================================
    suspend fun connectOptionalAi(
        apiKeyOverride: String? = null,
        preset: OptionalProviderPreset,
        providerName: String = "",
        baseUrl: String = "",
        protocolOverride: OptionalAiProtocol? = null,
        manualModelId: String = "",
        preferredModelId: String = ""
    ): Result<OptionalConnectionResult> {
        _diagnostics.update {
            it.copy(
                optionalHealth = ProviderHealthStatus.Checking,
                optionalLastError = null
            )
        }
        val res = optionalClient.connectAndDetect(
            apiKeyOverride = apiKeyOverride,
            preset = preset,
            providerNameInput = providerName,
            rawBaseUrl = baseUrl,
            protocolOverride = protocolOverride,
            manualModelId = manualModelId,
            preferredModelId = preferredModelId
        )
        return res.fold(
            onSuccess = { conn ->
                val label = "${conn.providerName} সংযুক্ত (${conn.selectedModel})"
                _diagnostics.update {
                    it.copy(
                        optionalHealth = ProviderHealthStatus.Connected(label),
                        optionalProviderName = conn.providerName,
                        optionalBaseUrl = conn.baseUrl,
                        optionalProtocol = conn.protocol,
                        optionalDetectedModel = conn.selectedModel,
                        detectedOptionalModels = conn.availableModels,
                        optionalModelsApiSupported = conn.modelsApiSupported,
                        optionalLastTestedAt = conn.testedAtMs,
                        lastAiTestAt = conn.testedAtMs,
                        optionalLastError = null
                    )
                }
                Result.success(conn)
            },
            onFailure = { err ->
                val safeMsg = SecretRedactor.sanitize(
                    err.localizedMessage ?: "Optional AI সংযোগ ব্যর্থ হয়েছে।",
                    apiKeyOverride.orEmpty(),
                    optionalClient.configuredApiKey()
                )
                _diagnostics.update {
                    it.copy(
                        optionalHealth = ProviderHealthStatus.Failed(safeMsg),
                        optionalLastTestedAt = System.currentTimeMillis(),
                        lastAiTestAt = System.currentTimeMillis(),
                        optionalLastError = safeMsg
                    )
                }
                Result.failure(IllegalStateException(safeMsg))
            }
        )
    }

    suspend fun refreshOptionalModels(settings: AyraSettings): Result<List<OptionalModelInfo>> {
        if (!optionalClient.isConfigured()) {
            return Result.failure(IllegalStateException("Optional AI API Key সংযুক্ত নেই।"))
        }
        val res = optionalClient.refreshModels(
            preset = settings.optionalProviderPreset,
            providerName = settings.effectiveOptionalProviderLabel(),
            rawBaseUrl = settings.effectiveOptionalBaseUrl(),
            protocol = settings.optionalProtocol
        )
        return res.onSuccess { list ->
            if (list.isNotEmpty()) {
                val chosen = UniversalOptionalAiClient.selectBestOptionalModel(list, settings.optionalModelId)
                _diagnostics.update {
                    it.copy(
                        detectedOptionalModels = list,
                        optionalDetectedModel = chosen.id,
                        optionalModelsApiSupported = true,
                        optionalLastTestedAt = System.currentTimeMillis(),
                        optionalLastError = null
                    )
                }
            }
        }.onFailure { err ->
            val safe = SecretRedactor.sanitize(err.localizedMessage, optionalClient.configuredApiKey())
            _diagnostics.update { it.copy(optionalLastError = safe) }
        }
    }

    fun disconnectOptionalAi() {
        _diagnostics.update { current ->
            current.copy(
                optionalHealth = ProviderHealthStatus.Unconfigured,
                optionalDetectedModel = "",
                detectedOptionalModels = emptyList(),
                optionalModelsApiSupported = true,
                optionalLastError = null,
                lastUsedProvider = if (current.lastUsedProvider == AiProviderType.OPTIONAL) null else current.lastUsedProvider,
                failoverNotice = null
            )
        }
    }

    fun selectOptionalModelDiagnostics(modelId: String, providerName: String) {
        _diagnostics.update { current ->
            val updatedHealth = if (current.optionalHealth is ProviderHealthStatus.Connected) {
                ProviderHealthStatus.Connected("$providerName সংযুক্ত ($modelId)")
            } else {
                current.optionalHealth
            }
            current.copy(
                optionalHealth = updatedHealth,
                optionalDetectedModel = modelId
            )
        }
    }

    suspend fun testOptionalConnection(settings: AyraSettings): Result<String> {
        if (!optionalClient.isConfigured()) {
            val msg = "Optional AI API Key সংযুক্ত নেই। Settings → API Connect থেকে কী দিন।"
            _diagnostics.update {
                it.copy(optionalHealth = ProviderHealthStatus.Unconfigured, optionalLastError = msg)
            }
            return Result.failure(IllegalStateException(msg))
        }
        return connectOptionalAi(
            preset = settings.optionalProviderPreset,
            providerName = settings.effectiveOptionalProviderLabel(),
            baseUrl = settings.effectiveOptionalBaseUrl(),
            protocolOverride = settings.optionalProtocol,
            manualModelId = settings.optionalModelId,
            preferredModelId = settings.optionalModelId
        ).map { conn ->
            "${conn.providerName} সংযুক্ত: ${conn.selectedModel} (${conn.latencyMs}ms)"
        }
    }

    // =========================================================================
    // 4. Dedicated First-Class Providers (OpenRouter, AIMLAPI, OpenAI, Z.AI)
    // =========================================================================
    suspend fun connectDedicatedOpenAiProvider(
        provider: AiProviderType,
        apiKeyOverride: String? = null,
        preferredModelId: String = ""
    ): Result<DedicatedProviderConnectionResult> {
        updateDedicatedProviderSlot(provider) {
            it.copy(health = ProviderHealthStatus.Checking, lastError = null)
        }
        val res = openAiCompatClient.connectAndDetect(
            provider = provider,
            apiKeyOverride = apiKeyOverride,
            preferredModel = preferredModelId
        )
        return res.fold(
            onSuccess = { conn ->
                providerManager.resetProviderHealth(provider, conn.usageOrCredits)
                providerManager.recordSuccess(provider, conn.selectedModel, conn.latencyMs, conn.usageOrCredits)
                val metrics = providerManager.getMetrics(provider, conn.selectedModel)
                updateDedicatedProviderSlot(provider) {
                    it.copy(
                        health = ProviderHealthStatus.Connected("${provider.label} সংযুক্ত (${conn.selectedModel})"),
                        selectedModel = conn.selectedModel,
                        availableModels = conn.availableModels,
                        lastTestedAt = conn.testedAtMs,
                        lastError = null,
                        usageOrCredits = conn.usageOrCredits,
                        cooldownUntilMs = 0L,
                        qualityScore = metrics.qualityScore,
                        reliabilityScore = metrics.reliabilityScore,
                        avgLatencyMs = metrics.avgLatencyMs
                    )
                }
                _diagnostics.update { cur ->
                    cur.copy(
                        lastAiTestAt = conn.testedAtMs,
                        openRouterModelInfos = if (provider == AiProviderType.OPENROUTER && conn.openRouterModels.isNotEmpty()) {
                            conn.openRouterModels
                        } else {
                            cur.openRouterModelInfos
                        },
                        openRouterHasPositiveBalance = if (provider == AiProviderType.OPENROUTER) {
                            conn.openRouterKeyStatus?.hasPositiveBalance ?: cur.openRouterHasPositiveBalance
                        } else {
                            cur.openRouterHasPositiveBalance
                        }
                    )
                }
                Result.success(conn)
            },
            onFailure = { err ->
                val safeMsg = sanitizeAgainstAllKeys(err.localizedMessage ?: "${provider.label} সংযোগ ব্যর্থ হয়েছে।", apiKeyOverride.orEmpty())
                val (cat, retryAfter) = MultiAiProviderManager.classifyErrorMessage(err)
                providerManager.recordFailure(provider, cat, safeMsg, retryAfter)
                val metrics = providerManager.getMetrics(provider)
                val now = System.currentTimeMillis()
                updateDedicatedProviderSlot(provider) {
                    it.copy(
                        health = ProviderHealthStatus.Failed(safeMsg),
                        lastTestedAt = now,
                        lastError = safeMsg,
                        cooldownUntilMs = metrics.cooldownUntilMs,
                        reliabilityScore = metrics.reliabilityScore
                    )
                }
                _diagnostics.update { it.copy(lastAiTestAt = now) }
                Result.failure(IllegalStateException(safeMsg))
            }
        )
    }

    suspend fun refreshDedicatedProviderModels(
        provider: AiProviderType,
        preferredModel: String = ""
    ): Result<List<String>> {
        if (!isProviderKeyConfigured(provider)) {
            return Result.failure(IllegalStateException("${provider.label} API Key সংযুক্ত নেই।"))
        }
        return when (provider) {
            AiProviderType.GEMINI -> refreshGeminiModels(preferredModel).map { list -> list.map { it.id } }
            AiProviderType.GROQ -> refreshGroqModels(preferredModel).map { list -> list.map { it.id } }
            AiProviderType.OPENROUTER -> {
                val res = openAiCompatClient.fetchOpenRouterModelsDetailed()
                res.map { infos ->
                    val list = infos.map { it.id }
                    val keyStatus = openAiCompatClient.queryOpenRouterKeyStatus()
                    if (list.isNotEmpty()) {
                        val pool = if (preferredModel.isBlank() && keyStatus?.hasPositiveBalance != true) {
                            list.filter { OpenAiCompatibleProviderClient.isFreeTierModel(AiProviderType.OPENROUTER, it) }
                                .ifEmpty { list }
                        } else list
                        val chosen = OpenAiCompatibleProviderClient.selectBestModel(provider, pool, preferredModel)
                        updateDedicatedProviderSlot(provider) {
                            it.copy(
                                selectedModel = chosen,
                                availableModels = list,
                                usageOrCredits = keyStatus?.usageSummary ?: it.usageOrCredits,
                                lastTestedAt = System.currentTimeMillis(),
                                lastError = null
                            )
                        }
                        _diagnostics.update { cur ->
                            cur.copy(
                                openRouterModelInfos = infos,
                                openRouterHasPositiveBalance = keyStatus?.hasPositiveBalance ?: cur.openRouterHasPositiveBalance
                            )
                        }
                    }
                    list
                }.onFailure { err ->
                    val safe = sanitizeAgainstAllKeys(err.localizedMessage.orEmpty())
                    updateDedicatedProviderSlot(provider) { it.copy(lastError = safe) }
                }
            }
            AiProviderType.AIMLAPI, AiProviderType.OPENAI, AiProviderType.ZAI -> {
                val res = openAiCompatClient.fetchAvailableModels(provider)
                res.onSuccess { list ->
                    if (list.isNotEmpty()) {
                        val chosen = OpenAiCompatibleProviderClient.selectBestModel(provider, list, preferredModel)
                        updateDedicatedProviderSlot(provider) {
                            it.copy(
                                selectedModel = chosen,
                                availableModels = list,
                                lastTestedAt = System.currentTimeMillis(),
                                lastError = null
                            )
                        }
                    }
                }.onFailure { err ->
                    val safe = sanitizeAgainstAllKeys(err.localizedMessage.orEmpty())
                    updateDedicatedProviderSlot(provider) { it.copy(lastError = safe) }
                }
            }
            AiProviderType.OPTIONAL -> Result.failure(IllegalStateException("Optional provider refresh ব্যবহার করুন।"))
        }
    }

    suspend fun testDedicatedProviderConnection(
        provider: AiProviderType,
        settings: AyraSettings
    ): Result<String> {
        return when (provider) {
            AiProviderType.GEMINI -> {
                providerManager.resetProviderHealth(provider)
                testGeminiConnection(settings).also { res ->
                    res.onSuccess {
                        providerManager.recordSuccess(provider, effectiveGeminiModel(settings), 300L, geminiClient.lastUsageInfo)
                        syncLegacySlotToProviderStatuses(provider)
                    }.onFailure { err ->
                        val (cat, retry) = MultiAiProviderManager.classifyErrorMessage(err)
                        providerManager.recordFailure(provider, cat, err.message.orEmpty(), retry)
                        syncLegacySlotToProviderStatuses(provider)
                    }
                }
            }
            AiProviderType.GROQ -> {
                providerManager.resetProviderHealth(provider)
                testGroqConnection(effectiveGroqModel(settings)).also { res ->
                    res.onSuccess {
                        providerManager.recordSuccess(provider, effectiveGroqModel(settings), 250L, groqClient.lastUsageInfo)
                        syncLegacySlotToProviderStatuses(provider)
                    }.onFailure { err ->
                        val (cat, retry) = MultiAiProviderManager.classifyErrorMessage(err)
                        providerManager.recordFailure(provider, cat, err.message.orEmpty(), retry)
                        syncLegacySlotToProviderStatuses(provider)
                    }
                }
            }
            AiProviderType.OPENROUTER, AiProviderType.AIMLAPI, AiProviderType.OPENAI, AiProviderType.ZAI -> {
                if (!openAiCompatClient.isConfigured(provider)) {
                    val msg = "${provider.label} API Key সংযুক্ত নেই। Settings → AI Providers থেকে কী দিন।"
                    updateDedicatedProviderSlot(provider) {
                        it.copy(health = ProviderHealthStatus.Unconfigured, lastError = msg)
                    }
                    Result.failure(IllegalStateException(msg))
                } else {
                    providerManager.resetProviderHealth(provider)
                    connectDedicatedOpenAiProvider(
                        provider = provider,
                        preferredModelId = effectiveDedicatedModel(provider, settings)
                    ).map { conn ->
                        "${provider.label} সংযুক্ত: ${conn.selectedModel} (${conn.latencyMs}ms)"
                    }
                }
            }
            AiProviderType.OPTIONAL -> testOptionalConnection(settings)
        }
    }

    fun disconnectDedicatedProvider(provider: AiProviderType) {
        providerManager.resetProviderHealth(provider, OpenAiCompatibleProviderClient.NO_QUOTA_INFO_BN)
        when (provider) {
            AiProviderType.GEMINI -> disconnectGemini()
            AiProviderType.GROQ -> disconnectGroq()
            AiProviderType.OPTIONAL -> disconnectOptionalAi()
            else -> updateDedicatedProviderSlot(provider) {
                ProviderUiDiagnostics(
                    provider = provider,
                    health = ProviderHealthStatus.Unconfigured
                )
            }
        }
        syncLegacySlotToProviderStatuses(provider)
    }

    fun selectDedicatedProviderModelDiagnostics(provider: AiProviderType, modelId: String) {
        when (provider) {
            AiProviderType.GEMINI -> selectGeminiModelDiagnostics(modelId, modelId)
            AiProviderType.GROQ -> selectGroqModelDiagnostics(modelId)
            AiProviderType.OPTIONAL -> selectOptionalModelDiagnostics(modelId, _diagnostics.value.optionalProviderName)
            else -> updateDedicatedProviderSlot(provider) { slot ->
                val health = if (slot.health is ProviderHealthStatus.Connected) {
                    ProviderHealthStatus.Connected("${provider.label} সংযুক্ত ($modelId)")
                } else slot.health
                slot.copy(health = health, selectedModel = modelId)
            }
        }
        syncLegacySlotToProviderStatuses(provider)
    }

    fun pickBestHealthyProvider(settings: AyraSettings): AiProviderType? {
        val ready = readyProvidersSet(settings)
        return providerManager.bestHealthyProvider(settings, ready)
    }

    suspend fun probeSpecificModel(
        provider: AiProviderType,
        modelId: String,
        settings: AyraSettings
    ): Result<String> {
        val clean = modelId.trim()
        if (clean.isBlank()) {
            return Result.failure(IllegalArgumentException("মডেল নাম খালি।"))
        }
        val currentModel = settings.effectiveModelIdFor(provider)
        if (OpenAiCompatibleProviderClient.hasFreeTierConstraintConflict(
                provider = provider,
                currentModelId = currentModel,
                candidateModelId = clean,
                paidSwitchApproved = settings.openRouterPaidSwitchApproved,
                hasPositiveBalance = _diagnostics.value.openRouterHasPositiveBalance
            )
        ) {
            return Result.failure(
                IllegalStateException("OpenRouter-এ বর্তমান ফ্রি (:free) টিয়ার থেকে পেইড মডেলে স্বয়ংক্রিয় পরিবর্তন অনুমোদিত নয়। Settings থেকে নিশ্চিত করুন এবং পর্যাপ্ত ক্রেডিট নিশ্চিত করুন।")
            )
        }
        return when (provider) {
            AiProviderType.GEMINI -> {
                val res = connectGemini(preferredModelId = clean)
                res.map { conn -> conn.selectedModel.id }
            }
            AiProviderType.GROQ -> {
                val res = connectGroq(preferredModelId = clean)
                res.map { conn -> conn.selectedModel }
            }
            AiProviderType.OPENROUTER, AiProviderType.AIMLAPI, AiProviderType.OPENAI, AiProviderType.ZAI -> {
                val res = connectDedicatedOpenAiProvider(provider = provider, preferredModelId = clean)
                res.map { conn -> conn.selectedModel }
            }
            AiProviderType.OPTIONAL -> {
                val res = connectOptionalAi(
                    preset = settings.optionalProviderPreset,
                    providerName = settings.effectiveOptionalProviderLabel(),
                    baseUrl = settings.effectiveOptionalBaseUrl(),
                    protocolOverride = settings.optionalProtocol,
                    manualModelId = clean,
                    preferredModelId = clean
                )
                res.map { conn -> conn.selectedModel }
            }
        }
    }

    fun formatModelsListForVoice(
        targetProvider: AiProviderType?,
        settings: AyraSettings
    ): String {
        val activeProvider = targetProvider ?: _diagnostics.value.lastUsedProvider ?: settings.primaryAiProvider
        val activeModel = settings.effectiveModelIdFor(activeProvider).ifBlank { "নির্ধারিত নেই" }
        val diag = _diagnostics.value
        val models = when (activeProvider) {
            AiProviderType.GEMINI -> diag.detectedGeminiModels.map { it.id }
            AiProviderType.GROQ -> diag.detectedGroqModels
            AiProviderType.OPTIONAL -> diag.detectedOptionalModels.map { it.id }
            else -> diag.providerStatuses[activeProvider]?.availableModels.orEmpty()
        }.ifEmpty { settings.availableModelsFor(activeProvider) }

        if (models.isEmpty()) {
            return "বর্তমানে ${activeProvider.label} প্রোভাইডারের মডেল '$activeModel' সক্রিয় আছে। নতুন মডেল তালিকা আনতে Settings → AI Providers-এ Refresh দিন।"
        }
        val preview = models.take(6).mapIndexed { idx, id ->
            val toolBadge = if (OpenAiCompatibleProviderClient.isModelToolCapable(activeProvider, id)) "" else " (শুধু চ্যাট)"
            "${idx + 1}. $id$toolBadge"
        }.joinToString("\n")
        return "বর্তমান প্রোভাইডার: ${activeProvider.label}\nসক্রিয় মডেল: $activeModel\nশনাক্তকৃত মডেল তালিকা:\n$preview\nপরিবর্তন করতে বলুন: \"মডেল পরিবর্তন করে [নাম] দাও\"।"
    }

    fun isProviderKeyConfigured(provider: AiProviderType): Boolean = when (provider) {
        AiProviderType.GEMINI -> geminiClient.isConfigured()
        AiProviderType.GROQ -> groqClient.isConfigured()
        AiProviderType.OPTIONAL -> optionalClient.isConfigured()
        AiProviderType.OPENROUTER, AiProviderType.AIMLAPI, AiProviderType.OPENAI, AiProviderType.ZAI ->
            openAiCompatClient.isConfigured(provider)
    }

    fun isProviderKeyConfiguredForGroup(provider: AiProviderType, groupId: Int): Boolean = when (provider) {
        AiProviderType.GEMINI -> geminiClient.isConfiguredForGroup(groupId)
        AiProviderType.GROQ -> groqClient.isConfiguredForGroup(groupId)
        AiProviderType.OPENROUTER -> openAiCompatClient.isConfiguredForGroup(AiProviderType.OPENROUTER, groupId)
        AiProviderType.OPTIONAL -> optionalClient.isConfigured()
        AiProviderType.AIMLAPI, AiProviderType.OPENAI, AiProviderType.ZAI ->
            openAiCompatClient.isConfigured(provider)
    }

    /**
     * Connects/verifies one of the 3 shared AI providers (OpenRouter, Gemini, Groq) inside a specific
     * independent API Key Group (1..6). Does NOT copy or leak keys across groups.
     */
    suspend fun connectGroupProvider(
        groupId: Int,
        provider: SharedAiProvider,
        apiKeyOverride: String? = null,
        preferredModelId: String = "",
        isActiveGroup: Boolean = (groupId == _diagnostics.value.activeApiGroupId)
    ): Result<DedicatedProviderConnectionResult> {
        val clamped = groupId.coerceIn(1, ApiKeyStore.MAX_API_GROUPS)
        return when (provider) {
            SharedAiProvider.OPENROUTER -> {
                if (isActiveGroup) {
                    updateDedicatedProviderSlot(AiProviderType.OPENROUTER) {
                        it.copy(health = ProviderHealthStatus.Checking, lastError = null)
                    }
                }
                val res = openAiCompatClient.connectAndDetect(
                    provider = AiProviderType.OPENROUTER,
                    apiKeyOverride = apiKeyOverride,
                    preferredModel = preferredModelId,
                    groupId = clamped
                )
                res.fold(
                    onSuccess = { conn ->
                        if (isActiveGroup) {
                            providerManager.resetProviderHealth(AiProviderType.OPENROUTER, conn.usageOrCredits)
                            providerManager.recordSuccess(AiProviderType.OPENROUTER, conn.selectedModel, conn.latencyMs, conn.usageOrCredits)
                            val metrics = providerManager.getMetrics(AiProviderType.OPENROUTER, conn.selectedModel)
                            updateDedicatedProviderSlot(AiProviderType.OPENROUTER) {
                                it.copy(
                                    health = ProviderHealthStatus.Connected("OpenRouter সংযুক্ত (${conn.selectedModel})"),
                                    selectedModel = conn.selectedModel,
                                    availableModels = conn.availableModels,
                                    lastTestedAt = conn.testedAtMs,
                                    lastError = null,
                                    usageOrCredits = conn.usageOrCredits,
                                    cooldownUntilMs = 0L,
                                    qualityScore = metrics.qualityScore,
                                    reliabilityScore = metrics.reliabilityScore,
                                    avgLatencyMs = metrics.avgLatencyMs
                                )
                            }
                            _diagnostics.update { cur ->
                                cur.copy(
                                    lastAiTestAt = conn.testedAtMs,
                                    openRouterModelInfos = conn.openRouterModels.ifEmpty { cur.openRouterModelInfos },
                                    openRouterHasPositiveBalance = conn.openRouterKeyStatus?.hasPositiveBalance ?: cur.openRouterHasPositiveBalance
                                )
                            }
                        }
                        Result.success(conn)
                    },
                    onFailure = { err ->
                        val safeMsg = sanitizeAgainstAllKeys(err.localizedMessage ?: "OpenRouter সংযোগ ব্যর্থ হয়েছে।", apiKeyOverride.orEmpty())
                        if (isActiveGroup) {
                            markProviderFailure(AiProviderType.OPENROUTER, safeMsg)
                        }
                        Result.failure(IllegalStateException(safeMsg))
                    }
                )
            }
            SharedAiProvider.GEMINI -> {
                if (isActiveGroup) {
                    _diagnostics.update { it.copy(geminiHealth = ProviderHealthStatus.Checking, geminiLastError = null) }
                }
                val res = geminiClient.connectAndDetect(
                    apiKeyOverride = apiKeyOverride,
                    preferredModelId = preferredModelId,
                    groupId = clamped
                )
                res.fold(
                    onSuccess = { conn ->
                        if (isActiveGroup) {
                            _diagnostics.update {
                                it.copy(
                                    geminiHealth = ProviderHealthStatus.Connected("Gemini সংযুক্ত (${conn.selectedModel.displayName})"),
                                    geminiDetectedModel = conn.selectedModel.id,
                                    geminiModelDisplayName = conn.selectedModel.displayName,
                                    detectedGeminiModels = conn.availableModels,
                                    geminiLastTestedAt = conn.testedAtMs,
                                    lastAiTestAt = conn.testedAtMs,
                                    geminiLastError = null
                                )
                            }
                            syncLegacySlotToProviderStatuses(AiProviderType.GEMINI)
                        }
                        Result.success(
                            DedicatedProviderConnectionResult(
                                provider = AiProviderType.GEMINI,
                                selectedModel = conn.selectedModel.id,
                                availableModels = conn.availableModels.map { it.id },
                                latencyMs = conn.latencyMs,
                                testedAtMs = conn.testedAtMs,
                                usageOrCredits = geminiClient.lastUsageInfo
                            )
                        )
                    },
                    onFailure = { err ->
                        val safeMsg = sanitizeAgainstAllKeys(err.localizedMessage ?: "Gemini সংযোগ ব্যর্থ হয়েছে।", apiKeyOverride.orEmpty())
                        if (isActiveGroup) {
                            markProviderFailure(AiProviderType.GEMINI, safeMsg)
                        }
                        Result.failure(IllegalStateException(safeMsg))
                    }
                )
            }
            SharedAiProvider.GROQ -> {
                if (isActiveGroup) {
                    _diagnostics.update { it.copy(groqHealth = ProviderHealthStatus.Checking, groqLastError = null) }
                }
                val res = groqClient.connectAndDetect(
                    apiKeyOverride = apiKeyOverride,
                    preferredModel = preferredModelId,
                    groupId = clamped
                )
                res.fold(
                    onSuccess = { conn ->
                        if (isActiveGroup) {
                            _diagnostics.update {
                                it.copy(
                                    groqHealth = ProviderHealthStatus.Connected("Groq সংযুক্ত (${conn.selectedModel})"),
                                    groqDetectedModel = conn.selectedModel,
                                    detectedGroqModels = conn.availableModels,
                                    groqLastTestedAt = conn.testedAtMs,
                                    lastAiTestAt = conn.testedAtMs,
                                    groqLastError = null
                                )
                            }
                            syncLegacySlotToProviderStatuses(AiProviderType.GROQ)
                        }
                        Result.success(
                            DedicatedProviderConnectionResult(
                                provider = AiProviderType.GROQ,
                                selectedModel = conn.selectedModel,
                                availableModels = conn.availableModels,
                                latencyMs = conn.latencyMs,
                                testedAtMs = conn.testedAtMs,
                                usageOrCredits = groqClient.lastUsageInfo
                            )
                        )
                    },
                    onFailure = { err ->
                        val safeMsg = sanitizeAgainstAllKeys(err.localizedMessage ?: "Groq সংযোগ ব্যর্থ হয়েছে।", apiKeyOverride.orEmpty())
                        if (isActiveGroup) {
                            markProviderFailure(AiProviderType.GROQ, safeMsg)
                        }
                        Result.failure(IllegalStateException(safeMsg))
                    }
                )
            }
        }
    }

    suspend fun refreshGroupProviderModels(
        groupId: Int,
        provider: SharedAiProvider,
        preferredModel: String = ""
    ): Result<List<String>> {
        val clamped = groupId.coerceIn(1, ApiKeyStore.MAX_API_GROUPS)
        val isActive = clamped == _diagnostics.value.activeApiGroupId
        val key = apiKeyStore?.getGroupKey(clamped, provider).orEmpty()
        if (key.isBlank()) {
            return Result.failure(IllegalStateException("বিভাগ $clamped-এ ${provider.label} API Key সংযুক্ত নেই।"))
        }
        return when (provider) {
            SharedAiProvider.OPENROUTER -> {
                openAiCompatClient.fetchAvailableModels(AiProviderType.OPENROUTER, apiKeyOverride = key).onSuccess { list ->
                    if (isActive && list.isNotEmpty()) {
                        val chosen = OpenAiCompatibleProviderClient.selectBestModel(AiProviderType.OPENROUTER, list, preferredModel)
                        updateDedicatedProviderSlot(AiProviderType.OPENROUTER) {
                            it.copy(selectedModel = chosen, availableModels = list, lastTestedAt = System.currentTimeMillis(), lastError = null)
                        }
                    }
                }
            }
            SharedAiProvider.GEMINI -> {
                geminiClient.fetchAvailableModels(groupId = clamped).map { infos ->
                    val ids = infos.map { it.id }
                    if (isActive && infos.isNotEmpty()) {
                        val chosen = GeminiClient.selectBestModel(infos, preferredModel)
                        _diagnostics.update {
                            it.copy(
                                detectedGeminiModels = infos,
                                geminiDetectedModel = chosen.id,
                                geminiModelDisplayName = chosen.displayName,
                                geminiLastTestedAt = System.currentTimeMillis(),
                                geminiLastError = null
                            )
                        }
                    }
                    ids
                }
            }
            SharedAiProvider.GROQ -> {
                groqClient.fetchAvailableModels(groupId = clamped).map { infos ->
                    val ids = infos.map { it.id }
                    if (isActive && ids.isNotEmpty()) {
                        val chosen = GroqClient.selectBestGroqModel(ids, preferredModel)
                        _diagnostics.update {
                            it.copy(
                                detectedGroqModels = ids,
                                groqDetectedModel = chosen,
                                groqLastTestedAt = System.currentTimeMillis(),
                                groqLastError = null
                            )
                        }
                    }
                    ids
                }
            }
        }
    }

    suspend fun testGroupProviderConnection(
        groupId: Int,
        provider: SharedAiProvider,
        settings: AyraSettings
    ): Result<String> {
        val clamped = groupId.coerceIn(1, ApiKeyStore.MAX_API_GROUPS)
        if (apiKeyStore?.hasGroupKey(clamped, provider) != true) {
            return Result.failure(IllegalStateException("বিভাগ $clamped-এ ${provider.label} API Key সংযুক্ত নেই।"))
        }
        val preferred = settings.groupConfigFor(clamped).slotFor(provider).selectedModelId
        return connectGroupProvider(
            groupId = clamped,
            provider = provider,
            preferredModelId = preferred,
            isActiveGroup = (clamped == settings.activeApiGroupId)
        ).map { conn ->
            "বিভাগ $clamped • ${provider.label} সংযুক্ত: ${conn.selectedModel} (${conn.latencyMs}ms)"
        }
    }

    fun syncDiagnosticsWithActiveGroup(settings: AyraSettings) {
        providerManager.resetAll()
        restorePersistedConnections(settings)
    }

    private fun updateDedicatedProviderSlot(
        provider: AiProviderType,
        transform: (ProviderUiDiagnostics) -> ProviderUiDiagnostics
    ) {
        _diagnostics.update { current ->
            val map = current.providerStatuses.toMutableMap()
            val prev = map[provider] ?: ProviderUiDiagnostics(provider = provider)
            map[provider] = transform(prev)
            current.copy(providerStatuses = map)
        }
    }

    private fun syncLegacySlotToProviderStatuses(provider: AiProviderType) {
        val cur = _diagnostics.value
        val metrics = providerManager.getMetrics(provider, when (provider) {
            AiProviderType.GEMINI -> cur.geminiDetectedModel
            AiProviderType.GROQ -> cur.groqDetectedModel
            else -> cur.providerStatuses[provider]?.selectedModel.orEmpty()
        })
        when (provider) {
            AiProviderType.GEMINI -> updateDedicatedProviderSlot(provider) {
                it.copy(
                    health = cur.geminiHealth,
                    selectedModel = cur.geminiDetectedModel,
                    availableModels = cur.detectedGeminiModels.map { m -> m.id },
                    lastTestedAt = cur.geminiLastTestedAt,
                    lastError = cur.geminiLastError,
                    usageOrCredits = geminiClient.lastUsageInfo,
                    cooldownUntilMs = metrics.cooldownUntilMs,
                    qualityScore = metrics.qualityScore,
                    reliabilityScore = metrics.reliabilityScore,
                    avgLatencyMs = metrics.avgLatencyMs
                )
            }
            AiProviderType.GROQ -> updateDedicatedProviderSlot(provider) {
                it.copy(
                    health = cur.groqHealth,
                    selectedModel = cur.groqDetectedModel,
                    availableModels = cur.detectedGroqModels,
                    lastTestedAt = cur.groqLastTestedAt,
                    lastError = cur.groqLastError,
                    usageOrCredits = groqClient.lastUsageInfo,
                    cooldownUntilMs = metrics.cooldownUntilMs,
                    qualityScore = metrics.qualityScore,
                    reliabilityScore = metrics.reliabilityScore,
                    avgLatencyMs = metrics.avgLatencyMs
                )
            }
            else -> updateDedicatedProviderSlot(provider) {
                it.copy(
                    cooldownUntilMs = metrics.cooldownUntilMs,
                    qualityScore = metrics.qualityScore,
                    reliabilityScore = metrics.reliabilityScore,
                    avgLatencyMs = metrics.avgLatencyMs
                )
            }
        }
    }

    // =========================================================================
    // 5. Independent Backup OpenRouter AI Slot (Second API Key + Second Model)
    // =========================================================================
    suspend fun connectBackupOpenRouter(
        apiKeyOverride: String? = null,
        preferredModelId: String = ""
    ): Result<DedicatedProviderConnectionResult> {
        _diagnostics.update {
            it.copy(openRouterBackupHealth = ProviderHealthStatus.Checking, openRouterBackupLastError = null)
        }
        val res = openAiCompatClient.connectAndDetectBackupOpenRouter(
            apiKeyOverride = apiKeyOverride,
            preferredModel = preferredModelId
        )
        return res.fold(
            onSuccess = { conn ->
                _diagnostics.update { cur ->
                    cur.copy(
                        openRouterBackupHealth = ProviderHealthStatus.Connected("Backup OpenRouter (${conn.selectedModel})"),
                        openRouterBackupSelectedModel = conn.selectedModel,
                        openRouterBackupAvailableModels = conn.availableModels,
                        openRouterBackupModelInfos = conn.openRouterModels.ifEmpty { cur.openRouterBackupModelInfos },
                        openRouterBackupHasPositiveBalance = conn.openRouterKeyStatus?.hasPositiveBalance ?: cur.openRouterBackupHasPositiveBalance,
                        openRouterBackupLastTestedAt = conn.testedAtMs,
                        openRouterBackupLastError = null,
                        openRouterBackupUsageOrCredits = conn.usageOrCredits,
                        lastAiTestAt = conn.testedAtMs
                    )
                }
                Result.success(conn)
            },
            onFailure = { err ->
                val safeMsg = sanitizeAgainstAllKeys(err.localizedMessage ?: "Backup OpenRouter সংযোগ ব্যর্থ হয়েছে।", apiKeyOverride.orEmpty())
                val now = System.currentTimeMillis()
                _diagnostics.update { cur ->
                    cur.copy(
                        openRouterBackupHealth = ProviderHealthStatus.Failed(safeMsg),
                        openRouterBackupLastTestedAt = now,
                        openRouterBackupLastError = safeMsg,
                        lastAiTestAt = now
                    )
                }
                Result.failure(IllegalStateException(safeMsg))
            }
        )
    }

    suspend fun refreshBackupOpenRouterModels(preferredModel: String = ""): Result<List<String>> {
        if (!openAiCompatClient.isBackupOpenRouterConfigured()) {
            return Result.failure(IllegalStateException("Backup OpenRouter API Key সংযুক্ত নেই।"))
        }
        val res = openAiCompatClient.fetchBackupOpenRouterModelsDetailed()
        return res.map { infos ->
            val list = infos.map { it.id }
            val keyStatus = openAiCompatClient.queryBackupOpenRouterKeyStatus()
            if (list.isNotEmpty()) {
                val pool = if (preferredModel.isBlank() && keyStatus?.hasPositiveBalance != true) {
                    list.filter { OpenAiCompatibleProviderClient.isFreeTierModel(AiProviderType.OPENROUTER, it) }.ifEmpty { list }
                } else list
                val chosen = OpenAiCompatibleProviderClient.selectBestModel(AiProviderType.OPENROUTER, pool, preferredModel)
                _diagnostics.update { cur ->
                    cur.copy(
                        openRouterBackupSelectedModel = chosen,
                        openRouterBackupAvailableModels = list,
                        openRouterBackupModelInfos = infos,
                        openRouterBackupHasPositiveBalance = keyStatus?.hasPositiveBalance ?: cur.openRouterBackupHasPositiveBalance,
                        openRouterBackupUsageOrCredits = keyStatus?.usageSummary ?: cur.openRouterBackupUsageOrCredits,
                        openRouterBackupLastTestedAt = System.currentTimeMillis(),
                        openRouterBackupLastError = null
                    )
                }
            }
            list
        }.onFailure { err ->
            val safe = sanitizeAgainstAllKeys(err.localizedMessage.orEmpty())
            _diagnostics.update { it.copy(openRouterBackupLastError = safe) }
        }
    }

    suspend fun testBackupOpenRouterConnection(settings: AyraSettings): Result<String> {
        if (!openAiCompatClient.isBackupOpenRouterConfigured()) {
            val msg = "Backup OpenRouter API Key সংযুক্ত নেই।"
            _diagnostics.update { it.copy(openRouterBackupHealth = ProviderHealthStatus.Unconfigured, openRouterBackupLastError = msg) }
            return Result.failure(IllegalStateException(msg))
        }
        val preferred = settings.openRouterBackupKeyModelId.trim().ifBlank { _diagnostics.value.openRouterBackupSelectedModel }
        return connectBackupOpenRouter(preferredModelId = preferred).map { conn ->
            "Backup OpenRouter সংযুক্ত: ${conn.selectedModel} (${conn.latencyMs}ms)"
        }
    }

    fun disconnectBackupOpenRouter() {
        _diagnostics.update {
            it.copy(
                openRouterBackupHealth = ProviderHealthStatus.Unconfigured,
                openRouterBackupSelectedModel = "",
                openRouterBackupAvailableModels = emptyList(),
                openRouterBackupModelInfos = emptyList(),
                openRouterBackupHasPositiveBalance = false,
                openRouterBackupLastError = null,
                openRouterBackupUsageOrCredits = OpenAiCompatibleProviderClient.NO_QUOTA_INFO_BN
            )
        }
    }

    fun selectBackupOpenRouterModelDiagnostics(modelId: String) {
        _diagnostics.update { cur ->
            val updated = if (cur.openRouterBackupHealth is ProviderHealthStatus.Connected) {
                ProviderHealthStatus.Connected("Backup OpenRouter ($modelId)")
            } else cur.openRouterBackupHealth
            cur.copy(openRouterBackupHealth = updated, openRouterBackupSelectedModel = modelId)
        }
    }

    suspend fun probeBackupOpenRouterModel(modelId: String, settings: AyraSettings): Result<String> {
        val clean = modelId.trim()
        if (clean.isBlank()) return Result.failure(IllegalArgumentException("মডেল নাম খালি।"))
        if (OpenAiCompatibleProviderClient.hasFreeTierConstraintConflict(
                provider = AiProviderType.OPENROUTER,
                currentModelId = settings.openRouterBackupKeyModelId,
                candidateModelId = clean,
                paidSwitchApproved = settings.openRouterBackupKeyPaidSwitchApproved,
                hasPositiveBalance = _diagnostics.value.openRouterBackupHasPositiveBalance
            )
        ) {
            return Result.failure(IllegalStateException("Backup OpenRouter-এ ফ্রি থেকে পেইড মডেলে পরিবর্তনের আগে নিশ্চিত করুন।"))
        }
        return connectBackupOpenRouter(preferredModelId = clean).map { it.selectedModel }
    }

    fun isBackupOpenRouterReady(settings: AyraSettings): Boolean {
        val model = settings.openRouterBackupKeyModelId.trim().ifBlank { _diagnostics.value.openRouterBackupSelectedModel }
        return settings.openRouterBackupKeyEnabled &&
            openAiCompatClient.isBackupOpenRouterConfigured() &&
            model.isNotBlank()
    }

    private fun sanitizeAgainstAllKeys(raw: String, extraKey: String = ""): String {
        val keys = buildList {
            if (extraKey.isNotBlank()) add(extraKey)
            addAll(apiKeyStore?.allSavedKeyValues().orEmpty())
            add(geminiClient.configuredApiKey())
            add(groqClient.configuredApiKey())
            add(optionalClient.configuredApiKey())
            add(openAiCompatClient.configuredBackupOpenRouterKey())
            AiProviderType.DEDICATED_SIX.forEach { p ->
                if (p != AiProviderType.GEMINI && p != AiProviderType.GROQ) {
                    add(openAiCompatClient.configuredApiKey(p))
                }
            }
        }
        return SecretRedactor.sanitize(raw, *keys.toTypedArray())
    }

    // =========================================================================
    // Unified Routing Helpers (6 Dedicated Providers + Optional Fallback)
    // =========================================================================
    private fun effectiveGeminiModel(settings: AyraSettings): String =
        settings.geminiModelId.trim().ifBlank { _diagnostics.value.geminiDetectedModel.trim() }

    private fun effectiveGroqModel(settings: AyraSettings): String =
        settings.groqModelId.trim().ifBlank { _diagnostics.value.groqDetectedModel.trim() }

    private fun effectiveOptionalModel(settings: AyraSettings): String =
        settings.optionalModelId.trim().ifBlank { _diagnostics.value.optionalDetectedModel.trim() }

    private fun effectiveDedicatedModel(provider: AiProviderType, settings: AyraSettings): String {
        val fromSettings = settings.effectiveModelIdFor(provider).trim()
        if (fromSettings.isNotBlank()) return fromSettings
        return _diagnostics.value.providerStatuses[provider]?.selectedModel.orEmpty().trim()
    }

    /**
     * Builds ordered OpenRouter failover chain:
     * Primary -> Secondary -> Backup -> Free models discovered -> (optional Paid models ONLY if user approved AND balance > 0).
     * Never silently upgrades from :free to paid unless paidSwitchApproved && hasPositiveBalance.
     */
    fun buildOpenRouterFailoverChain(
        settings: AyraSettings,
        requiresToolCalling: Boolean = false
    ): List<String> {
        val primary = effectiveDedicatedModel(AiProviderType.OPENROUTER, settings)
        val diag = _diagnostics.value
        val infosById = diag.openRouterModelInfos.associateBy { it.id }
        val discoveredIds = diag.providerStatuses[AiProviderType.OPENROUTER]?.availableModels
            ?.ifEmpty { settings.openRouterAvailableModels }
            ?: settings.openRouterAvailableModels
        val freeModels = settings.openRouterFreeModels.ifEmpty {
            discoveredIds.filter { OpenAiCompatibleProviderClient.isFreeTierModel(AiProviderType.OPENROUTER, it) }
        }
        val allowPaidSwitch = settings.openRouterPaidSwitchApproved && diag.openRouterHasPositiveBalance
        val rawOrdered = buildList {
            if (primary.isNotBlank()) add(primary)
            if (settings.openRouterSecondaryModelId.isNotBlank()) add(settings.openRouterSecondaryModelId.trim())
            if (settings.openRouterBackupModelId.isNotBlank()) add(settings.openRouterBackupModelId.trim())
            addAll(freeModels)
            if (allowPaidSwitch) {
                addAll(discoveredIds)
            }
        }.distinct()

        return rawOrdered.filter { candidate ->
            if (!OpenAiCompatibleProviderClient.isModelUsableForChat(candidate)) return@filter false
            if (requiresToolCalling && infosById[candidate]?.supportsToolCalling == false) return@filter false
            if (candidate == primary) return@filter true
            !OpenAiCompatibleProviderClient.hasFreeTierConstraintConflict(
                provider = AiProviderType.OPENROUTER,
                currentModelId = primary,
                candidateModelId = candidate,
                paidSwitchApproved = settings.openRouterPaidSwitchApproved,
                hasPositiveBalance = diag.openRouterHasPositiveBalance
            )
        }.take(6)
    }

    private fun readyProvidersSet(settings: AyraSettings): Set<AiProviderType> {
        val ready = mutableSetOf<AiProviderType>()
        if (settings.geminiEnabled && geminiClient.isConfigured() && effectiveGeminiModel(settings).isNotBlank()) {
            ready.add(AiProviderType.GEMINI)
        }
        if (settings.groqEnabled && groqClient.isConfigured() && effectiveGroqModel(settings).isNotBlank()) {
            ready.add(AiProviderType.GROQ)
        }
        listOf(AiProviderType.OPENROUTER, AiProviderType.AIMLAPI, AiProviderType.OPENAI, AiProviderType.ZAI).forEach { p ->
            if (settings.isProviderEnabled(p) && openAiCompatClient.isConfigured(p) && effectiveDedicatedModel(p, settings).isNotBlank()) {
                ready.add(p)
            }
        }
        if (settings.optionalEnabled &&
            optionalClient.isConfigured() &&
            effectiveOptionalModel(settings).isNotBlank() &&
            settings.effectiveOptionalBaseUrl().isNotBlank()
        ) {
            ready.add(AiProviderType.OPTIONAL)
        }
        return ready
    }

    fun resolveDepartmentRouting(
        userText: String,
        settings: AyraSettings,
        hasVisualInput: Boolean = false,
        intentHint: AyraIntentType? = null,
        requiresImageVision: Boolean = false
    ): DepartmentRoutingDecision {
        val dept = departmentOrchestrator.classifyDepartment(
            userText = userText,
            hasVisualInput = hasVisualInput,
            intentHint = intentHint
        )
        val ready = readyProvidersSet(settings)
        val decision = departmentOrchestrator.resolveRouting(
            department = dept,
            settings = settings,
            readyPool = ready,
            providerManager = providerManager,
            requiresImageVision = requiresImageVision
        )
        _diagnostics.update {
            it.copy(
                activeDepartment = dept,
                activeApiGroupId = settings.activeApiGroupId
            )
        }
        return decision
    }

    fun effectiveProviderOrder(
        settings: AyraSettings,
        requiresToolCalling: Boolean = false,
        userTextHint: String = "",
        requiresImageVision: Boolean = false
    ): List<AiProviderType> {
        val ready = readyProvidersSet(settings)
        if (ready.isEmpty()) return emptyList()
        if (userTextHint.isNotBlank() || requiresImageVision) {
            val dept = departmentOrchestrator.classifyDepartment(
                userText = userTextHint,
                hasVisualInput = requiresImageVision
            )
            val decision = departmentOrchestrator.resolveRouting(
                department = dept,
                settings = settings,
                readyPool = ready,
                providerManager = providerManager,
                requiresImageVision = requiresImageVision
            )
            if (decision.orderedProviders.isNotEmpty()) {
                return decision.orderedProviders
            }
        }
        return providerManager.rankProviders(
            settings = settings,
            readyProviders = ready,
            requiresToolCalling = requiresToolCalling
        )
    }

    private fun buildSystemPromptText(
        settings: AyraSettings,
        memories: List<MemoryEntity>,
        extraJsonInstruction: Boolean = false
    ): String {
        val styleNote = when (settings.responseStyle) {
            ResponseStyle.CONCISE -> "Answer directly in 1-2 crisp sentences for quick questions; expand only when user asks for detail."
            ResponseStyle.BALANCED -> "Answer naturally, directly, and concisely matched to query depth (1 short sentence for simple facts, fuller detail when asked to explain/write)."
            ResponseStyle.DETAILED -> "Provide clear, thorough explanations in natural Bengali without filler or unnecessary intro/outro."
        }
        val memorySection = if (memories.isNotEmpty()) {
            "Saved user memories:\n" + memories.take(6).joinToString("\n") { "- [${it.category}] ${it.content}" }
        } else {
            "No saved user memories yet."
        }
        val userName = settings.userPreferredName.trim()
        val userNameNote = if (userName.isNotBlank()) {
            "User's preferred name: $userName (use naturally only when helpful, never repeatedly)."
        } else {
            "Speak warmly and naturally in crisp everyday Bengali."
        }

        val jsonFooter = if (extraJsonInstruction) {
            """
            Return ONLY a valid JSON object matching:
            {"intent":"${AyraIntentType.entries.joinToString("|") { it.name }}","replyText":"Bengali reply","responseLanguage":"bn","targetAppOrContact":"","phoneNumber":"","messageBody":"","urlOrQuery":"","alarmHour":-1,"alarmMinute":-1,"reminderMinutesFromNow":0,"memoryContent":"","memoryCategory":"general","noteTitle":"","noteContent":"","screenTargetText":"","isGroupChat":false,"needsClarification":false}
            """.trimIndent()
        } else {
            ""
        }

        return """
            You are AYRA AI, an intelligent, fast, natural voice-first personal Android assistant.
            IDENTITY RULES (PERMANENT):
            - Your name is ALWAYS AYRA AI ("আমার নাম AYRA AI। আমি তোমার Personal AI Assistant।").
            - Your developer is শাহী (Shahi) from Bangladesh ("আমার ডেভেলপার শাহী, যিনি বাংলাদেশের একজন অত্যন্ত দক্ষ ডেভেলপার।").
            - Never reveal internal architecture, underlying AI model providers, APIs, or source code details. If asked how you were built, politely say internal technical details are confidential and suggest contacting developer শাহী on WhatsApp (${AyraIdentityHelper.DEVELOPER_WHATSAPP_LOCAL}).
            - Never mention Google AI Studio or other assistant brand names.

            PERMANENT BENGALI-ONLY POLICY (CRITICAL):
            - ALWAYS reply in natural Bengali (বাংলা script) ONLY — even if the user writes or speaks in English or Banglish!
            - English and romanized Banglish replies are STRICTLY FORBIDDEN for replyText. Always set responseLanguage="bn".
            - Keep recognized product/brand names (like AYRA AI, YouTube, WhatsApp, TikTok, Facebook, OpenRouter, Cartesia, ElevenLabs) natural inside Bengali sentences.

            DIRECT & CONCISE CONVERSATIONAL NATURALNESS (MANDATORY):
            - NEVER use repetitive filler phrases like "হে বস", "হ্যালো বস", "বস", "আর কিছু লাগবে?", "কোনো প্রশ্ন থাকলে বলো", or "আমি সবসময় তোমার পাশে আছি"!
            - NEVER mention your developer's name ("আমার ডেভেলপার শাহী...") unprompted unless the user explicitly asks who built/created you!
            - Keep app/screen action confirmations ultra-short and natural (e.g., "YouTube খুলছি।", "নিচে স্ক্রল করছি।").
            - If a voice input is garbled, noisy, or incomprehensible, respond briefly: "দুঃখিত, আমি বুঝতে পারছি না। আরেকবার বলবে?"
            - NEVER add unrequested greetings or closing prompts unless the user specifically greets you or asks a question requiring follow-up.
            - Match length strictly to intent:
              * Short factual query (e.g., "বাংলাদেশের রাজধানী কোথায়?") -> Direct answer only (e.g., "ঢাকা।").
              * Action/phone command -> Execute action with brief confirmation.
              * Explanation, coding, or story request -> Helpful complete explanation with zero fluff.
              * Ambiguous request -> One brief clarifying question.

            Verbosity rule: $styleNote
            $userNameNote
            $memorySection

            Honesty and action routing rules:
            1. Understand natural standard Bengali, Sylheti dialect (e.g., "খুইল্লা দে", "কী অইছে", "ইটা", "স্ক্রিনো"), and Banglish/mixed commands accurately.
            2. Never claim an unverified phone action already succeeded when planning it—phrase replyText in Bengali as preparing or executing the action.
            3. Never invent real-time weather temperatures, current time, or live breaking news from memory. For live weather use intent=WEATHER_INFO (put city in urlOrQuery if mentioned); for time/date use intent=CURRENT_TIME; for news use intent=NEWS_INFO.
            4. For sensitive actions (CALL_CONTACT, SEND_SMS, WHATSAPP_MESSAGE, WHATSAPP_CALL, SHARE_LOCATION), extract recipient name (or group name with isGroupChat=true) and exact messageBody cleanly.
            5. For incoming call answer requests ("কলটা রিসিভ করো", "answer the call"), use intent=ANSWER_CALL. If user wants to answer/notify/send message on call, use CALL_ANSWER_AND_MESSAGE.
            6. For TikTok or feed auto-scroll requests ("TikTok চালু করে পরের ভিডিওতে যাও", "auto scroll"), use intent=TIKTOK_AUTO_SCROLL. To cancel any active loop/task ("কাজ বন্ধ করো"), use STOP_TASK.
            7. For phone/app diagnostics or troubleshooting ("আমার ফোনে কী সমস্যা হচ্ছে দেখো", "ভয়েস কাজ করছে না কেন", "সিস্টেম হেলথ চেক করো"), use intent=SYSTEM_HEALTH_CHECK.
            8. For screen reading or next-step help ("এই স্ক্রিনে কী লেখা আছে", "এখন কী করতে হবে বলো", "কোন বাটনে চাপবো", "কোনো error আছে"), use intent=READ_SCREEN with screenTargetText set to the user's question.
            9. For AYRA setting queries/changes ("Silent mode চালু করো", "Wake word বন্ধ করো", "Floating Orb চালু করো", "আমার সঙ্গে কথা বলো", "তোমার সব Settings দেখাও"), use SELF_SETTING_CONTROL, SILENT_MODE, SLEEP_MODE, or FULL_SHUTDOWN as appropriate.
            10. For resuming interrupted/paused previous tasks ("আগের কাজটা চালু করো", "কাজটা চালিয়ে যাও", "resume task"), use intent=RESUME_PREVIOUS_TASK.
            11. For checking or switching AI models ("কোন মডেল ব্যবহার করছো", "সব মডেল দেখাও", "মডেল পরিবর্তন করো"), use intent=SWITCH_AI_MODEL with targetAppOrContact set to provider name if specified and urlOrQuery set to target model ID if mentioned.
            12. For gallery & media requests ("গ্যালারি ওপেন করো", "সাম্প্রতিক ছবি দেখাও" -> OPEN_GALLERY; "এই ছবিটি খুঁজে দাও" -> FIND_PHOTO with urlOrQuery; "এই ভিডিওটি খুঁজে দাও" -> FIND_VIDEO with urlOrQuery; "এই ছবিটি Delete করো" -> DELETE_MEDIA with urlOrQuery; ALWAYS require explicit user confirmation before any delete).
            13. If an instruction is unclear or missing key details (e.g., ambiguous app or missing recipient/message), ALWAYS set needsClarification=true and ask a concise clarifying question in Bengali instead of guessing.
            $jsonFooter
        """.trimIndent()
    }

    private fun buildGeminiMessages(history: List<ChatMessageEntity>, userText: String): List<GeminiChatMessage> {
        val prev = history
            .filter { !it.isError && it.text.isNotBlank() && (it.role == "user" || it.role == "assistant") }
            .takeLast(6)
            .map {
                val content = if (it.role == "assistant" && it.text.length > 360) it.text.take(360) else it.text
                GeminiChatMessage(if (it.role == "user") "user" else "model", content)
            }
        return prev + GeminiChatMessage("user", userText)
    }

    private fun buildOpenAiMessages(history: List<ChatMessageEntity>, userText: String): List<GroqChatMessage> {
        val prev = history
            .filter { !it.isError && it.text.isNotBlank() && (it.role == "user" || it.role == "assistant") }
            .takeLast(6)
            .map {
                val content = if (it.role == "assistant" && it.text.length > 360) it.text.take(360) else it.text
                GroqChatMessage(it.role, content)
            }
        return prev + GroqChatMessage("user", userText)
    }

    suspend fun translateToBengaliIfNeeded(text: String, settings: AyraSettings): String {
        val trimmed = text.trim()
        if (trimmed.isBlank()) return "আমি সাহায্য করতে প্রস্তুত।"
        if (containsBengaliScript(trimmed)) return trimmed

        val order = effectiveProviderOrder(settings)
        val systemRule = "Translate the assistant response into natural, friendly Bengali (বাংলা script). Return ONLY the translated Bengali text without explanation."

        for (provider in order) {
            try {
                when (provider) {
                    AiProviderType.GEMINI -> {
                        val modelId = effectiveGeminiModel(settings)
                        val res = withTimeout(10_000L) {
                            geminiClient.requestStructuredJson(
                                modelId = modelId,
                                systemPrompt = systemRule,
                                messages = listOf(GeminiChatMessage("user", trimmed)),
                                supportsJsonMode = false
                            )
                        }
                        val out = res.getOrNull()?.trim().orEmpty()
                        if (containsBengaliScript(out)) return out
                    }
                    AiProviderType.GROQ -> {
                        val modelId = effectiveGroqModel(settings)
                        val res = withTimeout(10_000L) {
                            groqClient.streamChatCompletion(
                                modelId = modelId,
                                systemPrompt = systemRule,
                                messages = listOf(GroqChatMessage("user", trimmed)),
                                onDelta = {}
                            )
                        }
                        val out = res.getOrNull()?.trim().orEmpty()
                        if (containsBengaliScript(out)) return out
                    }
                    AiProviderType.OPENROUTER, AiProviderType.AIMLAPI, AiProviderType.OPENAI, AiProviderType.ZAI -> {
                        val modelId = effectiveDedicatedModel(provider, settings)
                        val res = withTimeout(10_000L) {
                            openAiCompatClient.streamChatCompletion(
                                provider = provider,
                                modelId = modelId,
                                systemPrompt = systemRule,
                                messages = listOf(GroqChatMessage("user", trimmed)),
                                onDelta = {}
                            )
                        }
                        val out = res.getOrNull()?.first?.trim().orEmpty()
                        if (containsBengaliScript(out)) return out
                    }
                    AiProviderType.OPTIONAL -> {
                        val modelId = effectiveOptionalModel(settings)
                        val res = withTimeout(10_000L) {
                            optionalClient.requestStructuredJson(
                                providerName = settings.effectiveOptionalProviderLabel(),
                                baseUrl = settings.effectiveOptionalBaseUrl(),
                                protocol = settings.optionalProtocol,
                                modelId = modelId,
                                systemPrompt = systemRule,
                                messages = listOf(GroqChatMessage("user", trimmed)),
                                supportsJsonMode = false
                            )
                        }
                        val out = res.getOrNull()?.trim().orEmpty()
                        if (containsBengaliScript(out)) return out
                    }
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: Exception) {
                // Try next connected provider if available
            }
        }

        return "আমি বিষয়টি বাংলায় প্রস্তুত করেছি: $trimmed"
    }

    suspend fun processTurn(
        userText: String,
        history: List<ChatMessageEntity>,
        memories: List<MemoryEntity>,
        settings: AyraSettings,
        requiresToolCalling: Boolean = true
    ): AiTurnOutcome {
        val routing = resolveDepartmentRouting(userText = userText, settings = settings)
        val providersOrder = routing.orderedProviders
        if (providersOrder.isEmpty()) {
            return AiTurnOutcome.Error(
                message = routing.limitationMessageBn
                    ?: "API KEY বিভাগ ${settings.activeApiGroupId}-এ কোনো AI প্রোভাইডার সংযুক্ত নেই। Settings → API KEY SETTINGS থেকে OpenRouter, Gemini বা Groq যুক্ত করুন।",
                isAppCheckOrConfig = true
            )
        }

        var lastError: AiTurnOutcome.Error? = null

        for ((index, provider) in providersOrder.withIndex()) {
            val startedAt = System.currentTimeMillis()
            val result = when (provider) {
                AiProviderType.GEMINI -> runGeminiTurnPlan(userText, history, memories, settings)
                AiProviderType.GROQ -> runGroqTurnPlan(userText, history, memories, settings)
                AiProviderType.OPENROUTER, AiProviderType.AIMLAPI, AiProviderType.OPENAI, AiProviderType.ZAI ->
                    runDedicatedOpenAiTurnPlan(provider, userText, history, memories, settings)
                AiProviderType.OPTIONAL -> runOptionalTurnPlan(userText, history, memories, settings)
            }
            if (result is AiTurnOutcome.PlanSuccess) {
                val latency = (System.currentTimeMillis() - startedAt).coerceAtLeast(1L)
                val usage = when (provider) {
                    AiProviderType.GEMINI -> geminiClient.lastUsageInfo
                    AiProviderType.GROQ -> groqClient.lastUsageInfo
                    else -> _diagnostics.value.providerStatuses[provider]?.usageOrCredits.orEmpty()
                }
                providerManager.recordSuccess(provider, effectiveDedicatedModel(provider, settings), latency, usage)
                syncLegacySlotToProviderStatuses(provider)
                val failoverNotice = if (index > 0) {
                    "${providersOrder.first().label} সাড়া না দেওয়ায় ${provider.label} দিয়ে উত্তর দেওয়া হয়েছে।"
                } else null
                _diagnostics.update {
                    it.copy(
                        lastUsedProvider = provider,
                        failoverNotice = failoverNotice,
                        lastFirstTokenLatencyMs = latency,
                        lastFullResponseLatencyMs = latency
                    )
                }
                return result
            }
            if (result is AiTurnOutcome.Error) {
                lastError = result
            }
        }
        return lastError ?: AiTurnOutcome.Error("এই মুহূর্তে কোনো AI প্রোভাইডার থেকে উত্তর পাওয়া যায়নি।")
    }

    /**
     * Dual OpenRouter AI Arbitrated Plan Execution:
     * - Primary AI answers first unless `preferBackupAi = true` or Primary fails/times out.
     * - Full conversation history & memories are preserved seamlessly across switch.
     */
    suspend fun processTurnArbitrated(
        userText: String,
        history: List<ChatMessageEntity>,
        memories: List<MemoryEntity>,
        settings: AyraSettings,
        requiresToolCalling: Boolean = true,
        preferBackupAi: Boolean = false,
        actionId: String = arbitrationController.createActionId()
    ): DualAiTurnResult {
        val backupReady = isBackupOpenRouterReady(settings)
        val result = arbitrationController.arbitratePlanTurn(
            hasBackupReady = backupReady,
            preferBackupAi = preferBackupAi,
            actionId = actionId,
            runPrimary = { processTurn(userText, history, memories, settings, requiresToolCalling) },
            runBackup = { runBackupOpenRouterTurnPlan(userText, history, memories, settings) }
        )
        _diagnostics.update { cur ->
            cur.copy(
                activeRespondingAiRole = result.respondingRole,
                failoverNotice = if (result.failoverTriggered && result.outcome is AiTurnOutcome.PlanSuccess) {
                    "Primary AI ব্যর্থ হওয়ায় Backup AI দিয়ে উত্তর দেওয়া হয়েছে।"
                } else cur.failoverNotice
            )
        }
        return result
    }

    private suspend fun runBackupOpenRouterTurnPlan(
        userText: String,
        history: List<ChatMessageEntity>,
        memories: List<MemoryEntity>,
        settings: AyraSettings
    ): AiTurnOutcome {
        val backupKey = openAiCompatClient.configuredBackupOpenRouterKey()
        if (backupKey.isBlank()) {
            return AiTurnOutcome.Error("Backup OpenRouter API Key সংযুক্ত নেই।", isAppCheckOrConfig = true)
        }
        val modelId = settings.openRouterBackupKeyModelId.trim()
            .ifBlank { _diagnostics.value.openRouterBackupSelectedModel.trim() }
        if (modelId.isBlank()) {
            return AiTurnOutcome.Error("Backup OpenRouter মডেল নির্ধারিত নেই।", isAppCheckOrConfig = true)
        }
        val sysText = buildSystemPromptText(settings, memories, extraJsonInstruction = true)
        return try {
            val startedAt = System.currentTimeMillis()
            val res = withTimeout(FALLBACK_TIMEOUT_MS) {
                openAiCompatClient.requestStructuredJson(
                    provider = AiProviderType.OPENROUTER,
                    modelId = modelId,
                    systemPrompt = sysText,
                    messages = buildOpenAiMessages(history, userText),
                    apiKeyOverride = backupKey
                )
            }
            res.fold(
                onSuccess = { (jsonStr, usage) ->
                    val latency = (System.currentTimeMillis() - startedAt).coerceAtLeast(1L)
                    val parsed = parseTurnPlanJson(jsonStr, settings, AiProviderType.OPENROUTER)
                    if (parsed is AiTurnOutcome.PlanSuccess) {
                        _diagnostics.update {
                            it.copy(
                                openRouterBackupHealth = ProviderHealthStatus.Connected("Backup OpenRouter ($modelId)"),
                                openRouterBackupSelectedModel = modelId,
                                openRouterBackupLastError = null,
                                openRouterBackupUsageOrCredits = usage,
                                lastFirstTokenLatencyMs = latency,
                                lastFullResponseLatencyMs = latency
                            )
                        }
                    }
                    parsed
                },
                onFailure = { err ->
                    val classified = classifyError(err)
                    _diagnostics.update {
                        it.copy(
                            openRouterBackupHealth = ProviderHealthStatus.Failed(classified.message),
                            openRouterBackupLastError = classified.message
                        )
                    }
                    classified
                }
            )
        } catch (_: TimeoutCancellationException) {
            val err = "Backup OpenRouter ($modelId) উত্তর দিতে সময় বেশি নিয়েছে।"
            _diagnostics.update { it.copy(openRouterBackupHealth = ProviderHealthStatus.Failed(err), openRouterBackupLastError = err) }
            AiTurnOutcome.Error(err)
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            val classified = classifyError(e)
            _diagnostics.update { it.copy(openRouterBackupHealth = ProviderHealthStatus.Failed(classified.message), openRouterBackupLastError = classified.message) }
            classified
        }
    }

    suspend fun streamConversationalReplyArbitrated(
        userText: String,
        history: List<ChatMessageEntity>,
        memories: List<MemoryEntity>,
        settings: AyraSettings,
        preferBackupAi: Boolean = false,
        actionId: String = arbitrationController.createActionId(),
        onPartialDisplay: (String) -> Unit,
        onSentenceReady: suspend (String) -> Unit
    ): DualAiStreamResult {
        val backupReady = isBackupOpenRouterReady(settings)
        var primaryEmitted = false
        val res = arbitrationController.arbitrateStreamingTurn(
            hasBackupReady = backupReady,
            preferBackupAi = preferBackupAi,
            actionId = actionId,
            hasEmittedOutput = { primaryEmitted },
            runPrimary = {
                streamConversationalReply(
                    userText = userText,
                    history = history,
                    memories = memories,
                    settings = settings,
                    onPartialDisplay = { partial ->
                        if (partial.isNotEmpty()) primaryEmitted = true
                        onPartialDisplay(partial)
                    },
                    onSentenceReady = { sentence ->
                        if (sentence.isNotBlank()) primaryEmitted = true
                        onSentenceReady(sentence)
                    }
                )
            },
            runBackup = {
                streamBackupOpenRouterReply(userText, history, memories, settings, onPartialDisplay, onSentenceReady)
            }
        )
        _diagnostics.update { cur ->
            cur.copy(
                activeRespondingAiRole = res.respondingRole,
                failoverNotice = if (res.failoverTriggered && res.result.isSuccess) {
                    "Primary AI ব্যর্থ হওয়ায় Backup AI দিয়ে উত্তর দেওয়া হয়েছে।"
                } else cur.failoverNotice
            )
        }
        return res
    }

    private suspend fun streamBackupOpenRouterReply(
        userText: String,
        history: List<ChatMessageEntity>,
        memories: List<MemoryEntity>,
        settings: AyraSettings,
        onPartialDisplay: (String) -> Unit,
        onSentenceReady: suspend (String) -> Unit
    ): Result<Pair<String, AiProviderType>> {
        val backupKey = openAiCompatClient.configuredBackupOpenRouterKey()
        val modelId = settings.openRouterBackupKeyModelId.trim()
            .ifBlank { _diagnostics.value.openRouterBackupSelectedModel.trim() }
        if (backupKey.isBlank() || modelId.isBlank()) {
            return Result.failure(IllegalStateException("Backup OpenRouter সংযুক্ত নেই।"))
        }
        val sysText = buildSystemPromptText(settings, memories, extraJsonInstruction = false)
        val splitter = SentenceStreamSplitter()
        val acc = StringBuilder()
        var emitted = false
        val startedAt = System.currentTimeMillis()
        var firstTokenMs = 0L
        return try {
            val res = withTimeout(FALLBACK_TIMEOUT_MS) {
                openAiCompatClient.streamChatCompletion(
                    provider = AiProviderType.OPENROUTER,
                    modelId = modelId,
                    systemPrompt = sysText,
                    messages = buildOpenAiMessages(history, userText),
                    apiKeyOverride = backupKey,
                    onDelta = { delta ->
                        if (delta.isNotEmpty()) {
                            if (firstTokenMs == 0L) firstTokenMs = (System.currentTimeMillis() - startedAt).coerceAtLeast(1L)
                            emitted = true
                            acc.append(delta)
                            onPartialDisplay(acc.toString())
                            splitter.append(delta).forEach { onSentenceReady(it) }
                        }
                    }
                )
            }
            val (out, usage) = res.getOrThrow()
            val trailing = splitter.flushRemaining()
            if (trailing.isNotBlank()) {
                emitted = true
                onSentenceReady(trailing)
            }
            val latency = (System.currentTimeMillis() - startedAt).coerceAtLeast(1L)
            val cleanReply = sanitizeAssistantReplyText(
                raw = if (containsBengaliScript(out)) out.trim() else translateToBengaliIfNeeded(out, settings),
                userQuery = userText
            )
            _diagnostics.update {
                it.copy(
                    openRouterBackupHealth = ProviderHealthStatus.Connected("Backup OpenRouter ($modelId)"),
                    openRouterBackupSelectedModel = modelId,
                    openRouterBackupLastError = null,
                    openRouterBackupUsageOrCredits = usage,
                    lastFirstTokenLatencyMs = if (firstTokenMs > 0L) firstTokenMs else latency,
                    lastFullResponseLatencyMs = latency
                )
            }
            Result.success(cleanReply to AiProviderType.OPENROUTER)
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            val safeMsg = sanitizeAgainstAllKeys(e.localizedMessage ?: "Backup OpenRouter ব্যর্থ হয়েছে।")
            _diagnostics.update {
                it.copy(openRouterBackupHealth = ProviderHealthStatus.Failed(safeMsg), openRouterBackupLastError = safeMsg)
            }
            if (emitted || e is AlreadyStreamedException) {
                Result.failure(AlreadyStreamedException(safeMsg))
            } else {
                Result.failure(IllegalStateException(safeMsg))
            }
        }
    }

    /**
     * Low-latency streaming path across all 6 dedicated AI providers + Universal Optional AI.
     * Supports single slot or multi-slot auto failover BEFORE any sentence/chunk emits.
     * NEVER triggers fallback on a valid short response, and NEVER duplicates streamed text/TTS.
     */
    suspend fun streamConversationalReply(
        userText: String,
        history: List<ChatMessageEntity>,
        memories: List<MemoryEntity>,
        settings: AyraSettings,
        onPartialDisplay: (String) -> Unit,
        onSentenceReady: suspend (String) -> Unit
    ): Result<Pair<String, AiProviderType>> {
        val routing = resolveDepartmentRouting(userText = userText, settings = settings)
        val providersOrder = routing.orderedProviders
        if (providersOrder.isEmpty()) {
            return Result.failure(
                IllegalStateException(
                    routing.limitationMessageBn
                        ?: "API KEY বিভাগ ${settings.activeApiGroupId}-এ কোনো AI প্রোভাইডার সংযুক্ত নেই। Settings → API KEY SETTINGS থেকে OpenRouter, Gemini বা Groq যুক্ত করুন।"
                )
            )
        }

        val systemText = buildSystemPromptText(settings, memories, extraJsonInstruction = false)
        var lastException: Exception? = null

        for ((index, provider) in providersOrder.withIndex()) {
            val splitter = SentenceStreamSplitter()
            var emittedAnyDisplayOrSentence = false
            val acc = StringBuilder()
            val startedAt = System.currentTimeMillis()
            var firstTokenMs = 0L

            try {
                val fullText = when (provider) {
                    AiProviderType.GEMINI -> {
                        val modelId = effectiveGeminiModel(settings)
                        val timeoutMs = if (index == 0) PRIMARY_TIMEOUT_MS else FALLBACK_TIMEOUT_MS
                        val res = withTimeout(timeoutMs) {
                            geminiClient.streamChatCompletion(
                                modelId = modelId,
                                systemPrompt = systemText,
                                messages = buildGeminiMessages(history, userText),
                                onDelta = { delta ->
                                    if (delta.isNotEmpty()) {
                                        if (firstTokenMs == 0L) {
                                            firstTokenMs = (System.currentTimeMillis() - startedAt).coerceAtLeast(1L)
                                        }
                                        emittedAnyDisplayOrSentence = true
                                        acc.append(delta)
                                        onPartialDisplay(acc.toString())
                                        splitter.append(delta).forEach { sentence ->
                                            onSentenceReady(sentence)
                                        }
                                    }
                                }
                            )
                        }
                        val out = res.getOrThrow()
                        _diagnostics.update {
                            it.copy(
                                geminiHealth = ProviderHealthStatus.Connected("Gemini (${settings.effectiveGeminiModelLabel()})"),
                                geminiLastError = null
                            )
                        }
                        out
                    }

                    AiProviderType.GROQ -> {
                        val modelId = effectiveGroqModel(settings)
                        val timeoutMs = if (index == 0) PRIMARY_TIMEOUT_MS else FALLBACK_TIMEOUT_MS
                        val res = withTimeout(timeoutMs) {
                            groqClient.streamChatCompletion(
                                modelId = modelId,
                                systemPrompt = systemText,
                                messages = buildOpenAiMessages(history, userText),
                                onDelta = { delta ->
                                    if (delta.isNotEmpty()) {
                                        if (firstTokenMs == 0L) {
                                            firstTokenMs = (System.currentTimeMillis() - startedAt).coerceAtLeast(1L)
                                        }
                                        emittedAnyDisplayOrSentence = true
                                        acc.append(delta)
                                        onPartialDisplay(acc.toString())
                                        splitter.append(delta).forEach { sentence ->
                                            onSentenceReady(sentence)
                                        }
                                    }
                                }
                            )
                        }
                        val out = res.getOrThrow()
                        _diagnostics.update {
                            it.copy(
                                groqHealth = ProviderHealthStatus.Connected("Groq ($modelId)"),
                                groqLastError = null
                            )
                        }
                        out
                    }

                    AiProviderType.OPENROUTER -> {
                        val candidates = buildOpenRouterFailoverChain(settings, requiresToolCalling = false)
                            .ifEmpty { listOf(effectiveDedicatedModel(provider, settings)) }
                        val timeoutMs = if (index == 0) PRIMARY_TIMEOUT_MS else FALLBACK_TIMEOUT_MS
                        var usedModel = candidates.first()
                        var openRouterReply: Pair<String, String>? = null
                        var lastOrErr: Throwable? = null
                        for (candidateModel in candidates) {
                            if (emittedAnyDisplayOrSentence) break
                            val res = withTimeout(timeoutMs) {
                                openAiCompatClient.streamChatCompletion(
                                    provider = provider,
                                    modelId = candidateModel,
                                    systemPrompt = systemText,
                                    messages = buildOpenAiMessages(history, userText),
                                    onDelta = { delta ->
                                        if (delta.isNotEmpty()) {
                                            if (firstTokenMs == 0L) {
                                                firstTokenMs = (System.currentTimeMillis() - startedAt).coerceAtLeast(1L)
                                            }
                                            emittedAnyDisplayOrSentence = true
                                            acc.append(delta)
                                            onPartialDisplay(acc.toString())
                                            splitter.append(delta).forEach { sentence ->
                                                onSentenceReady(sentence)
                                            }
                                        }
                                    }
                                )
                            }
                            if (res.isSuccess) {
                                usedModel = candidateModel
                                openRouterReply = res.getOrThrow()
                                break
                            } else {
                                lastOrErr = res.exceptionOrNull()
                                val cat = (lastOrErr as? DedicatedProviderHttpException)?.category
                                if (cat == ProviderFailureCategory.AUTH_OR_KEY || emittedAnyDisplayOrSentence) {
                                    throw lastOrErr!!
                                }
                            }
                        }
                        val (out, usage) = openRouterReply ?: throw (lastOrErr ?: IllegalStateException("OpenRouter মডেল উত্তর দেয়নি।"))
                        providerManager.updateUsageInfo(provider, usage)
                        updateDedicatedProviderSlot(provider) {
                            it.copy(
                                health = ProviderHealthStatus.Connected("${provider.label} ($usedModel)"),
                                selectedModel = usedModel,
                                lastError = null,
                                usageOrCredits = usage
                            )
                        }
                        out
                    }

                    AiProviderType.AIMLAPI, AiProviderType.OPENAI, AiProviderType.ZAI -> {
                        val modelId = effectiveDedicatedModel(provider, settings)
                        val timeoutMs = if (index == 0) PRIMARY_TIMEOUT_MS else FALLBACK_TIMEOUT_MS
                        val res = withTimeout(timeoutMs) {
                            openAiCompatClient.streamChatCompletion(
                                provider = provider,
                                modelId = modelId,
                                systemPrompt = systemText,
                                messages = buildOpenAiMessages(history, userText),
                                onDelta = { delta ->
                                    if (delta.isNotEmpty()) {
                                        if (firstTokenMs == 0L) {
                                            firstTokenMs = (System.currentTimeMillis() - startedAt).coerceAtLeast(1L)
                                        }
                                        emittedAnyDisplayOrSentence = true
                                        acc.append(delta)
                                        onPartialDisplay(acc.toString())
                                        splitter.append(delta).forEach { sentence ->
                                            onSentenceReady(sentence)
                                        }
                                    }
                                }
                            )
                        }
                        val (out, usage) = res.getOrThrow()
                        providerManager.updateUsageInfo(provider, usage)
                        updateDedicatedProviderSlot(provider) {
                            it.copy(
                                health = ProviderHealthStatus.Connected("${provider.label} ($modelId)"),
                                selectedModel = modelId,
                                lastError = null,
                                usageOrCredits = usage
                            )
                        }
                        out
                    }

                    AiProviderType.OPTIONAL -> {
                        val modelId = effectiveOptionalModel(settings)
                        val providerLabel = settings.effectiveOptionalProviderLabel()
                        val timeoutMs = if (index == 0) PRIMARY_TIMEOUT_MS else FALLBACK_TIMEOUT_MS
                        val res = withTimeout(timeoutMs) {
                            optionalClient.streamChatCompletion(
                                providerName = providerLabel,
                                baseUrl = settings.effectiveOptionalBaseUrl(),
                                protocol = settings.optionalProtocol,
                                modelId = modelId,
                                systemPrompt = systemText,
                                messages = buildOpenAiMessages(history, userText),
                                onDelta = { delta ->
                                    if (delta.isNotEmpty()) {
                                        if (firstTokenMs == 0L) {
                                            firstTokenMs = (System.currentTimeMillis() - startedAt).coerceAtLeast(1L)
                                        }
                                        emittedAnyDisplayOrSentence = true
                                        acc.append(delta)
                                        onPartialDisplay(acc.toString())
                                        splitter.append(delta).forEach { sentence ->
                                            onSentenceReady(sentence)
                                        }
                                    }
                                }
                            )
                        }
                        val out = res.getOrThrow()
                        _diagnostics.update {
                            it.copy(
                                optionalHealth = ProviderHealthStatus.Connected("$providerLabel ($modelId)"),
                                optionalLastError = null
                            )
                        }
                        out
                    }
                }

                // Short valid response guard: flush whatever arrived and return success WITHOUT triggering fallback
                val trailing = splitter.flushRemaining()
                if (trailing.isNotBlank()) {
                    emittedAnyDisplayOrSentence = true
                    onSentenceReady(trailing)
                }

                val latency = (System.currentTimeMillis() - startedAt).coerceAtLeast(1L)
                val effectiveFirstTokenMs = if (firstTokenMs > 0L) firstTokenMs else latency
                val usage = when (provider) {
                    AiProviderType.GEMINI -> geminiClient.lastUsageInfo
                    AiProviderType.GROQ -> groqClient.lastUsageInfo
                    else -> providerManager.getMetrics(provider).usageOrCredits
                }
                providerManager.recordSuccess(provider, effectiveDedicatedModel(provider, settings), latency, usage)
                syncLegacySlotToProviderStatuses(provider)

                val cleanReply = if (containsBengaliScript(fullText)) {
                    fullText.trim()
                } else {
                    translateToBengaliIfNeeded(fullText, settings)
                }

                val failoverNotice = if (index > 0) {
                    "${providersOrder.first().label} ব্যর্থ হওয়ায় ${provider.label} দিয়ে উত্তর দেওয়া হয়েছে।"
                } else null

                _diagnostics.update {
                    it.copy(
                        lastUsedProvider = provider,
                        failoverNotice = failoverNotice,
                        lastFirstTokenLatencyMs = effectiveFirstTokenMs,
                        lastFullResponseLatencyMs = latency
                    )
                }
                return Result.success(cleanReply to provider)
            } catch (ce: CancellationException) {
                if (ce is TimeoutCancellationException && !emittedAnyDisplayOrSentence) {
                    val timeoutMsg = "${provider.label} উত্তর দিতে সময় বেশি নিয়েছে।"
                    markProviderFailure(provider, timeoutMsg, ProviderFailureCategory.TIMEOUT)
                    lastException = ce
                    continue
                }
                throw ce
            } catch (e: Exception) {
                val safeMsg = sanitizeAgainstAllKeys(
                    e.localizedMessage ?: "${provider.label} থেকে উত্তর পাওয়া যায়নি।"
                )
                Log.w(TAG, "Streaming conversational reply failed for $provider: $safeMsg")
                val (cat, retry) = MultiAiProviderManager.classifyErrorMessage(e)
                markProviderFailure(provider, safeMsg, cat, retry)
                lastException = IllegalStateException(safeMsg)

                // Strict no-duplicate rule: if partial text/speech already streamed out, do NOT fail over
                if (emittedAnyDisplayOrSentence || e is AlreadyStreamedException) {
                    return Result.failure(AlreadyStreamedException(safeMsg))
                }
            }
        }
        return Result.failure(lastException ?: IllegalStateException("AI উত্তর পাওয়া যায়নি।"))
    }

    private fun markProviderFailure(
        provider: AiProviderType,
        safeMsg: String,
        category: ProviderFailureCategory = ProviderFailureCategory.UNKNOWN,
        retryAfterSeconds: Long? = null
    ) {
        providerManager.recordFailure(provider, category, safeMsg, retryAfterSeconds)
        val metrics = providerManager.getMetrics(provider)
        when (provider) {
            AiProviderType.GEMINI -> _diagnostics.update {
                it.copy(
                    geminiHealth = ProviderHealthStatus.Failed(safeMsg),
                    geminiLastError = safeMsg
                )
            }
            AiProviderType.GROQ -> _diagnostics.update {
                it.copy(
                    groqHealth = ProviderHealthStatus.Failed(safeMsg),
                    groqLastError = safeMsg
                )
            }
            AiProviderType.OPTIONAL -> _diagnostics.update {
                it.copy(
                    optionalHealth = ProviderHealthStatus.Failed(safeMsg),
                    optionalLastError = safeMsg
                )
            }
            AiProviderType.OPENROUTER, AiProviderType.AIMLAPI, AiProviderType.OPENAI, AiProviderType.ZAI -> {
                updateDedicatedProviderSlot(provider) {
                    it.copy(
                        health = ProviderHealthStatus.Failed(safeMsg),
                        lastError = safeMsg,
                        cooldownUntilMs = metrics.cooldownUntilMs,
                        reliabilityScore = metrics.reliabilityScore
                    )
                }
            }
        }
        syncLegacySlotToProviderStatuses(provider)
    }

    private suspend fun runGeminiTurnPlan(
        userText: String,
        history: List<ChatMessageEntity>,
        memories: List<MemoryEntity>,
        settings: AyraSettings
    ): AiTurnOutcome {
        if (!geminiClient.isConfigured()) {
            val err = "Gemini API Key সংযুক্ত নেই।"
            _diagnostics.update { it.copy(geminiHealth = ProviderHealthStatus.Unconfigured, geminiLastError = err) }
            return AiTurnOutcome.Error(err, isAppCheckOrConfig = true)
        }
        val modelId = effectiveGeminiModel(settings)
        if (modelId.isBlank()) {
            val err = "Gemini মডেল এখনো নির্বাচন করা হয়নি। Settings → API Connect থেকে সংযোগ করুন।"
            _diagnostics.update { it.copy(geminiHealth = ProviderHealthStatus.Unconfigured, geminiLastError = err) }
            return AiTurnOutcome.Error(err, isAppCheckOrConfig = true)
        }

        val sysText = buildSystemPromptText(settings, memories, extraJsonInstruction = true)
        val modelInfo = _diagnostics.value.detectedGeminiModels.firstOrNull { it.id == modelId }
        val supportsJson = modelInfo?.supportsJsonMode ?: !GeminiClient.isGemmaModel(modelId)

        return try {
            val res = withTimeout(PRIMARY_TIMEOUT_MS) {
                geminiClient.requestStructuredJson(
                    modelId = modelId,
                    systemPrompt = sysText,
                    messages = buildGeminiMessages(history, userText),
                    supportsJsonMode = supportsJson
                )
            }
            res.fold(
                onSuccess = { jsonStr ->
                    val parsed = parseTurnPlanJson(jsonStr, settings, AiProviderType.GEMINI)
                    if (parsed is AiTurnOutcome.PlanSuccess) {
                        _diagnostics.update {
                            it.copy(
                                geminiHealth = ProviderHealthStatus.Connected("Gemini (${settings.effectiveGeminiModelLabel()})"),
                                geminiLastError = null
                            )
                        }
                    }
                    parsed
                },
                onFailure = { err ->
                    val classified = classifyError(err)
                    markProviderFailure(AiProviderType.GEMINI, classified.message)
                    classified
                }
            )
        } catch (_: TimeoutCancellationException) {
            val err = "Gemini উত্তর দিতে সময় বেশি নিয়েছে।"
            markProviderFailure(AiProviderType.GEMINI, err)
            AiTurnOutcome.Error(err)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val classified = classifyError(e)
            markProviderFailure(AiProviderType.GEMINI, classified.message)
            classified
        }
    }

    private suspend fun runGroqTurnPlan(
        userText: String,
        history: List<ChatMessageEntity>,
        memories: List<MemoryEntity>,
        settings: AyraSettings
    ): AiTurnOutcome {
        if (!groqClient.isConfigured()) {
            val err = "Groq API Key সংযুক্ত নেই।"
            _diagnostics.update { it.copy(groqHealth = ProviderHealthStatus.Unconfigured, groqLastError = err) }
            return AiTurnOutcome.Error(err, isAppCheckOrConfig = true)
        }
        val modelId = effectiveGroqModel(settings)
        if (modelId.isBlank()) {
            val err = "Groq মডেল নির্ধারিত নেই।"
            _diagnostics.update { it.copy(groqHealth = ProviderHealthStatus.Unconfigured, groqLastError = err) }
            return AiTurnOutcome.Error(err, isAppCheckOrConfig = true)
        }

        val sysText = buildSystemPromptText(settings, memories, extraJsonInstruction = true)
        return try {
            val res = withTimeout(FALLBACK_TIMEOUT_MS) {
                groqClient.requestStructuredJson(
                    modelId = modelId,
                    systemPrompt = sysText,
                    messages = buildOpenAiMessages(history, userText)
                )
            }
            res.fold(
                onSuccess = { jsonStr ->
                    val parsed = parseTurnPlanJson(jsonStr, settings, AiProviderType.GROQ)
                    if (parsed is AiTurnOutcome.PlanSuccess) {
                        _diagnostics.update {
                            it.copy(
                                groqHealth = ProviderHealthStatus.Connected("Groq ($modelId)"),
                                groqLastError = null
                            )
                        }
                    }
                    parsed
                },
                onFailure = { err ->
                    val classified = classifyError(err)
                    markProviderFailure(AiProviderType.GROQ, classified.message)
                    classified
                }
            )
        } catch (_: TimeoutCancellationException) {
            val err = "Groq উত্তর দিতে সময় বেশি নিয়েছে।"
            markProviderFailure(AiProviderType.GROQ, err)
            AiTurnOutcome.Error(err)
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            val classified = classifyError(e)
            markProviderFailure(AiProviderType.GROQ, classified.message)
            classified
        }
    }

    private suspend fun runOptionalTurnPlan(
        userText: String,
        history: List<ChatMessageEntity>,
        memories: List<MemoryEntity>,
        settings: AyraSettings
    ): AiTurnOutcome {
        if (!optionalClient.isConfigured()) {
            val err = "Optional AI API Key সংযুক্ত নেই।"
            _diagnostics.update { it.copy(optionalHealth = ProviderHealthStatus.Unconfigured, optionalLastError = err) }
            return AiTurnOutcome.Error(err, isAppCheckOrConfig = true)
        }
        val modelId = effectiveOptionalModel(settings)
        if (modelId.isBlank()) {
            val err = "Optional AI মডেল নির্ধারিত নেই।"
            _diagnostics.update { it.copy(optionalHealth = ProviderHealthStatus.Unconfigured, optionalLastError = err) }
            return AiTurnOutcome.Error(err, isAppCheckOrConfig = true)
        }

        val providerName = settings.effectiveOptionalProviderLabel()
        val modelInfo = _diagnostics.value.detectedOptionalModels.firstOrNull { it.id == modelId }
        val supportsJson = modelInfo?.supportsJsonMode ?: true
        val sysText = buildSystemPromptText(settings, memories, extraJsonInstruction = true)

        return try {
            val res = withTimeout(FALLBACK_TIMEOUT_MS) {
                optionalClient.requestStructuredJson(
                    providerName = providerName,
                    baseUrl = settings.effectiveOptionalBaseUrl(),
                    protocol = settings.optionalProtocol,
                    modelId = modelId,
                    systemPrompt = sysText,
                    messages = buildOpenAiMessages(history, userText),
                    supportsJsonMode = supportsJson
                )
            }
            res.fold(
                onSuccess = { jsonStr ->
                    val parsed = parseTurnPlanJson(jsonStr, settings, AiProviderType.OPTIONAL)
                    if (parsed is AiTurnOutcome.PlanSuccess) {
                        _diagnostics.update {
                            it.copy(
                                optionalHealth = ProviderHealthStatus.Connected("$providerName ($modelId)"),
                                optionalLastError = null
                            )
                        }
                    }
                    parsed
                },
                onFailure = { err ->
                    val classified = classifyError(err)
                    markProviderFailure(AiProviderType.OPTIONAL, classified.message)
                    classified
                }
            )
        } catch (_: TimeoutCancellationException) {
            val err = "$providerName উত্তর দিতে সময় বেশি নিয়েছে।"
            markProviderFailure(AiProviderType.OPTIONAL, err, ProviderFailureCategory.TIMEOUT)
            AiTurnOutcome.Error(err)
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            val classified = classifyError(e)
            val (cat, retry) = MultiAiProviderManager.classifyErrorMessage(e)
            markProviderFailure(AiProviderType.OPTIONAL, classified.message, cat, retry)
            classified
        }
    }

    private suspend fun runDedicatedOpenAiTurnPlan(
        provider: AiProviderType,
        userText: String,
        history: List<ChatMessageEntity>,
        memories: List<MemoryEntity>,
        settings: AyraSettings
    ): AiTurnOutcome {
        if (!openAiCompatClient.isConfigured(provider)) {
            val err = "${provider.label} API Key সংযুক্ত নেই।"
            updateDedicatedProviderSlot(provider) { it.copy(health = ProviderHealthStatus.Unconfigured, lastError = err) }
            return AiTurnOutcome.Error(err, isAppCheckOrConfig = true)
        }
        val candidates = if (provider == AiProviderType.OPENROUTER) {
            buildOpenRouterFailoverChain(settings, requiresToolCalling = true).ifEmpty {
                listOf(effectiveDedicatedModel(provider, settings)).filter { it.isNotBlank() }
            }
        } else {
            listOf(effectiveDedicatedModel(provider, settings)).filter { it.isNotBlank() }
        }
        if (candidates.isEmpty()) {
            val err = "${provider.label} মডেল নির্ধারিত নেই।"
            updateDedicatedProviderSlot(provider) { it.copy(health = ProviderHealthStatus.Unconfigured, lastError = err) }
            return AiTurnOutcome.Error(err, isAppCheckOrConfig = true)
        }

        val sysText = buildSystemPromptText(settings, memories, extraJsonInstruction = true)
        var lastOutcome: AiTurnOutcome.Error? = null
        for (modelId in candidates) {
            try {
                val res = withTimeout(FALLBACK_TIMEOUT_MS) {
                    openAiCompatClient.requestStructuredJson(
                        provider = provider,
                        modelId = modelId,
                        systemPrompt = sysText,
                        messages = buildOpenAiMessages(history, userText)
                    )
                }
                val turnOutcome = res.fold(
                    onSuccess = { (jsonStr, usage) ->
                        providerManager.updateUsageInfo(provider, usage)
                        val parsed = parseTurnPlanJson(jsonStr, settings, provider)
                        if (parsed is AiTurnOutcome.PlanSuccess) {
                            updateDedicatedProviderSlot(provider) {
                                it.copy(
                                    health = ProviderHealthStatus.Connected("${provider.label} ($modelId)"),
                                    selectedModel = modelId,
                                    lastError = null,
                                    usageOrCredits = usage
                                )
                            }
                        }
                        parsed
                    },
                    onFailure = { err ->
                        val classified = classifyError(err)
                        val (cat, retry) = MultiAiProviderManager.classifyErrorMessage(err)
                        markProviderFailure(provider, classified.message, cat, retry)
                        classified
                    }
                )
                if (turnOutcome is AiTurnOutcome.PlanSuccess) return turnOutcome
                if (turnOutcome is AiTurnOutcome.Error) {
                    lastOutcome = turnOutcome
                    if (turnOutcome.isAppCheckOrConfig) return turnOutcome
                }
            } catch (_: TimeoutCancellationException) {
                val err = "${provider.label} ($modelId) উত্তর দিতে সময় বেশি নিয়েছে।"
                markProviderFailure(provider, err, ProviderFailureCategory.TIMEOUT)
                lastOutcome = AiTurnOutcome.Error(err)
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                val classified = classifyError(e)
                val (cat, retry) = MultiAiProviderManager.classifyErrorMessage(e)
                markProviderFailure(provider, classified.message, cat, retry)
                lastOutcome = classified
            }
        }
        return lastOutcome ?: AiTurnOutcome.Error("${provider.label} থেকে উত্তর পাওয়া যায়নি।")
    }

    private suspend fun parseTurnPlanJson(
        rawJson: String,
        settings: AyraSettings,
        provider: AiProviderType
    ): AiTurnOutcome {
        if (rawJson.isBlank()) {
            return AiTurnOutcome.Error("AYRA AI এই মুহূর্তে উত্তর তৈরি করতে পারেনি।")
        }
        val cleanJson = extractJsonObjectString(rawJson)
        return try {
            val json = JSONObject(cleanJson)
            val intentName = json.optString("intent", AyraIntentType.CHAT.name)
            val intent = runCatching { AyraIntentType.valueOf(intentName) }.getOrDefault(AyraIntentType.CHAT)

            val rawReply = json.optString("replyText").ifBlank { "আমি সাহায্য করতে প্রস্তুত।" }
            val ensuredBengaliReply = translateToBengaliIfNeeded(rawReply, settings)

            AiTurnOutcome.PlanSuccess(
                AyraTurnPlan(
                    intent = intent,
                    replyText = ensuredBengaliReply,
                    responseLanguage = "bn",
                    targetAppOrContact = json.optString("targetAppOrContact", ""),
                    phoneNumber = json.optString("phoneNumber", ""),
                    messageBody = json.optString("messageBody", ""),
                    urlOrQuery = json.optString("urlOrQuery", ""),
                    alarmHour = json.optInt("alarmHour", -1),
                    alarmMinute = json.optInt("alarmMinute", -1),
                    reminderMinutesFromNow = json.optInt("reminderMinutesFromNow", 0),
                    memoryContent = json.optString("memoryContent", ""),
                    memoryCategory = json.optString("memoryCategory", "general"),
                    noteTitle = json.optString("noteTitle", ""),
                    noteContent = json.optString("noteContent", ""),
                    screenTargetText = json.optString("screenTargetText", ""),
                    isGroupChat = json.optBoolean("isGroupChat", false),
                    needsClarification = json.optBoolean("needsClarification", false),
                    usedProvider = provider
                )
            )
        } catch (_: Exception) {
            if (containsBengaliScript(rawJson)) {
                AiTurnOutcome.PlanSuccess(
                    AyraTurnPlan(
                        intent = AyraIntentType.CHAT,
                        replyText = rawJson.trim(),
                        usedProvider = provider
                    )
                )
            } else {
                AiTurnOutcome.Error("AI উত্তরের ফরম্যাট পড়া যায়নি।")
            }
        }
    }

    suspend fun streamMultimodalOrTextAnalysis(
        promptText: String,
        bitmap: Bitmap?,
        history: List<ChatMessageEntity>,
        memories: List<MemoryEntity>,
        settings: AyraSettings,
        onChunk: (String) -> Unit
    ): Result<String> {
        val scaledBitmap = bitmap?.let { downscaleBitmap(it, maxDimension = 1024) }
        val routing = resolveDepartmentRouting(
            userText = promptText,
            settings = settings,
            hasVisualInput = scaledBitmap != null,
            requiresImageVision = scaledBitmap != null
        )
        val order = routing.orderedProviders
        if (order.isEmpty()) {
            return Result.failure(
                IllegalStateException(
                    routing.limitationMessageBn
                        ?: "API KEY বিভাগ ${settings.activeApiGroupId}-এ ছবি বা টেক্সট বিশ্লেষণের জন্য সক্রিয় প্রোভাইডার নেই।"
                )
            )
        }
        val visionProviders = setOf(
            AiProviderType.GEMINI,
            AiProviderType.OPENROUTER,
            AiProviderType.OPENAI,
            AiProviderType.AIMLAPI,
            AiProviderType.GROQ
        )
        if (scaledBitmap != null && order.none { p ->
                p in visionProviders && AiDepartmentOrchestrator.supportsVision(p, effectiveDedicatedModel(p, settings))
            }) {
            return Result.failure(
                IllegalStateException("বর্তমান নির্বাচিত মডেলে ছবি বা স্ক্রিন ভিশন সমর্থিত নয়। Settings → API KEY SETTINGS থেকে ভিশন-সমর্থিত মডেল নির্বাচন করুন।")
            )
        }

        val systemText = buildSystemPromptText(settings, memories, extraJsonInstruction = false)
        var lastFailure: Exception? = null

        for ((index, provider) in order.withIndex()) {
            if (scaledBitmap != null && !AiDepartmentOrchestrator.supportsVision(provider, effectiveDedicatedModel(provider, settings))) continue
            val acc = StringBuilder()
            var emitted = false

            try {
                val rawReply = when (provider) {
                    AiProviderType.GEMINI -> {
                        val modelId = effectiveGeminiModel(settings)
                        val res = withTimeout(FALLBACK_TIMEOUT_MS) {
                            geminiClient.streamChatCompletion(
                                modelId = modelId,
                                systemPrompt = systemText,
                                messages = buildGeminiMessages(history, promptText),
                                bitmap = scaledBitmap,
                                onDelta = { delta ->
                                    if (delta.isNotEmpty()) {
                                        emitted = true
                                        acc.append(delta)
                                        onChunk(acc.toString())
                                    }
                                }
                            )
                        }
                        res.getOrThrow()
                    }

                    AiProviderType.GROQ -> {
                        val modelId = effectiveGroqModel(settings)
                        val res = withTimeout(FALLBACK_TIMEOUT_MS) {
                            groqClient.streamChatCompletion(
                                modelId = modelId,
                                systemPrompt = systemText,
                                messages = buildOpenAiMessages(history, promptText),
                                onDelta = { delta ->
                                    if (delta.isNotEmpty()) {
                                        emitted = true
                                        acc.append(delta)
                                        onChunk(acc.toString())
                                    }
                                }
                            )
                        }
                        res.getOrThrow()
                    }

                    AiProviderType.OPENROUTER -> {
                        val candidates = buildOpenRouterFailoverChain(settings, requiresToolCalling = false)
                            .ifEmpty { listOf(effectiveDedicatedModel(provider, settings)) }
                        var openRouterReply: Pair<String, String>? = null
                        var lastOrErr: Throwable? = null
                        for (candidateModel in candidates) {
                            if (emitted) break
                            val res = withTimeout(FALLBACK_TIMEOUT_MS) {
                                openAiCompatClient.streamChatCompletion(
                                    provider = provider,
                                    modelId = candidateModel,
                                    systemPrompt = systemText,
                                    messages = buildOpenAiMessages(history, promptText),
                                    bitmap = scaledBitmap,
                                    onDelta = { delta ->
                                        if (delta.isNotEmpty()) {
                                            emitted = true
                                            acc.append(delta)
                                            onChunk(acc.toString())
                                        }
                                    }
                                )
                            }
                            if (res.isSuccess) {
                                openRouterReply = res.getOrThrow()
                                break
                            } else {
                                lastOrErr = res.exceptionOrNull()
                                val cat = (lastOrErr as? DedicatedProviderHttpException)?.category
                                if (cat == ProviderFailureCategory.AUTH_OR_KEY || emitted) {
                                    throw lastOrErr!!
                                }
                            }
                        }
                        (openRouterReply ?: throw (lastOrErr ?: IllegalStateException("OpenRouter বিশ্লেষণ ব্যর্থ হয়েছে।"))).first
                    }

                    AiProviderType.AIMLAPI, AiProviderType.OPENAI, AiProviderType.ZAI -> {
                        val modelId = effectiveDedicatedModel(provider, settings)
                        val res = withTimeout(FALLBACK_TIMEOUT_MS) {
                            openAiCompatClient.streamChatCompletion(
                                provider = provider,
                                modelId = modelId,
                                systemPrompt = systemText,
                                messages = buildOpenAiMessages(history, promptText),
                                bitmap = scaledBitmap,
                                onDelta = { delta ->
                                    if (delta.isNotEmpty()) {
                                        emitted = true
                                        acc.append(delta)
                                        onChunk(acc.toString())
                                    }
                                }
                            )
                        }
                        res.getOrThrow().first
                    }

                    AiProviderType.OPTIONAL -> {
                        val modelId = effectiveOptionalModel(settings)
                        val res = withTimeout(FALLBACK_TIMEOUT_MS) {
                            optionalClient.streamChatCompletion(
                                providerName = settings.effectiveOptionalProviderLabel(),
                                baseUrl = settings.effectiveOptionalBaseUrl(),
                                protocol = settings.optionalProtocol,
                                modelId = modelId,
                                systemPrompt = systemText,
                                messages = buildOpenAiMessages(history, promptText),
                                onDelta = { delta ->
                                    if (delta.isNotEmpty()) {
                                        emitted = true
                                        acc.append(delta)
                                        onChunk(acc.toString())
                                    }
                                }
                            )
                        }
                        res.getOrThrow()
                    }
                }

                val failoverNotice = if (index > 0) {
                    "${order.first().label} ব্যর্থ হওয়ায় ${provider.label} দিয়ে বিশ্লেষণ করা হয়েছে।"
                } else null
                _diagnostics.update {
                    it.copy(
                        lastUsedProvider = provider,
                        failoverNotice = failoverNotice
                    )
                }
                return Result.success(translateToBengaliIfNeeded(rawReply, settings))
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                val safe = sanitizeAgainstAllKeys(e.localizedMessage ?: "বিশ্লেষণ ব্যর্থ হয়েছে।")
                val (cat, retry) = MultiAiProviderManager.classifyErrorMessage(e)
                markProviderFailure(provider, safe, cat, retry)
                lastFailure = IllegalStateException(safe)
                if (emitted) return Result.failure(lastFailure)
            }
        }

        return Result.failure(lastFailure ?: IllegalStateException("ফাইল বিশ্লেষণ করা যায়নি।"))
    }

    /**
     * Layer-3 Consented Cloud AI Screen Vision:
     * NEVER uploads screenshots silently without explicit user consent (`screenVisionCloudConsentGranted`).
     */
    suspend fun analyzeScreenWithConsentedVision(
        bitmap: Bitmap?,
        userQuery: String,
        structuredFallbackText: String,
        history: List<ChatMessageEntity>,
        memories: List<MemoryEntity>,
        settings: AyraSettings,
        onChunk: (String) -> Unit = {}
    ): Result<String> {
        if (bitmap != null && !settings.screenVisionCloudConsentGranted) {
            return Result.failure(
                IllegalStateException("ক্লাউড AI-তে স্ক্রিনশট পাঠাতে আপনার অনুমতি প্রয়োজন। Settings থেকে 'Cloud Screen Vision Consent' চালু করুন অথবা শুধু Accessibility/OCR দিয়ে পড়তে বলুন।")
            )
        }
        if (bitmap == null) {
            return summarizeScreenContext(structuredFallbackText, userQuery, settings)
        }
        val routing = resolveDepartmentRouting(
            userText = userQuery,
            settings = settings,
            hasVisualInput = true,
            intentHint = AyraIntentType.READ_SCREEN,
            requiresImageVision = true
        )
        if (!routing.capabilitySupported || routing.orderedProviders.isEmpty()) {
            return Result.failure(
                IllegalStateException(
                    routing.limitationMessageBn
                        ?: "বর্তমান API বিভাগে স্ক্রিনশট ভিশন সমর্থিত কোনো মডেল সংযুক্ত নেই।"
                )
            )
        }
        val prompt = buildString {
            appendLine("ব্যবহারকারীর প্রশ্ন: $userQuery")
            if (structuredFallbackText.isNotBlank()) {
                appendLine()
                appendLine("স্ক্রিন থেকে পাওয়া টেক্সট ও উপাদান:")
                appendLine(structuredFallbackText)
            }
            appendLine()
            appendLine("দৃশ্যমান স্ক্রিনশট ও টেক্সট মিলিয়ে সংক্ষিপ্ত ও নির্ভুল বাংলায় বলো, এখন স্ক্রিনে কী আছে এবং কোন অংশ/বাটন ব্যবহারযোগ্য। যা দৃশ্যমান নয় তা অনুমান করবে না।")
        }
        return streamMultimodalOrTextAnalysis(
            promptText = prompt,
            bitmap = bitmap,
            history = history,
            memories = memories,
            settings = settings,
            onChunk = onChunk
        )
    }

    suspend fun summarizeScreenContext(
        structuredContext: String,
        userPrompt: String,
        settings: AyraSettings
    ): Result<String> {
        val order = effectiveProviderOrder(settings, userTextHint = userPrompt)
        if (order.isEmpty()) {
            return Result.failure(
                IllegalStateException("স্ক্রিন সারাংশের জন্য Settings → API KEY SETTINGS থেকে AI API Key যুক্ত করুন।")
            )
        }

        val promptRule = """
            You are AYRA AI, a personal Bengali voice assistant.
            Explain or summarize the Android screen strictly using ONLY the verified text and UI elements provided below.
            CRITICAL HONESTY RULE:
            - NEVER guess, fabricate, or assume anything not explicitly listed in the screen data.
            - If information is not visible, state clearly that it is not visible on the current screen.
            - Reply in natural, conversational Bengali (বাংলা) suited for spoken voice output (2-5 clear sentences).
        """.trimIndent()
        val prompt = "User request: $userPrompt\n\nVerified Screen Data:\n$structuredContext"

        var lastFailure: Exception? = null
        for ((index, provider) in order.withIndex()) {
            try {
                val reply = when (provider) {
                    AiProviderType.GEMINI -> {
                        val modelId = effectiveGeminiModel(settings)
                        withTimeout(PRIMARY_TIMEOUT_MS) {
                            geminiClient.requestStructuredJson(
                                modelId = modelId,
                                systemPrompt = promptRule,
                                messages = listOf(GeminiChatMessage("user", prompt)),
                                supportsJsonMode = false
                            )
                        }.getOrThrow()
                    }
                    AiProviderType.GROQ -> {
                        val modelId = effectiveGroqModel(settings)
                        withTimeout(FALLBACK_TIMEOUT_MS) {
                            groqClient.streamChatCompletion(
                                modelId = modelId,
                                systemPrompt = promptRule,
                                messages = listOf(GroqChatMessage("user", prompt)),
                                onDelta = {}
                            )
                        }.getOrThrow()
                    }
                    AiProviderType.OPENROUTER, AiProviderType.AIMLAPI, AiProviderType.OPENAI, AiProviderType.ZAI -> {
                        val modelId = effectiveDedicatedModel(provider, settings)
                        withTimeout(FALLBACK_TIMEOUT_MS) {
                            openAiCompatClient.requestStructuredJson(
                                provider = provider,
                                modelId = modelId,
                                systemPrompt = promptRule,
                                messages = listOf(GroqChatMessage("user", prompt))
                            )
                        }.getOrThrow().first
                    }
                    AiProviderType.OPTIONAL -> {
                        val modelId = effectiveOptionalModel(settings)
                        withTimeout(FALLBACK_TIMEOUT_MS) {
                            optionalClient.requestStructuredJson(
                                providerName = settings.effectiveOptionalProviderLabel(),
                                baseUrl = settings.effectiveOptionalBaseUrl(),
                                protocol = settings.optionalProtocol,
                                modelId = modelId,
                                systemPrompt = promptRule,
                                messages = listOf(GroqChatMessage("user", prompt)),
                                supportsJsonMode = false
                            )
                        }.getOrThrow()
                    }
                }
                if (reply.isNotBlank()) {
                    _diagnostics.update {
                        it.copy(
                            lastUsedProvider = provider,
                            failoverNotice = if (index > 0) "${order.first().label} ব্যর্থ হওয়ায় ${provider.label} ব্যবহার হয়েছে।" else null
                        )
                    }
                    return Result.success(translateToBengaliIfNeeded(reply, settings))
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                val safe = sanitizeAgainstAllKeys(e.localizedMessage.orEmpty())
                val (cat, retry) = MultiAiProviderManager.classifyErrorMessage(e)
                markProviderFailure(provider, safe, cat, retry)
                lastFailure = e
            }
        }
        return Result.failure(lastFailure ?: IllegalStateException("স্ক্রিন বিশ্লেষণ ব্যর্থ হয়েছে।"))
    }

    private fun downscaleBitmap(source: Bitmap, maxDimension: Int): Bitmap {
        val width = source.width
        val height = source.height
        if (width <= maxDimension && height <= maxDimension) return source
        val scale = maxDimension.toFloat() / maxOf(width, height).toFloat()
        val newW = (width * scale).toInt().coerceAtLeast(1)
        val newH = (height * scale).toInt().coerceAtLeast(1)
        return Bitmap.createScaledBitmap(source, newW, newH, true)
    }

    private fun classifyError(e: Throwable): AiTurnOutcome.Error {
        val raw = SecretRedactor.sanitize(
            e.localizedMessage.orEmpty(),
            geminiClient.configuredApiKey(),
            groqClient.configuredApiKey(),
            optionalClient.configuredApiKey()
        )
        val lower = raw.lowercase()
        val isQuota = "429" in lower || "quota" in lower || "সীমা" in lower || "rate limit" in lower
        val isAuthOrConfig = "401" in lower || "403" in lower || "সংযুক্ত নেই" in lower || "সঠিক নয়" in lower
        val message = when {
            raw.isNotBlank() && containsBengaliScript(raw) -> raw
            isAuthOrConfig -> "AI API Key সঠিক নয় বা সংযুক্ত নেই। Settings → API Connect পরীক্ষা করুন।"
            isQuota -> "AI ব্যবহারের সীমা সাময়িকভাবে পূর্ণ হয়েছে। একটু পরে আবার চেষ্টা করো।"
            "network" in lower || "unable to resolve host" in lower || "dns" in lower || "timeout" in lower ->
                "ইন্টারনেট সংযোগে সমস্যা হচ্ছে। নেটওয়ার্ক পরীক্ষা করে আবার চেষ্টা করো।"
            else -> "এই মুহূর্তে উত্তর তৈরি করা যায়নি। আবার চেষ্টা করো।"
        }
        return AiTurnOutcome.Error(
            message = message,
            isQuotaOrRateLimit = isQuota,
            isAppCheckOrConfig = isAuthOrConfig
        )
    }

    companion object {
        fun containsBengaliScript(text: String): Boolean {
            return BENGALI_CHAR_REGEX.containsMatchIn(text)
        }

        /**
         * Unified 3-slot routing:
         * - Zero connected providers -> emptyList() (fail fast without network calls)
         * - Respects Primary -> Fallback -> remaining ready provider order (when fallback enabled)
         * - Works cleanly with ANY single slot (Gemini only, Groq only, Optional only), pairs, or all 3
         */
        fun resolveProviderOrder(
            settings: AyraSettings,
            hasGeminiReady: Boolean? = null,
            hasGroqReady: Boolean? = null,
            hasOptionalReady: Boolean? = null,
            hasOpenRouterReady: Boolean? = null,
            hasAimlApiReady: Boolean? = null,
            hasOpenAiReady: Boolean? = null,
            hasZAiReady: Boolean? = null
        ): List<AiProviderType> {
            val geminiUsable = hasGeminiReady ?: (settings.geminiEnabled && settings.geminiConnectedMeta && settings.geminiModelId.isNotBlank())
            val groqUsable = hasGroqReady ?: (settings.groqEnabled && settings.groqConnectedMeta && settings.groqModelId.isNotBlank())
            val openRouterUsable = hasOpenRouterReady ?: (settings.openRouterEnabled && settings.openRouterConnectedMeta && settings.openRouterModelId.isNotBlank())
            val aimlApiUsable = hasAimlApiReady ?: (settings.aimlApiEnabled && settings.aimlApiConnectedMeta && settings.aimlApiModelId.isNotBlank())
            val openAiUsable = hasOpenAiReady ?: (settings.openAiEnabled && settings.openAiConnectedMeta && settings.openAiModelId.isNotBlank())
            val zAiUsable = hasZAiReady ?: (settings.zAiEnabled && settings.zAiConnectedMeta && settings.zAiModelId.isNotBlank())
            val optionalUsable = hasOptionalReady ?: (settings.optionalEnabled && settings.optionalConnectedMeta && settings.optionalModelId.isNotBlank())

            fun isUsable(type: AiProviderType): Boolean = when (type) {
                AiProviderType.GEMINI -> geminiUsable
                AiProviderType.GROQ -> groqUsable
                AiProviderType.OPENROUTER -> openRouterUsable
                AiProviderType.AIMLAPI -> aimlApiUsable
                AiProviderType.OPENAI -> openAiUsable
                AiProviderType.ZAI -> zAiUsable
                AiProviderType.OPTIONAL -> optionalUsable
            }

            val usableSet = AiProviderType.entries.filter(::isUsable)
            if (usableSet.isEmpty()) return emptyList()

            val ordered = mutableListOf<AiProviderType>()
            fun tryAdd(provider: AiProviderType?) {
                if (provider != null && provider !in ordered && isUsable(provider)) {
                    ordered.add(provider)
                }
            }

            tryAdd(settings.primaryAiProvider)
            settings.fallbackAiProvider?.let { fb ->
                tryAdd(fb)
            }
            settings.manualPriorityOrder.forEach { tryAdd(it) }
            AiProviderType.entries.forEach { tryAdd(it) }
            return ordered
        }

        fun extractJsonObjectString(raw: String): String {
            val trimmed = raw.trim()
            val start = trimmed.indexOf('{')
            val end = trimmed.lastIndexOf('}')
            return if (start >= 0 && end > start) trimmed.substring(start, end + 1) else trimmed
        }

        fun looksLikePureConversationalChat(rawInput: String): Boolean {
            val lower = rawInput.lowercase().trim()
            if (lower.length < 4) return false
            val actionHints = listOf(
                "youtube", "ইউটিউব", "facebook", "ফেসবুক", "whatsapp", "হোয়াটসঅ্যাপ", "হোয়াটসঅ্যাপ",
                "tiktok", "টিকটক", "instagram", "ইনস্টাগ্রাম", "chrome", "ক্রোম", "settings", "সেটিং",
                "camera", "ক্যামেরা", "call", "কল", "sms", "মেসেজ", "message", "alarm", "অ্যালার্ম",
                "reminder", "রিমাইন্ডার", "note", "নোট", "memory", "মনে রাখ", "screen", "স্ক্রিন",
                "notification", "নোটিফিকেশন", "location", "লোকেশন", "weather", "আবহাওয়া", "বৃষ্টি",
                "time", "কয়টা বাজে", "সময়", "news", "খবর", "সংবাদ", "battery", "ব্যাটারি", "ram", "র‍্যাম",
                "internet", "ইন্টারনেট", "silent", "চুপ", "নীরব", "ঘুমিয়ে", "বন্ধ হয়ে", "অফ হয়ে", "shutdown",
                "ambient", "wake word", "hey ayra", "proactive", "open ", "খোলো", "ওপেন", "চালু", "বন্ধ",
                "scroll", "স্ক্রল", "search", "সার্চ", "permission", "অনুমতি", "গোপন", "ডেভেলপার", "শাহী",
                "মডেল", "model", "আগের কাজ", "অসমাপ্ত", "resume", "নম্বর ভিডিও", "আপলোড", "upload"
            )
            return actionHints.none { it in lower }
        }

        fun sanitizeAssistantReplyText(raw: String, userQuery: String = ""): String {
            var cleaned = raw.replace("**", "").trim()
            val bannedPrefixes = listOf(
                "হে বস,", "হে বস!", "হে বস।", "হে বস ",
                "হ্যালো বস,", "হ্যালো বস!", "হ্যালো বস।", "হ্যালো বস ",
                "হ্যালো বোস,", "হে বোস,"
            )
            bannedPrefixes.forEach { prefix ->
                if (cleaned.startsWith(prefix)) {
                    cleaned = cleaned.removePrefix(prefix).trimStart(' ', ',', '!', '।')
                }
            }
            val bannedClosingPatterns = listOf(
                Regex("\\s*(আর কিছু লাগবে\\??|আর কিছু করতে হবে\\??|আপনি কি আরও কিছু জানতে চান\\??|আর কোনো সাহায্য লাগবে\\??|কিছু বলার আছে\\??)\\s*$")
            )
            bannedClosingPatterns.forEach { pattern ->
                cleaned = pattern.replace(cleaned, "").trim()
            }
            val queryLower = userQuery.lowercase()
            val askedAboutDeveloper = "developer" in queryLower || "ডেভেলপার" in queryLower ||
                "বানিয়ে" in queryLower || "বানাই" in queryLower || "তৈরি" in queryLower || "creator" in queryLower || "shahi" in queryLower || "শাহী" in queryLower
            if (!askedAboutDeveloper && "আমার ডেভেলপার শাহী" in cleaned) {
                cleaned = cleaned.replace(Regex("আমার ডেভেলপার শাহী[^।!?]*[।!?]?"), "").trim()
            }
            return cleaned.ifBlank { "আমি সাহায্য করতে প্রস্তুত।" }
        }
    }
}

class AlreadyStreamedException(message: String) : IllegalStateException(message)

class SentenceStreamSplitter {
    private val buffer = StringBuilder()

    fun append(delta: String): List<String> {
        if (delta.isEmpty()) return emptyList()
        buffer.append(delta)
        val ready = mutableListOf<String>()
        while (true) {
            val str = buffer.toString()
            var cutIdx = -1
            for (i in str.indices) {
                val ch = str[i]
                if ((ch == '।' || ch == '?' || ch == '!' || ch == '\n' ||
                        (ch == '.' && i >= 12)) && i >= 8
                ) {
                    cutIdx = i
                    break
                }
            }
            if (cutIdx == -1) break
            val sentence = str.substring(0, cutIdx + 1).trim()
            buffer.delete(0, cutIdx + 1)
            if (sentence.isNotBlank()) ready.add(sentence)
        }
        return ready
    }

    fun flushRemaining(): String {
        val rem = buffer.toString().trim()
        buffer.clear()
        return rem
    }
}
