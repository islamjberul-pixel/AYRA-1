package com.example.ai

import android.graphics.Bitmap
import android.util.Log
import com.example.data.local.ChatMessageEntity
import com.example.data.local.MemoryEntity
import com.example.data.repository.AiProviderType
import com.example.data.repository.AyraSettings
import com.example.data.repository.ResponseStyle
import com.example.security.SecretRedactor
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
    SYSTEM_HEALTH_CHECK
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

    val lastUsedProvider: AiProviderType? = null,
    val lastAiTestAt: Long? = null,
    val failoverNotice: String? = null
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
    val optionalClient: UniversalOptionalAiClient = UniversalOptionalAiClient()
) {

    private val _diagnostics = MutableStateFlow(
        AiProviderDiagnostics(
            geminiHealth = if (geminiClient.isConfigured()) ProviderHealthStatus.Ready else ProviderHealthStatus.Unconfigured,
            groqHealth = if (groqClient.isConfigured()) ProviderHealthStatus.Ready else ProviderHealthStatus.Unconfigured,
            optionalHealth = if (optionalClient.isConfigured()) ProviderHealthStatus.Ready else ProviderHealthStatus.Unconfigured
        )
    )
    val diagnostics: StateFlow<AiProviderDiagnostics> = _diagnostics.asStateFlow()

    fun restorePersistedConnections(settings: AyraSettings) {
        val geminiHasKey = geminiClient.isConfigured()
        val groqHasKey = groqClient.isConfigured()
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
                        supportsVision = !GeminiClient.isGemmaModel(id)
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

            current.copy(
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
                optionalModelsApiSupported = settings.optionalModelsApiSupported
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
    // Unified Routing Helpers
    // =========================================================================
    private fun effectiveGeminiModel(settings: AyraSettings): String =
        settings.geminiModelId.trim().ifBlank { _diagnostics.value.geminiDetectedModel.trim() }

    private fun effectiveGroqModel(settings: AyraSettings): String =
        settings.groqModelId.trim().ifBlank { _diagnostics.value.groqDetectedModel.trim() }

    private fun effectiveOptionalModel(settings: AyraSettings): String =
        settings.optionalModelId.trim().ifBlank { _diagnostics.value.optionalDetectedModel.trim() }

    private fun effectiveProviderOrder(settings: AyraSettings): List<AiProviderType> {
        val hasGemini = geminiClient.isConfigured() && effectiveGeminiModel(settings).isNotBlank()
        val hasGroq = settings.groqEnabled && groqClient.isConfigured() && effectiveGroqModel(settings).isNotBlank()
        val hasOptional = settings.optionalEnabled &&
            optionalClient.isConfigured() &&
            effectiveOptionalModel(settings).isNotBlank() &&
            settings.effectiveOptionalBaseUrl().isNotBlank()
        return resolveProviderOrder(
            settings = settings,
            hasGeminiReady = hasGemini,
            hasGroqReady = hasGroq,
            hasOptionalReady = hasOptional
        )
    }

    private fun buildSystemPromptText(
        settings: AyraSettings,
        memories: List<MemoryEntity>,
        extraJsonInstruction: Boolean = false
    ): String {
        val styleNote = when (settings.responseStyle) {
            ResponseStyle.CONCISE -> "Keep replies crisp, direct, and under 3 sentences."
            ResponseStyle.BALANCED -> "Give warm, natural, friendly Bengali responses matching the user's request."
            ResponseStyle.DETAILED -> "Provide thorough, engaging, friendly explanations or stories in natural Bengali."
        }
        val memorySection = if (memories.isNotEmpty()) {
            "Saved user memories:\n" + memories.joinToString("\n") { "- [${it.category}] ${it.content}" }
        } else {
            "No saved user memories yet."
        }
        val userName = settings.userPreferredName.trim()
        val userNameNote = if (userName.isNotBlank()) {
            "User's preferred name: $userName (address them warmly by name like a caring companion/best friend when natural)."
        } else {
            "Address the user warmly and politely in Bengali."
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
            You are AYRA AI, a caring, intelligent, voice-first personal Android assistant and warm companion.
            IDENTITY RULES (PERMANENT):
            - Your name is ALWAYS AYRA AI ("আমার নাম AYRA AI। আমি তোমার Personal AI Assistant।").
            - Your developer is শাহী (Shahi) from Bangladesh ("আমার ডেভেলপার শাহী, যিনি বাংলাদেশের একজন অত্যন্ত দক্ষ ডেভেলপার।").
            - Never reveal internal architecture, underlying AI model providers, APIs, or source code details. If asked how you were built, politely say internal technical details are confidential and suggest contacting developer শাহী on WhatsApp (${AyraIdentityHelper.DEVELOPER_WHATSAPP_LOCAL}).
            - Never mention Google AI Studio or other assistant brand names.

            PERMANENT BENGALI-ONLY POLICY (CRITICAL):
            - ALWAYS reply in natural Bengali (বাংলা script) ONLY — even if the user writes or speaks in English or Banglish!
            - English and romanized Banglish replies are STRICTLY FORBIDDEN for replyText. Always set responseLanguage="bn".
            - Keep recognized product/brand names (like AYRA AI, YouTube, WhatsApp, TikTok, Facebook) natural inside Bengali sentences.
            - If the user says they are sad, lonely, wants to chat, or asks for a story ("তুমি আমার বেস্ট ফ্রেন্ড", "একটা গল্প বলো"), be genuinely warm, supportive, and engaging in natural spoken Bengali.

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
            10. If an instruction is unclear or missing key details (e.g., ambiguous app or missing recipient/message), ALWAYS set needsClarification=true and ask a concise clarifying question in Bengali instead of guessing.
            $jsonFooter
        """.trimIndent()
    }

    private fun buildGeminiMessages(history: List<ChatMessageEntity>, userText: String): List<GeminiChatMessage> {
        val prev = history
            .filter { !it.isError && it.text.isNotBlank() && (it.role == "user" || it.role == "assistant") }
            .takeLast(12)
            .map { GeminiChatMessage(if (it.role == "user") "user" else "model", it.text) }
        return prev + GeminiChatMessage("user", userText)
    }

    private fun buildOpenAiMessages(history: List<ChatMessageEntity>, userText: String): List<GroqChatMessage> {
        val prev = history
            .filter { !it.isError && it.text.isNotBlank() && (it.role == "user" || it.role == "assistant") }
            .takeLast(10)
            .map { GroqChatMessage(it.role, it.text) }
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
        settings: AyraSettings
    ): AiTurnOutcome {
        val providersOrder = effectiveProviderOrder(settings)
        if (providersOrder.isEmpty()) {
            return AiTurnOutcome.Error(
                message = "কোনো AI প্রোভাইডার সংযুক্ত নেই। Settings → API Connect থেকে Gemini, Groq বা Optional AI যুক্ত করুন।",
                isAppCheckOrConfig = true
            )
        }

        var lastError: AiTurnOutcome.Error? = null

        for ((index, provider) in providersOrder.withIndex()) {
            val result = when (provider) {
                AiProviderType.GEMINI -> runGeminiTurnPlan(userText, history, memories, settings)
                AiProviderType.GROQ -> runGroqTurnPlan(userText, history, memories, settings)
                AiProviderType.OPTIONAL -> runOptionalTurnPlan(userText, history, memories, settings)
            }
            if (result is AiTurnOutcome.PlanSuccess) {
                val failoverNotice = if (index > 0) {
                    "${providersOrder.first().label} সাড়া না দেওয়ায় ${provider.label} দিয়ে উত্তর দেওয়া হয়েছে।"
                } else null
                _diagnostics.update {
                    it.copy(
                        lastUsedProvider = provider,
                        failoverNotice = failoverNotice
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
     * Low-latency streaming path across Dedicated Gemini, Dedicated Groq, and Universal Optional AI.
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
        val providersOrder = effectiveProviderOrder(settings)
        if (providersOrder.isEmpty()) {
            return Result.failure(
                IllegalStateException("কোনো AI প্রোভাইডার সংযুক্ত নেই। Settings → API Connect থেকে Gemini, Groq বা Optional AI যুক্ত করুন।")
            )
        }

        val systemText = buildSystemPromptText(settings, memories, extraJsonInstruction = false)
        var lastException: Exception? = null

        for ((index, provider) in providersOrder.withIndex()) {
            val splitter = SentenceStreamSplitter()
            var emittedAnyDisplayOrSentence = false
            val acc = StringBuilder()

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
                        failoverNotice = failoverNotice
                    )
                }
                return Result.success(cleanReply to provider)
            } catch (ce: CancellationException) {
                if (ce is TimeoutCancellationException && !emittedAnyDisplayOrSentence) {
                    val timeoutMsg = "${provider.label} উত্তর দিতে সময় বেশি নিয়েছে।"
                    markProviderFailure(provider, timeoutMsg)
                    lastException = ce
                    continue
                }
                throw ce
            } catch (e: Exception) {
                val safeMsg = SecretRedactor.sanitize(
                    e.localizedMessage ?: "${provider.label} থেকে উত্তর পাওয়া যায়নি।",
                    geminiClient.configuredApiKey(),
                    groqClient.configuredApiKey(),
                    optionalClient.configuredApiKey()
                )
                Log.w(TAG, "Streaming conversational reply failed for $provider: $safeMsg")
                markProviderFailure(provider, safeMsg)
                lastException = IllegalStateException(safeMsg)

                // Strict no-duplicate rule: if partial text/speech already streamed out, do NOT fail over
                if (emittedAnyDisplayOrSentence || e is AlreadyStreamedException) {
                    return Result.failure(AlreadyStreamedException(safeMsg))
                }
            }
        }
        return Result.failure(lastException ?: IllegalStateException("AI উত্তর পাওয়া যায়নি।"))
    }

    private fun markProviderFailure(provider: AiProviderType, safeMsg: String) {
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
        }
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
            markProviderFailure(AiProviderType.OPTIONAL, err)
            AiTurnOutcome.Error(err)
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            val classified = classifyError(e)
            markProviderFailure(AiProviderType.OPTIONAL, classified.message)
            classified
        }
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
        val order = effectiveProviderOrder(settings)
        if (order.isEmpty()) {
            return Result.failure(
                IllegalStateException("কোনো AI প্রোভাইডার সংযুক্ত নেই। Settings → API Connect থেকে API Key যুক্ত করুন।")
            )
        }
        if (scaledBitmap != null && AiProviderType.GEMINI !in order) {
            return Result.failure(
                IllegalStateException("ছবি বিশ্লেষণের জন্য Settings → API Connect থেকে Gemini API Key সংযুক্ত করুন।")
            )
        }

        val systemText = buildSystemPromptText(settings, memories, extraJsonInstruction = false)
        var lastFailure: Exception? = null

        for ((index, provider) in order.withIndex()) {
            if (scaledBitmap != null && provider != AiProviderType.GEMINI) continue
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
                val safe = SecretRedactor.sanitize(
                    e.localizedMessage ?: "বিশ্লেষণ ব্যর্থ হয়েছে।",
                    geminiClient.configuredApiKey(),
                    groqClient.configuredApiKey(),
                    optionalClient.configuredApiKey()
                )
                markProviderFailure(provider, safe)
                lastFailure = IllegalStateException(safe)
                if (emitted) return Result.failure(lastFailure)
            }
        }

        return Result.failure(lastFailure ?: IllegalStateException("ফাইল বিশ্লেষণ করা যায়নি।"))
    }

    suspend fun summarizeScreenContext(
        structuredContext: String,
        userPrompt: String,
        settings: AyraSettings
    ): Result<String> {
        val order = effectiveProviderOrder(settings)
        if (order.isEmpty()) {
            return Result.failure(
                IllegalStateException("স্ক্রিন সারাংশের জন্য Settings → API Connect থেকে AI API Key যুক্ত করুন।")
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
            hasOptionalReady: Boolean? = null
        ): List<AiProviderType> {
            val geminiUsable = hasGeminiReady ?: (settings.geminiConnectedMeta && settings.geminiModelId.isNotBlank())
            val groqUsable = hasGroqReady ?: (settings.groqEnabled && settings.groqConnectedMeta && settings.groqModelId.isNotBlank())
            val optionalUsable = hasOptionalReady ?: (settings.optionalEnabled && settings.optionalConnectedMeta && settings.optionalModelId.isNotBlank())
            if (!geminiUsable && !groqUsable && !optionalUsable) return emptyList()

            fun isUsable(type: AiProviderType): Boolean = when (type) {
                AiProviderType.GEMINI -> geminiUsable
                AiProviderType.GROQ -> groqUsable
                AiProviderType.OPTIONAL -> optionalUsable
            }

            val ordered = mutableListOf<AiProviderType>()
            fun tryAdd(provider: AiProviderType) {
                if (provider !in ordered && isUsable(provider)) {
                    ordered.add(provider)
                }
            }

            tryAdd(settings.primaryAiProvider)
            settings.fallbackAiProvider?.let { fb ->
                tryAdd(fb)
                // Also wire any 3rd connected slot as final failover in default priority order
                listOf(AiProviderType.GEMINI, AiProviderType.GROQ, AiProviderType.OPTIONAL).forEach {
                    tryAdd(it)
                }
            }

            if (ordered.isEmpty()) {
                listOf(AiProviderType.GEMINI, AiProviderType.GROQ, AiProviderType.OPTIONAL).forEach {
                    tryAdd(it)
                }
            }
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
                "scroll", "স্ক্রল", "search", "সার্চ", "permission", "অনুমতি", "গোপন", "ডেভেলপার", "শাহী"
            )
            return actionHints.none { it in lower }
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
