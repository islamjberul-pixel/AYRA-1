package com.example.ai

import android.content.Context
import android.util.Log
import com.example.network.NetworkResilience
import com.example.security.ApiKeyStore
import com.example.security.ApiProviderKey
import com.example.security.SecretRedactor
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.net.URI

private const val TAG = "UniversalOptionalAi"

enum class OptionalAiProtocol(val label: String) {
    GEMINI_REST("Gemini REST"),
    OPENAI_COMPATIBLE("OpenAI-Compatible")
}

enum class OptionalProviderPreset(
    val label: String,
    val defaultBaseUrl: String,
    val defaultProtocol: OptionalAiProtocol,
    val requiresCustomUrl: Boolean
) {
    GEMINI_OFFICIAL(
        label = "Gemini (অন্য কী)",
        defaultBaseUrl = "https://generativelanguage.googleapis.com/v1beta",
        defaultProtocol = OptionalAiProtocol.GEMINI_REST,
        requiresCustomUrl = false
    ),
    GROQ_OFFICIAL(
        label = "Groq (অন্য কী)",
        defaultBaseUrl = "https://api.groq.com/openai/v1",
        defaultProtocol = OptionalAiProtocol.OPENAI_COMPATIBLE,
        requiresCustomUrl = false
    ),
    OPENAI_OFFICIAL(
        label = "OpenAI",
        defaultBaseUrl = "https://api.openai.com/v1",
        defaultProtocol = OptionalAiProtocol.OPENAI_COMPATIBLE,
        requiresCustomUrl = false
    ),
    XAI_GROK(
        label = "xAI Grok",
        defaultBaseUrl = "https://api.x.ai/v1",
        defaultProtocol = OptionalAiProtocol.OPENAI_COMPATIBLE,
        requiresCustomUrl = false
    ),
    OPENROUTER(
        label = "OpenRouter",
        defaultBaseUrl = "https://openrouter.ai/api/v1",
        defaultProtocol = OptionalAiProtocol.OPENAI_COMPATIBLE,
        requiresCustomUrl = false
    ),
    OPENAI_COMPATIBLE(
        label = "কাস্টম Endpoint",
        defaultBaseUrl = "",
        defaultProtocol = OptionalAiProtocol.OPENAI_COMPATIBLE,
        requiresCustomUrl = true
    )
}

data class OptionalModelInfo(
    val id: String,
    val displayName: String,
    val supportsTextGeneration: Boolean = true,
    val supportsStreaming: Boolean = true,
    val supportsJsonMode: Boolean = true,
    val supportsVision: Boolean = false
)

data class OptionalConnectionResult(
    val preset: OptionalProviderPreset,
    val providerName: String,
    val baseUrl: String,
    val protocol: OptionalAiProtocol,
    val selectedModel: String,
    val availableModels: List<OptionalModelInfo>,
    val modelsApiSupported: Boolean,
    val testedAtMs: Long,
    val latencyMs: Long
)

/**
 * Modular third-slot Universal Optional AI adapter supporting:
 * - Official Gemini REST (independent key)
 * - Official Groq Cloud (independent key)
 * - OpenAI, xAI Grok, OpenRouter, and custom OpenAI-compatible HTTPS endpoints
 * Honestly uses GET /models where supported, falls back to user-entered Model ID ONLY when
 * an endpoint does not expose /models, and rejects unsupported/invalid keys clearly.
 */
class UniversalOptionalAiClient(
    private val apiKeyStore: ApiKeyStore? = null,
    private val context: Context? = null
) {
    private val client = NetworkResilience.buildResilientOkHttpClient(
        connectTimeoutSec = 15L,
        readTimeoutSec = 45L,
        writeTimeoutSec = 20L
    )

    fun configuredApiKey(): String =
        NetworkResilience.cleanApiKey(apiKeyStore?.getKey(ApiProviderKey.OPTIONAL_AI))

    fun isConfigured(): Boolean = configuredApiKey().isNotBlank()

    suspend fun connectAndDetect(
        apiKeyOverride: String? = null,
        preset: OptionalProviderPreset,
        providerNameInput: String = "",
        rawBaseUrl: String = "",
        protocolOverride: OptionalAiProtocol? = null,
        manualModelId: String = "",
        preferredModelId: String = ""
    ): Result<OptionalConnectionResult> = withContext(Dispatchers.IO) {
        val apiKey = NetworkResilience.cleanApiKey(apiKeyOverride ?: configuredApiKey())
        if (apiKey.length < 8) {
            return@withContext Result.failure(
                IllegalArgumentException("সঠিক Optional AI API Key প্রদান করুন।")
            )
        }

        val resolvedUrlResult = resolveAndValidateBaseUrl(preset, rawBaseUrl)
        val cleanBaseUrl = resolvedUrlResult.getOrElse { return@withContext Result.failure(it) }
        val protocol = resolveProtocol(preset, cleanBaseUrl, protocolOverride)
        val effectiveProviderName = providerNameInput.trim().ifBlank { preset.label }

        val netDiag = NetworkResilience.inspectConnectivity(context)
        if (!netDiag.canAttemptNetwork) {
            return@withContext Result.failure(IllegalStateException(netDiag.summaryBn))
        }

        val hostLabel = extractHostLabel(cleanBaseUrl)
        val startMs = System.currentTimeMillis()
        try {
            when (protocol) {
                OptionalAiProtocol.GEMINI_REST -> {
                    val modelsRes = fetchGeminiRestModels(apiKey, cleanBaseUrl)
                    val models = modelsRes.getOrElse { return@withContext Result.failure(it) }
                    if (models.isEmpty()) {
                        return@withContext Result.failure(
                            IllegalStateException("$effectiveProviderName থেকে কোনো চ্যাট মডেল পাওয়া যায়নি।")
                        )
                    }
                    val chosen = selectBestOptionalModel(
                        models = models,
                        preferredModelId = preferredModelId.ifBlank { manualModelId }
                    )
                    val probeQueue = (listOf(chosen) + models.filter { it.id != chosen.id }).take(3)
                    var lastErr: Throwable? = null
                    for (candidate in probeQueue) {
                        val probe = probeGeminiRest(apiKey, cleanBaseUrl, candidate.id)
                        if (probe.isSuccess) {
                            val now = System.currentTimeMillis()
                            return@withContext Result.success(
                                OptionalConnectionResult(
                                    preset = preset,
                                    providerName = effectiveProviderName,
                                    baseUrl = cleanBaseUrl,
                                    protocol = protocol,
                                    selectedModel = candidate.id,
                                    availableModels = models,
                                    modelsApiSupported = true,
                                    testedAtMs = now,
                                    latencyMs = (now - startMs).coerceAtLeast(1L)
                                )
                            )
                        } else {
                            lastErr = probe.exceptionOrNull()
                            val m = lastErr?.message.orEmpty()
                            if ("API Key সঠিক নয়" in m || "অনুমতি নেই" in m) {
                                return@withContext Result.failure(lastErr!!)
                            }
                        }
                    }
                    Result.failure(lastErr ?: IllegalStateException("$effectiveProviderName মডেল যাচাই ব্যর্থ হয়েছে।"))
                }

                OptionalAiProtocol.OPENAI_COMPATIBLE -> {
                    val discovery = fetchOpenAiModelsWithSupportFlag(apiKey, cleanBaseUrl, effectiveProviderName)
                    if (discovery.fatalAuthError != null) {
                        return@withContext Result.failure(IllegalStateException(discovery.fatalAuthError))
                    }

                    if (discovery.modelsApiSupported && discovery.models.isNotEmpty()) {
                        val chosen = selectBestOptionalModel(
                            models = discovery.models,
                            preferredModelId = preferredModelId.ifBlank { manualModelId }
                        )
                        val candidates = (listOf(chosen) + discovery.models.filter { it.id != chosen.id }).take(3)
                        var lastErr: Throwable? = null
                        for (candidate in candidates) {
                            val probe = probeOpenAiCompatible(apiKey, cleanBaseUrl, candidate.id, effectiveProviderName)
                            if (probe.isSuccess) {
                                val now = System.currentTimeMillis()
                                return@withContext Result.success(
                                    OptionalConnectionResult(
                                        preset = preset,
                                        providerName = effectiveProviderName,
                                        baseUrl = cleanBaseUrl,
                                        protocol = protocol,
                                        selectedModel = candidate.id,
                                        availableModels = discovery.models,
                                        modelsApiSupported = true,
                                        testedAtMs = now,
                                        latencyMs = (now - startMs).coerceAtLeast(1L)
                                    )
                                )
                            } else {
                                lastErr = probe.exceptionOrNull()
                                val m = lastErr?.message.orEmpty()
                                if ("API Key সঠিক নয়" in m || "অনুমতি নেই" in m) {
                                    return@withContext Result.failure(lastErr!!)
                                }
                            }
                        }
                        return@withContext Result.failure(
                            lastErr ?: IllegalStateException("$effectiveProviderName চ্যাট পরীক্ষা ব্যর্থ হয়েছে।")
                        )
                    } else {
                        // Endpoint does not expose /models (or returned empty). Honest manual Model ID required; NEVER fake auto-detection!
                        val manual = manualModelId.ifBlank { preferredModelId }.trim()
                        if (manual.isBlank()) {
                            val reason = discovery.nonFatalNote
                                ?: "$effectiveProviderName এন্ডপয়েন্ট স্বয়ংক্রিয় Model তালিকা দেয়নি। অনুগ্রহ করে একটি বৈধ Model ID লিখুন।"
                            return@withContext Result.failure(IllegalStateException(reason))
                        }
                        val probe = probeOpenAiCompatible(apiKey, cleanBaseUrl, manual, effectiveProviderName)
                        return@withContext probe.fold(
                            onSuccess = {
                                val now = System.currentTimeMillis()
                                Result.success(
                                    OptionalConnectionResult(
                                        preset = preset,
                                        providerName = effectiveProviderName,
                                        baseUrl = cleanBaseUrl,
                                        protocol = protocol,
                                        selectedModel = manual,
                                        availableModels = listOf(
                                            OptionalModelInfo(
                                                id = manual,
                                                displayName = manual,
                                                supportsTextGeneration = true,
                                                supportsStreaming = true,
                                                supportsJsonMode = true
                                            )
                                        ),
                                        modelsApiSupported = false,
                                        testedAtMs = now,
                                        latencyMs = (now - startMs).coerceAtLeast(1L)
                                    )
                                )
                            },
                            onFailure = { err -> Result.failure(err) }
                        )
                    }
                }
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            val diagnosed = NetworkResilience.classifyNetworkException(context, e, hostLabel)
            val safe = SecretRedactor.sanitize(diagnosed, apiKey)
            Log.w(TAG, "Optional AI connectAndDetect failed ($effectiveProviderName): $safe")
            Result.failure(IllegalStateException("$effectiveProviderName সার্ভারে সংযোগ করা যায়নি: $safe"))
        }
    }

    suspend fun refreshModels(
        preset: OptionalProviderPreset,
        providerName: String,
        rawBaseUrl: String,
        protocol: OptionalAiProtocol,
        apiKeyOverride: String? = null
    ): Result<List<OptionalModelInfo>> = withContext(Dispatchers.IO) {
        val apiKey = NetworkResilience.cleanApiKey(apiKeyOverride ?: configuredApiKey())
        if (apiKey.isBlank()) {
            return@withContext Result.failure(IllegalStateException("Optional AI API Key সংযুক্ত নেই।"))
        }
        val cleanBaseUrl = resolveAndValidateBaseUrl(preset, rawBaseUrl)
            .getOrElse { return@withContext Result.failure(it) }
        val hostLabel = extractHostLabel(cleanBaseUrl)
        try {
            when (protocol) {
                OptionalAiProtocol.GEMINI_REST -> fetchGeminiRestModels(apiKey, cleanBaseUrl)
                OptionalAiProtocol.OPENAI_COMPATIBLE -> {
                    val disc = fetchOpenAiModelsWithSupportFlag(apiKey, cleanBaseUrl, providerName)
                    if (disc.fatalAuthError != null) {
                        Result.failure(IllegalStateException(disc.fatalAuthError))
                    } else if (!disc.modelsApiSupported || disc.models.isEmpty()) {
                        Result.failure(
                            IllegalStateException(
                                disc.nonFatalNote ?: "$providerName এন্ডপয়েন্ট /models তালিকা সমর্থন করে না। ম্যানুয়াল Model ID ব্যবহার করুন।"
                            )
                        )
                    } else {
                        Result.success(disc.models)
                    }
                }
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            val diagnosed = NetworkResilience.classifyNetworkException(context, e, hostLabel)
            Result.failure(IllegalStateException(SecretRedactor.sanitize(diagnosed, apiKey)))
        }
    }

    suspend fun requestStructuredJson(
        providerName: String,
        baseUrl: String,
        protocol: OptionalAiProtocol,
        modelId: String,
        systemPrompt: String,
        messages: List<GroqChatMessage>,
        supportsJsonMode: Boolean = true,
        apiKeyOverride: String? = null
    ): Result<String> = withContext(Dispatchers.IO) {
        val apiKey = NetworkResilience.cleanApiKey(apiKeyOverride ?: configuredApiKey())
        if (apiKey.isBlank()) {
            return@withContext Result.failure(IllegalStateException("$providerName API Key সংযুক্ত নেই।"))
        }
        val cleanModel = modelId.trim()
        if (cleanModel.isBlank()) {
            return@withContext Result.failure(IllegalStateException("$providerName মডেল নির্বাচিত নেই।"))
        }
        val cleanUrl = NetworkResilience.validateHttpsBaseUrl(baseUrl)
            .getOrElse { return@withContext Result.failure(it) }
        val hostLabel = extractHostLabel(cleanUrl)

        try {
            when (protocol) {
                OptionalAiProtocol.GEMINI_REST -> {
                    val gemMessages = messages.map {
                        GeminiChatMessage(if (it.role == "assistant") "model" else "user", it.content)
                    }
                    val embedSys = GeminiClient.isGemmaModel(cleanModel)
                    val first = executeGeminiRest(
                        apiKey, cleanUrl, cleanModel, systemPrompt, gemMessages,
                        jsonMode = supportsJsonMode && !embedSys,
                        embedSystemInUserPrompt = embedSys,
                        providerName = providerName
                    )
                    if (first.isSuccess) return@withContext first
                    val err = first.exceptionOrNull()?.message.orEmpty()
                    if ("HTTP 400" in err || "সমর্থন করে না" in err) {
                        return@withContext executeGeminiRest(
                            apiKey, cleanUrl, cleanModel, systemPrompt, gemMessages,
                            jsonMode = false,
                            embedSystemInUserPrompt = true,
                            providerName = providerName
                        )
                    }
                    first
                }

                OptionalAiProtocol.OPENAI_COMPATIBLE -> {
                    val first = executeOpenAiCompatible(
                        apiKey, cleanUrl, cleanModel, systemPrompt, messages,
                        jsonMode = supportsJsonMode,
                        providerName = providerName
                    )
                    if (first.isSuccess) return@withContext first
                    val err = first.exceptionOrNull()?.message.orEmpty().lowercase()
                    if ("http 400" in err || "json" in err || "response_format" in err) {
                        return@withContext executeOpenAiCompatible(
                            apiKey, cleanUrl, cleanModel, systemPrompt, messages,
                            jsonMode = false,
                            providerName = providerName
                        )
                    }
                    first
                }
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            val diagnosed = NetworkResilience.classifyNetworkException(context, e, hostLabel)
            val safe = SecretRedactor.sanitize(diagnosed, apiKey)
            Result.failure(IllegalStateException("$providerName সংযোগ ত্রুটি: $safe"))
        }
    }

    suspend fun streamChatCompletion(
        providerName: String,
        baseUrl: String,
        protocol: OptionalAiProtocol,
        modelId: String,
        systemPrompt: String,
        messages: List<GroqChatMessage>,
        apiKeyOverride: String? = null,
        onDelta: suspend (String) -> Unit
    ): Result<String> = withContext(Dispatchers.IO) {
        val apiKey = NetworkResilience.cleanApiKey(apiKeyOverride ?: configuredApiKey())
        if (apiKey.isBlank()) {
            return@withContext Result.failure(IllegalStateException("$providerName API Key সংযুক্ত নেই।"))
        }
        val cleanModel = modelId.trim()
        if (cleanModel.isBlank()) {
            return@withContext Result.failure(IllegalStateException("$providerName মডেল নির্বাচিত নেই।"))
        }
        val cleanUrl = NetworkResilience.validateHttpsBaseUrl(baseUrl)
            .getOrElse { return@withContext Result.failure(it) }
        val hostLabel = extractHostLabel(cleanUrl)

        var emittedAny = false
        try {
            when (protocol) {
                OptionalAiProtocol.GEMINI_REST -> {
                    val gemMessages = messages.map {
                        GeminiChatMessage(if (it.role == "assistant") "model" else "user", it.content)
                    }
                    val embedSys = GeminiClient.isGemmaModel(cleanModel)
                    val payload = GeminiClient.buildGenerateContentPayload(
                        systemPrompt = systemPrompt,
                        messages = gemMessages,
                        bitmap = null,
                        jsonMode = false,
                        embedSystemInUserPrompt = embedSys,
                        maxOutputTokens = 2048
                    )
                    val req = Request.Builder()
                        .url("${cleanUrl.trimEnd('/')}/models/$cleanModel:streamGenerateContent?alt=sse")
                        .addHeader("x-goog-api-key", apiKey)
                        .addHeader("Content-Type", "application/json")
                        .addHeader("Accept", "text/event-stream")
                        .post(payload.toRequestBody("application/json; charset=utf-8".toMediaType()))
                        .build()

                    client.newCall(req).execute().use { resp ->
                        if (!resp.isSuccessful) {
                            val errBody = resp.body?.string().orEmpty()
                            if (resp.code == 400 || resp.code == 404) {
                                val fallback = executeGeminiRest(
                                    apiKey, cleanUrl, cleanModel, systemPrompt, gemMessages,
                                    jsonMode = false, embedSystemInUserPrompt = true, providerName = providerName
                                )
                                fallback.onSuccess { if (it.isNotBlank()) onDelta(it) }
                                return@withContext fallback
                            }
                            return@withContext Result.failure(
                                IllegalStateException(mapHttpError(resp.code, errBody, apiKey, providerName, "$providerName স্ট্রিম ব্যর্থ"))
                            )
                        }
                        val stream = resp.body?.byteStream()
                            ?: return@withContext Result.failure(IllegalStateException("$providerName স্ট্রিম খালি।"))
                        val acc = StringBuilder()
                        stream.bufferedReader().use { reader ->
                            while (currentCoroutineContext().isActive) {
                                val line = reader.readLine() ?: break
                                if (!line.startsWith("data:")) continue
                                val delta = GeminiClient.extractGenerateContentText(line.removePrefix("data:").trim()) ?: continue
                                if (delta.isNotEmpty()) {
                                    emittedAny = true
                                    acc.append(delta)
                                    onDelta(delta)
                                }
                            }
                        }
                        val full = acc.toString().trim()
                        if (full.isBlank()) Result.failure(IllegalStateException("$providerName কোনো টেক্সট পাঠায়নি।"))
                        else Result.success(full)
                    }
                }

                OptionalAiProtocol.OPENAI_COMPATIBLE -> {
                    val payload = GroqClient.buildChatCompletionPayload(
                        modelId = cleanModel,
                        systemPrompt = systemPrompt,
                        messages = messages,
                        stream = true,
                        jsonMode = false
                    )
                    val req = buildOpenAiRequestBuilder(buildChatCompletionsEndpoint(cleanUrl), apiKey, cleanUrl)
                        .addHeader("Content-Type", "application/json")
                        .addHeader("Accept", "text/event-stream")
                        .post(payload.toRequestBody("application/json; charset=utf-8".toMediaType()))
                        .build()

                    client.newCall(req).execute().use { resp ->
                        if (!resp.isSuccessful) {
                            val errBody = resp.body?.string().orEmpty()
                            if (resp.code == 400 || resp.code == 404 || resp.code == 501) {
                                val fallback = executeOpenAiCompatible(
                                    apiKey, cleanUrl, cleanModel, systemPrompt, messages,
                                    jsonMode = false, providerName = providerName
                                )
                                fallback.onSuccess { if (it.isNotBlank()) onDelta(it) }
                                return@withContext fallback
                            }
                            return@withContext Result.failure(
                                IllegalStateException(mapHttpError(resp.code, errBody, apiKey, providerName, "$providerName স্ট্রিম ব্যর্থ"))
                            )
                        }
                        val stream = resp.body?.byteStream()
                            ?: return@withContext Result.failure(IllegalStateException("$providerName স্ট্রিম খালি।"))
                        val acc = StringBuilder()
                        stream.bufferedReader().use { reader ->
                            while (currentCoroutineContext().isActive) {
                                val line = reader.readLine() ?: break
                                if (!line.startsWith("data:")) continue
                                val delta = GroqClient.extractSseDeltaText(line) ?: continue
                                if (delta.isNotEmpty()) {
                                    emittedAny = true
                                    acc.append(delta)
                                    onDelta(delta)
                                }
                            }
                        }
                        val full = acc.toString().trim()
                        if (full.isBlank()) Result.failure(IllegalStateException("$providerName কোনো টেক্সট পাঠায়নি।"))
                        else Result.success(full)
                    }
                }
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            val diagnosed = NetworkResilience.classifyNetworkException(context, e, hostLabel)
            val safe = SecretRedactor.sanitize(diagnosed, apiKey)
            if (emittedAny) Result.failure(AlreadyStreamedException(safe))
            else Result.failure(IllegalStateException("$providerName সংযোগ ত্রুটি: $safe"))
        }
    }

    private data class OpenAiModelsDiscovery(
        val models: List<OptionalModelInfo>,
        val modelsApiSupported: Boolean,
        val fatalAuthError: String? = null,
        val nonFatalNote: String? = null
    )

    private fun fetchGeminiRestModels(apiKey: String, baseUrl: String): Result<List<OptionalModelInfo>> {
        val req = Request.Builder()
            .url("${baseUrl.trimEnd('/')}/models?pageSize=100")
            .addHeader("x-goog-api-key", apiKey)
            .addHeader("Accept", "application/json")
            .get()
            .build()
        client.newCall(req).execute().use { resp ->
            val body = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                return Result.failure(
                    IllegalStateException(mapHttpError(resp.code, body, apiKey, "Gemini", "মডেল তালিকা লোড ব্যর্থ"))
                )
            }
            val parsed = GeminiClient.parseAndFilterModelsJson(body).map { gm ->
                OptionalModelInfo(
                    id = gm.id,
                    displayName = gm.displayName,
                    supportsTextGeneration = gm.supportsTextGeneration,
                    supportsStreaming = gm.supportsStreaming,
                    supportsJsonMode = gm.supportsJsonMode,
                    supportsVision = gm.supportsVision
                )
            }
            return Result.success(parsed)
        }
    }

    private fun probeGeminiRest(apiKey: String, baseUrl: String, modelId: String): Result<String> =
        executeGeminiRest(
            apiKey = apiKey,
            baseUrl = baseUrl,
            modelId = modelId,
            systemPrompt = "",
            messages = listOf(GeminiChatMessage("user", "Reply ONLY with: সংযোগ সফল")),
            jsonMode = false,
            embedSystemInUserPrompt = false,
            providerName = "Gemini",
            maxTokens = 24
        )

    private fun executeGeminiRest(
        apiKey: String,
        baseUrl: String,
        modelId: String,
        systemPrompt: String,
        messages: List<GeminiChatMessage>,
        jsonMode: Boolean,
        embedSystemInUserPrompt: Boolean,
        providerName: String,
        maxTokens: Int = 2048
    ): Result<String> {
        val payload = GeminiClient.buildGenerateContentPayload(
            systemPrompt = systemPrompt,
            messages = messages,
            bitmap = null,
            jsonMode = jsonMode,
            embedSystemInUserPrompt = embedSystemInUserPrompt,
            maxOutputTokens = maxTokens
        )
        val req = Request.Builder()
            .url("${baseUrl.trimEnd('/')}/models/$modelId:generateContent")
            .addHeader("x-goog-api-key", apiKey)
            .addHeader("Content-Type", "application/json")
            .addHeader("Accept", "application/json")
            .post(payload.toRequestBody("application/json; charset=utf-8".toMediaType()))
            .build()
        client.newCall(req).execute().use { resp ->
            val body = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                return Result.failure(
                    IllegalStateException(mapHttpError(resp.code, body, apiKey, providerName, "$providerName পরীক্ষা ব্যর্থ ($modelId)"))
                )
            }
            val text = GeminiClient.extractGenerateContentText(body)
            return if (text.isNullOrBlank()) {
                Result.failure(IllegalStateException("$providerName ($modelId) থেকে খালি উত্তর এসেছে।"))
            } else {
                Result.success(text)
            }
        }
    }

    private fun fetchOpenAiModelsWithSupportFlag(
        apiKey: String,
        baseUrl: String,
        providerName: String
    ): OpenAiModelsDiscovery {
        val req = buildOpenAiRequestBuilder(buildModelsEndpoint(baseUrl), apiKey, baseUrl)
            .addHeader("Accept", "application/json")
            .get()
            .build()

        client.newCall(req).execute().use { resp ->
            val body = resp.body?.string().orEmpty()
            if (resp.code == 401 || resp.code == 403) {
                return OpenAiModelsDiscovery(
                    models = emptyList(),
                    modelsApiSupported = false,
                    fatalAuthError = mapHttpError(resp.code, body, apiKey, providerName, "$providerName API Key যাচাই ব্যর্থ")
                )
            }
            if (resp.code == 404 || resp.code == 405 || resp.code == 501) {
                return OpenAiModelsDiscovery(
                    models = emptyList(),
                    modelsApiSupported = false,
                    nonFatalNote = "$providerName সার্ভার /models তালিকা সমর্থন করে না (HTTP ${resp.code})। ম্যানুয়াল Model ID দিন।"
                )
            }
            if (!resp.isSuccessful) {
                return OpenAiModelsDiscovery(
                    models = emptyList(),
                    modelsApiSupported = false,
                    fatalAuthError = mapHttpError(resp.code, body, apiKey, providerName, "$providerName মডেল লোড ব্যর্থ")
                )
            }
            val parsed = parseOpenAiCompatibleModelsJson(body)
            return if (parsed.isEmpty()) {
                OpenAiModelsDiscovery(
                    models = emptyList(),
                    modelsApiSupported = false,
                    nonFatalNote = "$providerName /models থেকে কোনো চ্যাট মডেল পাওয়া যায়নি। ম্যানুয়াল Model ID দিন।"
                )
            } else {
                OpenAiModelsDiscovery(
                    models = parsed,
                    modelsApiSupported = true
                )
            }
        }
    }

    private fun probeOpenAiCompatible(
        apiKey: String,
        baseUrl: String,
        modelId: String,
        providerName: String
    ): Result<String> = executeOpenAiCompatible(
        apiKey = apiKey,
        baseUrl = baseUrl,
        modelId = modelId,
        systemPrompt = "Reply ONLY with: সংযোগ সফল",
        messages = listOf(GroqChatMessage("user", "সংযোগ পরীক্ষা")),
        jsonMode = false,
        providerName = providerName,
        maxTokens = 24
    )

    private fun executeOpenAiCompatible(
        apiKey: String,
        baseUrl: String,
        modelId: String,
        systemPrompt: String,
        messages: List<GroqChatMessage>,
        jsonMode: Boolean,
        providerName: String,
        maxTokens: Int? = 2048
    ): Result<String> {
        val payload = GroqClient.buildChatCompletionPayload(
            modelId = modelId,
            systemPrompt = systemPrompt,
            messages = messages,
            stream = false,
            jsonMode = jsonMode,
            maxTokens = maxTokens
        )
        val req = buildOpenAiRequestBuilder(buildChatCompletionsEndpoint(baseUrl), apiKey, baseUrl)
            .addHeader("Content-Type", "application/json")
            .addHeader("Accept", "application/json")
            .post(payload.toRequestBody("application/json; charset=utf-8".toMediaType()))
            .build()

        client.newCall(req).execute().use { resp ->
            val body = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                return Result.failure(
                    IllegalStateException(mapHttpError(resp.code, body, apiKey, providerName, "$providerName পরীক্ষা ব্যর্থ ($modelId)"))
                )
            }
            val content = GroqClient.extractChatCompletionContent(body)
            return if (content.isNullOrBlank()) {
                Result.failure(IllegalStateException("$providerName ($modelId) থেকে খালি উত্তর এসেছে।"))
            } else {
                Result.success(content)
            }
        }
    }

    private fun buildOpenAiRequestBuilder(url: String, apiKey: String, baseUrl: String): Request.Builder {
        val b = Request.Builder()
            .url(url)
            .addHeader("Authorization", "Bearer $apiKey")
        if ("openrouter.ai" in baseUrl.lowercase()) {
            b.addHeader("X-Title", "AYRA AI")
        }
        return b
    }

    private fun mapHttpError(
        code: Int,
        rawBody: String,
        apiKey: String,
        providerName: String,
        prefix: String
    ): String {
        val apiMsg = runCatching {
            val root = JSONObject(rawBody)
            root.optJSONObject("error")?.optString("message").orEmpty()
                .ifBlank { root.optString("message").orEmpty() }
                .ifBlank { root.optString("error").orEmpty() }
        }.getOrDefault("")
        val clean = SecretRedactor.sanitize(apiMsg, apiKey)
        return when (code) {
            400 -> if (clean.isNotBlank()) "$providerName অনুরোধ ব্যর্থ (HTTP 400): $clean" else "$providerName অনুরোধ ব্যর্থ (HTTP 400)।"
            401, 403 -> "$providerName API Key সঠিক নয় বা অনুমতি নেই (HTTP $code)।"
            404 -> "নির্বাচিত $providerName মডেল বা এন্ডপয়েন্ট পাওয়া যায়নি (HTTP 404)।"
            429 -> "$providerName ব্যবহারের সীমা পূর্ণ হয়েছে (HTTP 429)।"
            500, 502, 503, 504 -> "$providerName সার্ভার সাময়িকভাবে ব্যস্ত আছে (HTTP $code)।"
            else -> if (clean.isNotBlank()) "$prefix (HTTP $code): $clean" else "$prefix (HTTP $code)।"
        }
    }

    companion object {
        private val EXCLUDED_KEYWORDS = listOf(
            "whisper", "distil-whisper", "tts", "playai", "orpheus",
            "guard", "safeguard", "embed", "embedding", "rerank",
            "moderation", "dall-e", "imagen", "sora", "veo", "audio",
            "realtime", "transcribe", "aqa"
        )

        fun resolveAndValidateBaseUrl(
            preset: OptionalProviderPreset,
            rawBaseUrl: String
        ): Result<String> {
            val candidate = if (!preset.requiresCustomUrl && rawBaseUrl.isBlank()) {
                preset.defaultBaseUrl
            } else {
                rawBaseUrl.ifBlank { preset.defaultBaseUrl }
            }
            return NetworkResilience.validateHttpsBaseUrl(candidate)
        }

        fun resolveProtocol(
            preset: OptionalProviderPreset,
            cleanBaseUrl: String,
            override: OptionalAiProtocol? = null
        ): OptionalAiProtocol {
            if (override != null) return override
            if (preset == OptionalProviderPreset.GEMINI_OFFICIAL ||
                "generativelanguage.googleapis.com" in cleanBaseUrl.lowercase()
            ) {
                return OptionalAiProtocol.GEMINI_REST
            }
            return preset.defaultProtocol
        }

        fun buildModelsEndpoint(cleanBaseUrl: String): String {
            val base = cleanBaseUrl.trim().trimEnd('/')
            return when {
                base.endsWith("/chat/completions", ignoreCase = true) ->
                    base.removeSuffix("/chat/completions") + "/models"
                base.endsWith("/models", ignoreCase = true) -> base
                else -> "$base/models"
            }
        }

        fun buildChatCompletionsEndpoint(cleanBaseUrl: String): String {
            val base = cleanBaseUrl.trim().trimEnd('/')
            return if (base.endsWith("/chat/completions", ignoreCase = true)) {
                base
            } else {
                "$base/chat/completions"
            }
        }

        fun isOpenAiCompatibleChatModel(modelId: String): Boolean {
            val lower = modelId.lowercase().trim()
            if (lower.isBlank()) return false
            if ("instruct" in lower && "davinci" in lower) return false
            return EXCLUDED_KEYWORDS.none { it in lower }
        }

        fun parseOpenAiCompatibleModelsJson(rawJson: String): List<OptionalModelInfo> {
            return runCatching {
                val root = JSONObject(rawJson)
                val arr = root.optJSONArray("data") ?: root.optJSONArray("models") ?: return emptyList()
                buildList {
                    for (i in 0 until arr.length()) {
                        val obj = arr.optJSONObject(i) ?: continue
                        val id = obj.optString("id").ifBlank { obj.optString("name") }.trim()
                        val active = obj.optBoolean("active", true)
                        if (!active || !isOpenAiCompatibleChatModel(id)) continue
                        val displayName = obj.optString("name").trim().ifBlank { id }
                        val lower = id.lowercase()
                        add(
                            OptionalModelInfo(
                                id = id,
                                displayName = displayName,
                                supportsTextGeneration = true,
                                supportsStreaming = true,
                                supportsJsonMode = "compound" !in lower && "o1-mini" !in lower,
                                supportsVision = "vision" in lower || "gpt-4o" in lower || "gpt-4.1" in lower || "claude-3" in lower || "gemini" in lower
                            )
                        )
                    }
                }.distinctBy { it.id }.sortedByDescending { scoreOptionalModel(it.id) }
            }.getOrDefault(emptyList())
        }

        fun scoreOptionalModel(modelId: String): Int {
            val lower = modelId.lowercase()
            var score = 100
            if ("gemini-2.5-flash" in lower) score += 90
            else if ("gemini" in lower && "flash" in lower) score += 75
            if ("gpt-4o" in lower || "gpt-4.1" in lower || "gpt-5" in lower) score += 85
            if ("llama-3.3" in lower || "llama-4" in lower) score += 80
            if ("grok-3" in lower) score += 80
            if ("claude-3" in lower || "claude-sonnet" in lower) score += 75
            if ("deepseek" in lower || "qwen" in lower) score += 50
            if ("versatile" in lower || "mini" in lower || "fast" in lower) score += 20
            if ("preview" in lower || "exp" in lower) score -= 15
            return score
        }

        fun selectBestOptionalModel(
            models: List<OptionalModelInfo>,
            preferredModelId: String = ""
        ): OptionalModelInfo {
            if (preferredModelId.isNotBlank()) {
                models.firstOrNull { it.id.equals(preferredModelId.trim(), ignoreCase = true) }?.let { return it }
            }
            return models.maxByOrNull { scoreOptionalModel(it.id) } ?: models.first()
        }

        private fun extractHostLabel(baseUrl: String): String {
            return runCatching { URI(baseUrl).host?.takeIf { it.isNotBlank() } }.getOrNull() ?: baseUrl
        }
    }
}
