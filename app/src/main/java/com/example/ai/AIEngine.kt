package com.example.ai

import android.graphics.Bitmap
import android.util.Log
import com.example.data.local.ChatMessageEntity
import com.example.data.local.MemoryEntity
import com.example.data.repository.AiProviderType
import com.example.data.repository.AyraModelOption
import com.example.data.repository.AyraSettings
import com.example.data.repository.ResponseStyle
import com.google.firebase.Firebase
import com.google.firebase.ai.GenerativeModel
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.Content
import com.google.firebase.ai.type.QuotaExceededException
import com.google.firebase.ai.type.RequestTimeoutException
import com.google.firebase.ai.type.Schema
import com.google.firebase.ai.type.ServerException
import com.google.firebase.ai.type.ThinkingLevel
import com.google.firebase.ai.type.content
import com.google.firebase.ai.type.generationConfig
import com.google.firebase.ai.type.thinkingConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withTimeout
import org.json.JSONObject

private const val TAG = "AIEngine"
private const val PRIMARY_TIMEOUT_MS = 22_000L
private const val FALLBACK_TIMEOUT_MS = 30_000L

private val TRANSIENT_HTTP_STATUS_REGEX = Regex("\\b(?:429|503|504)\\b")
private val NON_TRANSIENT_HTTP_STATUS_REGEX = Regex("\\b(?:400|401|403)\\b")
private val BENGALI_CHAR_REGEX = Regex("[\\u0980-\\u09FF]")
private val TRANSIENT_SERVER_ERROR_PHRASES = listOf(
    "unavailable",
    "overloaded",
    "high demand",
    "resource exhausted",
    "resource_exhausted",
    "quota",
    "rate limit",
    "too many requests",
    "deadline exceeded"
)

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
    FULL_SHUTDOWN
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
    val geminiHealth: ProviderHealthStatus = ProviderHealthStatus.Ready,
    val geminiLastError: String? = null,
    val grokHealth: ProviderHealthStatus = ProviderHealthStatus.Unconfigured,
    val grokLastError: String? = null,
    val detectedGrokModels: List<String> = emptyList(),
    val lastUsedProvider: AiProviderType = AiProviderType.GEMINI,
    val failoverNotice: String? = null
)

sealed interface AiTurnOutcome {
    data class PlanSuccess(val plan: AyraTurnPlan) : AiTurnOutcome
    data class Error(
        val message: String,
        val isQuotaOrRateLimit: Boolean = false,
        val isAppCheckOrConfig: Boolean = false
    ) : AiTurnOutcome
}

class AIEngine(
    val grokClient: GrokClient = GrokClient()
) {

    private val _diagnostics = MutableStateFlow(
        AiProviderDiagnostics(
            geminiHealth = ProviderHealthStatus.Ready,
            grokHealth = if (grokClient.isConfigured()) {
                ProviderHealthStatus.Ready
            } else {
                ProviderHealthStatus.Unconfigured
            }
        )
    )
    val diagnostics: StateFlow<AiProviderDiagnostics> = _diagnostics.asStateFlow()

    private val turnPlanSchema = Schema.obj(
        properties = mapOf(
            "intent" to Schema.enumeration(
                values = AyraIntentType.entries.map { it.name },
                description = "The action or conversation intent requested by the user"
            ),
            "replyText" to Schema.string(
                description = "Warm, friendly conversational reply STRICTLY in Bengali (বাংলা script) ONLY. Never reply in English or romanized Banglish. Never claim an unverified phone action already succeeded; say you are preparing or checking it."
            ),
            "responseLanguage" to Schema.enumeration(
                values = listOf("bn"),
                description = "Always bn (Bengali)"
            ),
            "targetAppOrContact" to Schema.string(
                description = "App name (e.g. YouTube, TikTok, Facebook, Chrome, WhatsApp) or contact name (e.g. শাহীন)",
                nullable = true
            ),
            "phoneNumber" to Schema.string(
                description = "Explicit phone number if spoken or typed",
                nullable = true
            ),
            "messageBody" to Schema.string(
                description = "Message body for SMS or WhatsApp, or text to type on screen",
                nullable = true
            ),
            "urlOrQuery" to Schema.string(
                description = "URL to open, weather city, news query, or search query for web/YouTube",
                nullable = true
            ),
            "alarmHour" to Schema.integer(
                description = "Hour 0-23 if SET_ALARM, else -1"
            ),
            "alarmMinute" to Schema.integer(
                description = "Minute 0-59 if SET_ALARM, else -1"
            ),
            "reminderMinutesFromNow" to Schema.integer(
                description = "Minutes from now if CREATE_REMINDER (default 15 if unspecified), else 0"
            ),
            "memoryContent" to Schema.string(
                description = "Fact or preference to save if SAVE_MEMORY",
                nullable = true
            ),
            "memoryCategory" to Schema.string(
                description = "Category: preference, fact, contact_note, user_name, or general",
                nullable = true
            ),
            "noteTitle" to Schema.string(
                description = "Short title in Bengali if SAVE_NOTE or CREATE_REMINDER",
                nullable = true
            ),
            "noteContent" to Schema.string(
                description = "Body text if SAVE_NOTE",
                nullable = true
            ),
            "screenTargetText" to Schema.string(
                description = "Button/field text, setting name, or scroll direction (forward/backward) for screen/setting assistance",
                nullable = true
            ),
            "isGroupChat" to Schema.boolean(
                description = "True if user wants to open or message a WhatsApp group chat"
            ),
            "needsClarification" to Schema.boolean(
                description = "True if the instruction is ambiguous and AYRA is asking for clarification"
            )
        ),
        optionalProperties = listOf(
            "targetAppOrContact",
            "phoneNumber",
            "messageBody",
            "urlOrQuery",
            "memoryContent",
            "memoryCategory",
            "noteTitle",
            "noteContent",
            "screenTargetText",
            "isGroupChat"
        )
    )

    private fun thinkingLevelFor(modelId: String): ThinkingLevel {
        return when (modelId) {
            AyraModelOption.GEMINI_3_5_FLASH_LITE.modelId -> ThinkingLevel.MINIMAL
            else -> ThinkingLevel.LOW
        }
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
            1. Never claim an unverified phone action already succeeded when planning it—phrase replyText in Bengali as preparing or executing the action.
            2. Never invent real-time weather temperatures, current time, or live breaking news from memory. For live weather use intent=WEATHER_INFO (put city in urlOrQuery if mentioned); for time/date use intent=CURRENT_TIME; for news use intent=NEWS_INFO.
            3. For sensitive actions (CALL_CONTACT, SEND_SMS, WHATSAPP_MESSAGE, WHATSAPP_CALL, SHARE_LOCATION), extract recipient name (or group name with isGroupChat=true) and exact messageBody cleanly.
            4. For incoming call answer requests ("কলটা রিসিভ করো", "answer the call"), use intent=ANSWER_CALL. If user wants to answer/notify/send message on call, use CALL_ANSWER_AND_MESSAGE.
            5. For TikTok or feed auto-scroll requests ("TikTok চালু করে পরের ভিডিওতে যাও", "auto scroll"), use intent=TIKTOK_AUTO_SCROLL. To cancel any active loop/task ("কাজ বন্ধ করো"), use STOP_TASK.
            6. For AYRA setting queries/changes ("Silent mode চালু করো", "Wake word বন্ধ করো", "তোমার সব Settings দেখাও"), use SELF_SETTING_CONTROL, SILENT_MODE, SLEEP_MODE, or FULL_SHUTDOWN as appropriate.
            7. If an instruction is unclear or missing key details, set needsClarification=true and ask concisely in Bengali.
            $jsonFooter
        """.trimIndent()
    }

    private fun buildSystemInstruction(
        settings: AyraSettings,
        memories: List<MemoryEntity>
    ): Content = content("system") {
        text(buildSystemPromptText(settings, memories, extraJsonInstruction = false))
    }

    private fun createStructuredModel(
        modelId: String,
        systemInstruction: Content
    ): GenerativeModel {
        return Firebase.ai.generativeModel(
            modelName = modelId,
            generationConfig = generationConfig {
                responseMimeType = "application/json"
                responseSchema = turnPlanSchema
                maxOutputTokens = 4096
                thinkingConfig = thinkingConfig {
                    thinkingLevel = thinkingLevelFor(modelId)
                }
            },
            systemInstruction = systemInstruction
        )
    }

    private fun createStreamingTextModel(
        modelId: String,
        systemInstruction: Content
    ): GenerativeModel {
        return Firebase.ai.generativeModel(
            modelName = modelId,
            generationConfig = generationConfig {
                maxOutputTokens = 4096
                thinkingConfig = thinkingConfig {
                    thinkingLevel = thinkingLevelFor(modelId)
                }
            },
            systemInstruction = systemInstruction
        )
    }

    private fun isTransientAiFailure(e: Exception): Boolean {
        if (e is RequestTimeoutException || e is QuotaExceededException) {
            return true
        }
        if (e is ServerException) {
            val message = e.message.orEmpty().lowercase()
            if ("app check" in message || NON_TRANSIENT_HTTP_STATUS_REGEX.containsMatchIn(message)) {
                return false
            }
            return TRANSIENT_HTTP_STATUS_REGEX.containsMatchIn(message) ||
                TRANSIENT_SERVER_ERROR_PHRASES.any { phrase -> phrase in message }
        }
        return false
    }

    private suspend fun <T> runGeminiWithInternalFallback(
        primary: GenerativeModel,
        fallback: GenerativeModel,
        block: suspend (GenerativeModel) -> T
    ): T {
        if (primary == fallback) {
            return withTimeout(PRIMARY_TIMEOUT_MS) { block(primary) }
        }
        try {
            return withTimeout(PRIMARY_TIMEOUT_MS) { block(primary) }
        } catch (e: TimeoutCancellationException) {
            currentCoroutineContext().ensureActive()
            Log.w(TAG, "Primary Gemini model timed out; failing over to Flash-Lite", e)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (!isTransientAiFailure(e)) {
                throw e
            }
            Log.w(TAG, "Primary Gemini model hit transient error; failing over to Flash-Lite", e)
        }
        return withTimeout(FALLBACK_TIMEOUT_MS) { block(fallback) }
    }

    private fun buildHistoryContent(history: List<ChatMessageEntity>): List<Content> {
        return history
            .filter { !it.isError && it.text.isNotBlank() && (it.role == "user" || it.role == "assistant") }
            .takeLast(12)
            .map { msg ->
                val role = if (msg.role == "user") "user" else "model"
                content(role) { text(msg.text) }
            }
    }

    private fun buildGrokMessages(history: List<ChatMessageEntity>, userText: String): List<GrokChatMessage> {
        val prev = history
            .filter { !it.isError && it.text.isNotBlank() && (it.role == "user" || it.role == "assistant") }
            .takeLast(10)
            .map { GrokChatMessage(it.role, it.text) }
        return prev + GrokChatMessage("user", userText)
    }

    suspend fun testGeminiConnection(settings: AyraSettings): Result<String> {
        _diagnostics.update { it.copy(geminiHealth = ProviderHealthStatus.Checking) }
        return try {
            val model = createStreamingTextModel(
                AyraModelOption.GEMINI_3_5_FLASH_LITE.modelId,
                content("system") { text("Reply ONLY with: সংযোগ সফল") }
            )
            val reply = withTimeout(15_000L) {
                val acc = StringBuilder()
                model.generateContentStream("সংযোগ পরীক্ষা").collect { chunk ->
                    acc.append(chunk.text.orEmpty())
                }
                acc.toString().trim()
            }
            if (reply.isBlank()) {
                val err = "Gemini কোনো উত্তর দেয়নি।"
                _diagnostics.update {
                    it.copy(geminiHealth = ProviderHealthStatus.Failed(err), geminiLastError = err)
                }
                Result.failure(IllegalStateException(err))
            } else {
                val label = "Gemini সংযুক্ত (${settings.selectedModel.displayName})"
                _diagnostics.update {
                    it.copy(geminiHealth = ProviderHealthStatus.Connected(label), geminiLastError = null)
                }
                Result.success(label)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val errMsg = classifyError(e).message
            _diagnostics.update {
                it.copy(geminiHealth = ProviderHealthStatus.Failed(errMsg), geminiLastError = errMsg)
            }
            Result.failure(IllegalStateException(errMsg))
        }
    }

    suspend fun testGrokConnection(preferredModel: String): Result<String> {
        if (!grokClient.isConfigured()) {
            val msg = "GROK_API_KEY সেট করা নেই।"
            _diagnostics.update {
                it.copy(grokHealth = ProviderHealthStatus.Unconfigured, grokLastError = msg)
            }
            return Result.failure(IllegalStateException(msg))
        }
        _diagnostics.update { it.copy(grokHealth = ProviderHealthStatus.Checking) }
        val res = grokClient.testConnectionAndFetchModels(preferredModel)
        return res.fold(
            onSuccess = { (chosen, available) ->
                val msg = "Grok সংযুক্ত ($chosen)"
                _diagnostics.update {
                    it.copy(
                        grokHealth = ProviderHealthStatus.Connected(msg),
                        grokLastError = null,
                        detectedGrokModels = available
                    )
                }
                Result.success(msg)
            },
            onFailure = { err ->
                val msg = err.localizedMessage ?: "Grok সংযোগ ব্যর্থ"
                _diagnostics.update {
                    it.copy(grokHealth = ProviderHealthStatus.Failed(msg), grokLastError = msg)
                }
                Result.failure(err)
            }
        )
    }

    suspend fun translateToBengaliIfNeeded(text: String, settings: AyraSettings): String {
        val trimmed = text.trim()
        if (trimmed.isBlank()) return "আমি সাহায্য করতে প্রস্তুত।"
        if (containsBengaliScript(trimmed)) return trimmed

        return try {
            val translator = createStreamingTextModel(
                AyraModelOption.GEMINI_3_5_FLASH_LITE.modelId,
                content("system") {
                    text("Translate the assistant response into natural, friendly Bengali (বাংলা script). Return ONLY the translated Bengali text without explanation.")
                }
            )
            val buffer = StringBuilder()
            withTimeout(10_000L) {
                translator.generateContentStream(trimmed).collect { chunk ->
                    buffer.append(chunk.text.orEmpty())
                }
            }
            val translated = buffer.toString().trim()
            if (containsBengaliScript(translated)) translated else "আমি বিষয়টি বাংলায় প্রস্তুত করেছি: $trimmed"
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            if (settings.grokEnabled && grokClient.isConfigured()) {
                val grokRes = grokClient.streamChatCompletion(
                    modelId = settings.grokModelId,
                    systemPrompt = "Translate into natural Bengali (বাংলা script) ONLY. Output just the Bengali text.",
                    messages = listOf(GrokChatMessage("user", trimmed)),
                    onDelta = {}
                )
                grokRes.getOrNull()?.takeIf { containsBengaliScript(it) }?.let { return it }
            }
            "আমি বিষয়টি বাংলায় প্রস্তুত করেছি।"
        }
    }

    suspend fun processTurn(
        userText: String,
        history: List<ChatMessageEntity>,
        memories: List<MemoryEntity>,
        settings: AyraSettings
    ): AiTurnOutcome {
        val providersOrder = resolveProviderOrder(settings)
        var lastError: AiTurnOutcome.Error? = null

        for ((index, provider) in providersOrder.withIndex()) {
            val result = when (provider) {
                AiProviderType.GEMINI -> runGeminiTurnPlan(userText, history, memories, settings)
                AiProviderType.GROK -> runGrokTurnPlan(userText, history, memories, settings)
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
     * Low-latency streaming path for pure conversational turns (chat/story/companion talk).
     * Emits partial display text AND complete sentences immediately so TTS starts speaking
     * Sentence #1 without waiting for the entire response.
     */
    suspend fun streamConversationalReply(
        userText: String,
        history: List<ChatMessageEntity>,
        memories: List<MemoryEntity>,
        settings: AyraSettings,
        onPartialDisplay: (String) -> Unit,
        onSentenceReady: suspend (String) -> Unit
    ): Result<Pair<String, AiProviderType>> {
        val providersOrder = resolveProviderOrder(settings)
        val systemText = buildSystemPromptText(settings, memories, extraJsonInstruction = false)
        var lastException: Exception? = null

        for ((index, provider) in providersOrder.withIndex()) {
            val splitter = SentenceStreamSplitter()
            var emittedAnySentence = false
            try {
                val fullText = when (provider) {
                    AiProviderType.GEMINI -> {
                        val primaryId = settings.selectedModel.modelId
                        val fallbackId = AyraModelOption.GEMINI_3_5_FLASH_LITE.modelId
                        val sysContent = content("system") { text(systemText) }
                        val primaryModel by lazy { createStreamingTextModel(primaryId, sysContent) }
                        val fallbackModel by lazy {
                            if (primaryId == fallbackId) primaryModel else createStreamingTextModel(fallbackId, sysContent)
                        }
                        runGeminiWithInternalFallback(primaryModel, fallbackModel) { model ->
                            val chat = model.startChat(history = buildHistoryContent(history))
                            val acc = StringBuilder()
                            chat.sendMessageStream(userText).collect { chunk ->
                                val delta = chunk.text
                                if (!delta.isNullOrEmpty()) {
                                    acc.append(delta)
                                    onPartialDisplay(acc.toString())
                                    splitter.append(delta).forEach { sentence ->
                                        emittedAnySentence = true
                                        onSentenceReady(sentence)
                                    }
                                }
                            }
                            acc.toString()
                        }
                    }

                    AiProviderType.GROK -> {
                        val acc = StringBuilder()
                        val res = grokClient.streamChatCompletion(
                            modelId = settings.grokModelId,
                            systemPrompt = systemText,
                            messages = buildGrokMessages(history, userText),
                            onDelta = { delta ->
                                acc.append(delta)
                                onPartialDisplay(acc.toString())
                                splitter.append(delta).forEach { sentence ->
                                    emittedAnySentence = true
                                    onSentenceReady(sentence)
                                }
                            }
                        )
                        res.getOrThrow()
                    }
                }

                val trailing = splitter.flushRemaining()
                if (trailing.isNotBlank()) {
                    emittedAnySentence = true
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
                throw ce
            } catch (e: Exception) {
                Log.w(TAG, "Streaming conversational reply failed for $provider", e)
                lastException = e
                // Strict no-duplicate rule: if first sentence already streamed out to user, don't replay from fallback
                if (emittedAnySentence) {
                    return Result.failure(e)
                }
            }
        }
        return Result.failure(lastException ?: IllegalStateException("AI উত্তর পাওয়া যায়নি।"))
    }

    private suspend fun runGeminiTurnPlan(
        userText: String,
        history: List<ChatMessageEntity>,
        memories: List<MemoryEntity>,
        settings: AyraSettings
    ): AiTurnOutcome {
        val sysInstruction = buildSystemInstruction(settings, memories)
        val primaryId = settings.selectedModel.modelId
        val fallbackId = AyraModelOption.GEMINI_3_5_FLASH_LITE.modelId
        val chatHistory = buildHistoryContent(history)

        return try {
            val primaryModel by lazy { createStructuredModel(primaryId, sysInstruction) }
            val fallbackModel by lazy {
                if (primaryId == fallbackId) primaryModel else createStructuredModel(fallbackId, sysInstruction)
            }

            val jsonString = runGeminiWithInternalFallback(primaryModel, fallbackModel) { model ->
                val chat = model.startChat(history = chatHistory)
                val buffer = StringBuilder()
                chat.sendMessageStream(userText).collect { chunk ->
                    buffer.append(chunk.text.orEmpty())
                }
                buffer.toString()
            }

            val outcome = parseTurnPlanJson(jsonString, settings, AiProviderType.GEMINI)
            if (outcome is AiTurnOutcome.PlanSuccess) {
                _diagnostics.update {
                    it.copy(
                        geminiHealth = ProviderHealthStatus.Connected("Gemini (${settings.selectedModel.displayName})"),
                        geminiLastError = null
                    )
                }
            }
            outcome
        } catch (e: TimeoutCancellationException) {
            val err = "Gemini উত্তর দিতে সময় বেশি নিয়েছে।"
            _diagnostics.update { it.copy(geminiHealth = ProviderHealthStatus.Failed(err), geminiLastError = err) }
            AiTurnOutcome.Error(err)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val classified = classifyError(e)
            _diagnostics.update {
                it.copy(geminiHealth = ProviderHealthStatus.Failed(classified.message), geminiLastError = classified.message)
            }
            classified
        }
    }

    private suspend fun runGrokTurnPlan(
        userText: String,
        history: List<ChatMessageEntity>,
        memories: List<MemoryEntity>,
        settings: AyraSettings
    ): AiTurnOutcome {
        if (!grokClient.isConfigured()) {
            val err = "GROK_API_KEY সেট করা নেই।"
            _diagnostics.update { it.copy(grokHealth = ProviderHealthStatus.Unconfigured, grokLastError = err) }
            return AiTurnOutcome.Error(err)
        }
        val sysText = buildSystemPromptText(settings, memories, extraJsonInstruction = true)
        val res = withTimeout(FALLBACK_TIMEOUT_MS) {
            grokClient.requestStructuredJson(
                modelId = settings.grokModelId,
                systemPrompt = sysText,
                messages = buildGrokMessages(history, userText)
            )
        }
        return res.fold(
            onSuccess = { jsonStr ->
                val parsed = parseTurnPlanJson(jsonStr, settings, AiProviderType.GROK)
                if (parsed is AiTurnOutcome.PlanSuccess) {
                    _diagnostics.update {
                        it.copy(
                            grokHealth = ProviderHealthStatus.Connected("Grok (${settings.grokModelId})"),
                            grokLastError = null
                        )
                    }
                }
                parsed
            },
            onFailure = { err ->
                val msg = err.localizedMessage ?: "Grok থেকে উত্তর পাওয়া যায়নি।"
                _diagnostics.update {
                    it.copy(grokHealth = ProviderHealthStatus.Failed(msg), grokLastError = msg)
                }
                AiTurnOutcome.Error(msg)
            }
        )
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
            // If Grok or Gemini returned plain Bengali text instead of JSON, still use it cleanly as CHAT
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
        val sysInstruction = buildSystemInstruction(settings, memories)
        val primaryId = settings.selectedModel.modelId
        val fallbackId = AyraModelOption.GEMINI_3_5_FLASH_LITE.modelId
        val scaledBitmap = bitmap?.let { downscaleBitmap(it, maxDimension = 1024) }

        val geminiResult = try {
            val primaryModel by lazy { createStreamingTextModel(primaryId, sysInstruction) }
            val fallbackModel by lazy {
                if (primaryId == fallbackId) primaryModel else createStreamingTextModel(fallbackId, sysInstruction)
            }

            val fullText = runGeminiWithInternalFallback(primaryModel, fallbackModel) { model ->
                val acc = StringBuilder()
                val flow = if (scaledBitmap != null) {
                    val promptContent = content {
                        image(scaledBitmap)
                        text(promptText)
                    }
                    model.generateContentStream(promptContent)
                } else {
                    val chat = model.startChat(history = buildHistoryContent(history))
                    chat.sendMessageStream(promptText)
                }
                flow.collect { chunk ->
                    val delta = chunk.text
                    if (!delta.isNullOrEmpty()) {
                        acc.append(delta)
                        onChunk(acc.toString())
                    }
                }
                acc.toString()
            }
            if (fullText.isBlank()) {
                Result.failure(IllegalStateException("উত্তর পাওয়া যায়নি।"))
            } else {
                _diagnostics.update { it.copy(lastUsedProvider = AiProviderType.GEMINI, failoverNotice = null) }
                Result.success(translateToBengaliIfNeeded(fullText, settings))
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Gemini multimodal/text failed", e)
            Result.failure(Exception(classifyError(e).message))
        }

        // Fallback to Grok for text/document analysis if Gemini failed
        if (geminiResult.isFailure && scaledBitmap == null && settings.grokEnabled && grokClient.isConfigured()) {
            val grokTextRes = grokClient.streamChatCompletion(
                modelId = settings.grokModelId,
                systemPrompt = buildSystemPromptText(settings, memories, extraJsonInstruction = false),
                messages = buildGrokMessages(history, promptText),
                onDelta = { delta -> onChunk(delta) }
            )
            grokTextRes.onSuccess { raw ->
                _diagnostics.update {
                    it.copy(
                        lastUsedProvider = AiProviderType.GROK,
                        failoverNotice = "Gemini ব্যর্থ হওয়ায় Grok দিয়ে বিশ্লেষণ করা হয়েছে।"
                    )
                }
                return Result.success(translateToBengaliIfNeeded(raw, settings))
            }
        }

        return geminiResult
    }

    suspend fun summarizeScreenContext(
        structuredContext: String,
        userPrompt: String,
        settings: AyraSettings
    ): Result<String> {
        val promptRule = """
            You are AYRA AI, a personal Bengali voice assistant.
            Explain or summarize the Android screen strictly using ONLY the verified text and UI elements provided below.
            CRITICAL HONESTY RULE:
            - NEVER guess, fabricate, or assume anything not explicitly listed in the screen data.
            - If information is not visible, state clearly that it is not visible on the current screen.
            - Reply in natural, conversational Bengali (বাংলা) suited for spoken voice output (2-5 clear sentences).
        """.trimIndent()
        val prompt = "User request: $userPrompt\n\nVerified Screen Data:\n$structuredContext"

        val primaryId = settings.selectedModel.modelId
        val fallbackId = AyraModelOption.GEMINI_3_5_FLASH_LITE.modelId
        val sysInstruction = content("system") { text(promptRule) }

        val geminiRes = try {
            val primaryModel by lazy { createStreamingTextModel(primaryId, sysInstruction) }
            val fallbackModel by lazy {
                if (primaryId == fallbackId) primaryModel else createStreamingTextModel(fallbackId, sysInstruction)
            }
            val reply = runGeminiWithInternalFallback(primaryModel, fallbackModel) { model ->
                val acc = StringBuilder()
                model.generateContentStream(prompt).collect { chunk ->
                    acc.append(chunk.text.orEmpty())
                }
                acc.toString()
            }
            if (reply.isBlank()) Result.failure(IllegalStateException("খালি উত্তর"))
            else Result.success(translateToBengaliIfNeeded(reply, settings))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }

        if (geminiRes.isFailure && settings.grokEnabled && grokClient.isConfigured()) {
            val grokRes = grokClient.streamChatCompletion(
                modelId = settings.grokModelId,
                systemPrompt = promptRule,
                messages = listOf(GrokChatMessage("user", prompt)),
                onDelta = {}
            )
            grokRes.onSuccess { raw ->
                return Result.success(translateToBengaliIfNeeded(raw, settings))
            }
        }
        return geminiRes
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

    private fun classifyError(e: Exception): AiTurnOutcome.Error {
        val raw = e.localizedMessage.orEmpty()
        val lower = raw.lowercase()
        val isQuota = e is QuotaExceededException || "429" in lower || "quota" in lower || "rate limit" in lower
        val isAppCheck = "403" in lower || "app check" in lower || "attestation" in lower
        val message = when {
            isAppCheck -> "AI যাচাইকরণ সম্পন্ন হয়নি। অনুগ্রহ করে কিছুক্ষণ পর আবার চেষ্টা করো।"
            isQuota -> "AI ব্যবহারের সীমা সাময়িকভাবে পূর্ণ হয়েছে। একটু পরে আবার চেষ্টা করো।"
            "network" in lower || "unable to resolve host" in lower || "timeout" in lower ->
                "ইন্টারনেট সংযোগে সমস্যা হচ্ছে। নেটওয়ার্ক পরীক্ষা করে আবার চেষ্টা করো।"
            else -> "এই মুহূর্তে উত্তর তৈরি করা যায়নি। আবার চেষ্টা করো।"
        }
        return AiTurnOutcome.Error(
            message = message,
            isQuotaOrRateLimit = isQuota,
            isAppCheckOrConfig = isAppCheck
        )
    }

    companion object {
        fun containsBengaliScript(text: String): Boolean {
            return BENGALI_CHAR_REGEX.containsMatchIn(text)
        }

        fun resolveProviderOrder(settings: AyraSettings, hasGrokKey: Boolean? = null): List<AiProviderType> {
            val grokUsable = settings.grokEnabled && (hasGrokKey ?: true)
            val ordered = mutableListOf<AiProviderType>()
            if (settings.primaryAiProvider == AiProviderType.GROK && grokUsable) {
                ordered.add(AiProviderType.GROK)
            } else {
                ordered.add(AiProviderType.GEMINI)
            }
            val fb = settings.fallbackAiProvider
            if (fb != null && fb !in ordered) {
                if (fb == AiProviderType.GEMINI || grokUsable) {
                    ordered.add(fb)
                }
            }
            if (AiProviderType.GEMINI !in ordered) ordered.add(AiProviderType.GEMINI)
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
