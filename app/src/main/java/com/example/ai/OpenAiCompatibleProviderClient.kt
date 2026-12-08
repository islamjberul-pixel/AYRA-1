package com.example.ai

import android.content.Context
import android.util.Log
import com.example.data.repository.AiProviderType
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
import okhttp3.Response
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

private const val TAG = "OpenAiCompatClient"

enum class ProviderFailureCategory(val labelBn: String) {
    NONE("স্বাভাবিক"),
    QUOTA_OR_RATE_LIMIT("কোটা/রেট-লিমিট শেষ"),
    AUTH_OR_KEY("API Key বা অনুমতি ত্রুটি"),
    MODEL_UNSUPPORTED("মডেল বা অনুরোধ অসমর্থিত"),
    SERVER_ERROR("সার্ভার সাময়িকভাবে ব্যস্ত"),
    TIMEOUT("সময়সীমা অতিক্রম"),
    DNS_OR_NETWORK("নেটওয়ার্ক/DNS ত্রুটি"),
    UNKNOWN("অজানা ত্রুটি")
}

data class DedicatedProviderConnectionResult(
    val provider: AiProviderType,
    val selectedModel: String,
    val availableModels: List<String>,
    val usageOrCredits: String,
    val testedAtMs: Long,
    val latencyMs: Long
)

class DedicatedProviderHttpException(
    val httpCode: Int,
    val category: ProviderFailureCategory,
    val retryAfterSeconds: Long? = null,
    override val message: String
) : IllegalStateException(message)

/**
 * Dedicated OpenAI-compatible client powering first-class provider slots:
 * - OpenRouter: https://openrouter.ai/api/v1 (+ /key credit query + HTTP-Referer/X-Title headers)
 * - AIMLAPI:    https://api.aimlapi.com/v1
 * - OpenAI:     https://api.openai.com/v1
 * - Z.AI (GLM): https://api.z.ai/api/paas/v4 (with GLM chat-model fallback if /models returns 404)
 */
class OpenAiCompatibleProviderClient(
    private val apiKeyStore: ApiKeyStore? = null,
    private val context: Context? = null
) {
    private val client = NetworkResilience.buildResilientOkHttpClient(
        connectTimeoutSec = 15L,
        readTimeoutSec = 42L,
        writeTimeoutSec = 20L
    )

    fun apiKeySlotFor(provider: AiProviderType): ApiProviderKey = when (provider) {
        AiProviderType.GEMINI -> ApiProviderKey.GEMINI
        AiProviderType.GROQ -> ApiProviderKey.GROQ
        AiProviderType.OPENROUTER -> ApiProviderKey.OPENROUTER
        AiProviderType.AIMLAPI -> ApiProviderKey.AIMLAPI
        AiProviderType.OPENAI -> ApiProviderKey.OPENAI
        AiProviderType.ZAI -> ApiProviderKey.ZAI
        AiProviderType.OPTIONAL -> ApiProviderKey.OPTIONAL_AI
    }

    fun configuredApiKey(provider: AiProviderType): String =
        NetworkResilience.cleanApiKey(apiKeyStore?.getKey(apiKeySlotFor(provider)))

    fun isConfigured(provider: AiProviderType): Boolean =
        configuredApiKey(provider).isNotBlank()

    suspend fun connectAndDetect(
        provider: AiProviderType,
        apiKeyOverride: String? = null,
        preferredModel: String = ""
    ): Result<DedicatedProviderConnectionResult> = withContext(Dispatchers.IO) {
        val baseUrl = provider.officialBaseUrl
        if (baseUrl.isBlank()) {
            return@withContext Result.failure(
                IllegalArgumentException("${provider.label}-এর কোনো নির্দিষ্ট এন্ডপয়েন্ট নেই।")
            )
        }
        val apiKey = NetworkResilience.cleanApiKey(apiKeyOverride ?: configuredApiKey(provider))
        if (apiKey.length < 8) {
            return@withContext Result.failure(
                IllegalArgumentException("সঠিক ${provider.label} API Key প্রদান করুন।")
            )
        }
        val netDiag = NetworkResilience.inspectConnectivity(context)
        if (!netDiag.canAttemptNetwork) {
            return@withContext Result.failure(
                DedicatedProviderHttpException(
                    httpCode = 0,
                    category = ProviderFailureCategory.DNS_OR_NETWORK,
                    message = netDiag.summaryBn
                )
            )
        }

        val startMs = System.currentTimeMillis()
        try {
            val modelsRes = fetchAvailableModels(provider, apiKey)
            val discoveredModels = modelsRes.getOrElse { err ->
                if (provider == AiProviderType.ZAI &&
                    (err as? DedicatedProviderHttpException)?.category == ProviderFailureCategory.MODEL_UNSUPPORTED
                ) {
                    ZAI_OFFICIAL_GLM_MODELS
                } else {
                    return@withContext Result.failure(err)
                }
            }.ifEmpty {
                if (provider == AiProviderType.ZAI) ZAI_OFFICIAL_GLM_MODELS else emptyList()
            }

            if (discoveredModels.isEmpty()) {
                return@withContext Result.failure(
                    IllegalStateException("${provider.label}-এ ব্যবহারযোগ্য কোনো চ্যাট মডেল পাওয়া যায়নি।")
                )
            }

            val preferredClean = preferredModel.trim()
            val primaryChoice = selectBestModel(provider, discoveredModels, preferredClean)
            val probeCandidates = (listOf(primaryChoice) + discoveredModels.filter { it != primaryChoice }).take(4)

            var lastErr: Throwable? = null
            var latestUsage = NO_QUOTA_INFO_BN
            for (candidateId in probeCandidates) {
                val probe = runLiveProbe(provider, baseUrl, apiKey, candidateId)
                if (probe.isSuccess) {
                    latestUsage = probe.getOrNull().orEmpty().ifBlank { NO_QUOTA_INFO_BN }
                    if (provider == AiProviderType.OPENROUTER) {
                        fetchOpenRouterCredits(apiKey)?.let { creditText ->
                            latestUsage = creditText
                        }
                    }
                    val now = System.currentTimeMillis()
                    return@withContext Result.success(
                        DedicatedProviderConnectionResult(
                            provider = provider,
                            selectedModel = candidateId,
                            availableModels = discoveredModels,
                            usageOrCredits = latestUsage,
                            testedAtMs = now,
                            latencyMs = (now - startMs).coerceAtLeast(1L)
                        )
                    )
                } else {
                    lastErr = probe.exceptionOrNull()
                    val cat = (lastErr as? DedicatedProviderHttpException)?.category
                    if (cat == ProviderFailureCategory.AUTH_OR_KEY || cat == ProviderFailureCategory.QUOTA_OR_RATE_LIMIT) {
                        return@withContext Result.failure(lastErr!!)
                    }
                }
            }
            Result.failure(lastErr ?: IllegalStateException("${provider.label} মডেল যাচাই ব্যর্থ হয়েছে।"))
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            val host = runCatching { java.net.URI(baseUrl).host }.getOrNull() ?: provider.label
            val diagnosed = NetworkResilience.classifyNetworkException(context, e, host)
            val safe = SecretRedactor.sanitize(diagnosed, apiKey)
            val cat = classifyNetworkCategory(e)
            Log.w(TAG, "${provider.name} connectAndDetect failed: $safe")
            Result.failure(
                DedicatedProviderHttpException(
                    httpCode = 0,
                    category = cat,
                    message = "${provider.label} সার্ভারে সংযোগ করা যায়নি: $safe"
                )
            )
        }
    }

    suspend fun fetchAvailableModels(
        provider: AiProviderType,
        apiKeyOverride: String? = null
    ): Result<List<String>> = withContext(Dispatchers.IO) {
        val baseUrl = provider.officialBaseUrl
        val apiKey = NetworkResilience.cleanApiKey(apiKeyOverride ?: configuredApiKey(provider))
        if (apiKey.isBlank()) {
            return@withContext Result.failure(IllegalStateException("${provider.label} API Key সংযুক্ত নেই।"))
        }
        try {
            val req = buildRequestBuilder(provider, "$baseUrl/models", apiKey)
                .addHeader("Accept", "application/json")
                .get()
                .build()

            client.newCall(req).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    if (provider == AiProviderType.ZAI && resp.code == 404) {
                        return@withContext Result.success(ZAI_OFFICIAL_GLM_MODELS)
                    }
                    return@withContext Result.failure(
                        buildHttpException(provider, resp, body, apiKey, "${provider.label} মডেল তালিকা ব্যর্থ")
                    )
                }
                val models = parseAndFilterChatModels(provider, body)
                if (models.isEmpty() && provider == AiProviderType.ZAI) {
                    Result.success(ZAI_OFFICIAL_GLM_MODELS)
                } else {
                    Result.success(models)
                }
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            val host = runCatching { java.net.URI(baseUrl).host }.getOrNull() ?: provider.label
            val diagnosed = NetworkResilience.classifyNetworkException(context, e, host)
            val safe = SecretRedactor.sanitize(diagnosed, apiKey)
            Result.failure(
                DedicatedProviderHttpException(
                    httpCode = 0,
                    category = classifyNetworkCategory(e),
                    message = "${provider.label} মডেল তালিকা ব্যর্থ: $safe"
                )
            )
        }
    }

    suspend fun queryUsageOrCredits(
        provider: AiProviderType,
        apiKeyOverride: String? = null
    ): String = withContext(Dispatchers.IO) {
        val apiKey = NetworkResilience.cleanApiKey(apiKeyOverride ?: configuredApiKey(provider))
        if (apiKey.isBlank()) return@withContext NO_QUOTA_INFO_BN
        if (provider == AiProviderType.OPENROUTER) {
            fetchOpenRouterCredits(apiKey)?.let { return@withContext it }
        }
        NO_QUOTA_INFO_BN
    }

    private fun fetchOpenRouterCredits(apiKey: String): String? {
        return runCatching {
            val req = buildRequestBuilder(AiProviderType.OPENROUTER, "https://openrouter.ai/api/v1/key", apiKey)
                .addHeader("Accept", "application/json")
                .get()
                .build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use null
                val raw = resp.body?.string().orEmpty()
                val data = JSONObject(raw).optJSONObject("data") ?: return@use null
                val remaining = if (data.has("limit_remaining") && !data.isNull("limit_remaining")) {
                    data.optDouble("limit_remaining", Double.NaN)
                } else Double.NaN
                val usage = if (data.has("usage") && !data.isNull("usage")) {
                    data.optDouble("usage", Double.NaN)
                } else Double.NaN
                val isFreeTier = data.optBoolean("is_free_tier", false)
                val parts = buildList {
                    if (!remaining.isNaN()) add(String.format(Locale.US, "বাকি ক্রেডিট: $%.4f", remaining))
                    if (!usage.isNaN()) add(String.format(Locale.US, "ব্যবহৃত: $%.4f", usage))
                    if (isFreeTier && remaining.isNaN()) add("ফ্রি টিয়ার")
                }
                parts.joinToString(" • ").takeIf { it.isNotBlank() }
            }
        }.getOrNull()
    }

    private fun runLiveProbe(
        provider: AiProviderType,
        baseUrl: String,
        apiKey: String,
        modelId: String
    ): Result<String> {
        val payload = GroqClient.buildChatCompletionPayload(
            modelId = modelId,
            systemPrompt = "Reply ONLY with: সংযোগ সফল",
            messages = listOf(GroqChatMessage("user", "সংযোগ পরীক্ষা")),
            stream = false,
            jsonMode = false,
            maxTokens = 24
        )
        val req = buildRequestBuilder(provider, "$baseUrl/chat/completions", apiKey)
            .addHeader("Content-Type", "application/json")
            .addHeader("Accept", "application/json")
            .post(payload.toRequestBody("application/json; charset=utf-8".toMediaType()))
            .build()

        client.newCall(req).execute().use { resp ->
            val usageSummary = extractRateLimitHeaders(resp) ?: NO_QUOTA_INFO_BN
            val body = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                return Result.failure(
                    buildHttpException(provider, resp, body, apiKey, "${provider.label} পরীক্ষা ব্যর্থ ($modelId)")
                )
            }
            val content = GroqClient.extractChatCompletionContent(body)
            return if (content.isNullOrBlank()) {
                Result.failure(IllegalStateException("${provider.label} ($modelId) থেকে খালি উত্তর এসেছে।"))
            } else {
                Result.success(usageSummary)
            }
        }
    }

    suspend fun requestStructuredJson(
        provider: AiProviderType,
        modelId: String,
        systemPrompt: String,
        messages: List<GroqChatMessage>,
        apiKeyOverride: String? = null
    ): Result<Pair<String, String>> = withContext(Dispatchers.IO) {
        val baseUrl = provider.officialBaseUrl
        val apiKey = NetworkResilience.cleanApiKey(apiKeyOverride ?: configuredApiKey(provider))
        if (apiKey.isBlank()) {
            return@withContext Result.failure(
                DedicatedProviderHttpException(0, ProviderFailureCategory.AUTH_OR_KEY, null, "${provider.label} API Key সংযুক্ত নেই।")
            )
        }
        val cleanModel = modelId.trim()
        if (cleanModel.isBlank()) {
            return@withContext Result.failure(
                DedicatedProviderHttpException(0, ProviderFailureCategory.MODEL_UNSUPPORTED, null, "কোনো ${provider.label} মডেল নির্বাচিত নেই।")
            )
        }

        try {
            val jsonTry = executeCompletion(provider, baseUrl, apiKey, cleanModel, systemPrompt, messages, jsonMode = true)
            if (jsonTry.isSuccess) return@withContext jsonTry

            val ex = jsonTry.exceptionOrNull()
            val msg = ex?.message.orEmpty().lowercase()
            if ((ex as? DedicatedProviderHttpException)?.httpCode == 400 ||
                "response_format" in msg || "json" in msg
            ) {
                return@withContext executeCompletion(provider, baseUrl, apiKey, cleanModel, systemPrompt, messages, jsonMode = false)
            }
            jsonTry
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            val host = runCatching { java.net.URI(baseUrl).host }.getOrNull() ?: provider.label
            val diagnosed = NetworkResilience.classifyNetworkException(context, e, host)
            val safe = SecretRedactor.sanitize(diagnosed, apiKey)
            Result.failure(
                DedicatedProviderHttpException(0, classifyNetworkCategory(e), null, "${provider.label} সংযোগ ত্রুটি: $safe")
            )
        }
    }

    private fun executeCompletion(
        provider: AiProviderType,
        baseUrl: String,
        apiKey: String,
        modelId: String,
        systemPrompt: String,
        messages: List<GroqChatMessage>,
        jsonMode: Boolean
    ): Result<Pair<String, String>> {
        val payload = GroqClient.buildChatCompletionPayload(
            modelId = modelId,
            systemPrompt = systemPrompt,
            messages = messages,
            stream = false,
            jsonMode = jsonMode
        )
        val req = buildRequestBuilder(provider, "$baseUrl/chat/completions", apiKey)
            .addHeader("Content-Type", "application/json")
            .addHeader("Accept", "application/json")
            .post(payload.toRequestBody("application/json; charset=utf-8".toMediaType()))
            .build()

        client.newCall(req).execute().use { resp ->
            val usage = extractRateLimitHeaders(resp) ?: NO_QUOTA_INFO_BN
            val body = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                return Result.failure(
                    buildHttpException(provider, resp, body, apiKey, "${provider.label} অনুরোধ ব্যর্থ")
                )
            }
            val content = GroqClient.extractChatCompletionContent(body)
            return if (content.isNullOrBlank()) {
                Result.failure(IllegalStateException("${provider.label} থেকে ফাঁকা উত্তর এসেছে।"))
            } else {
                Result.success(content to usage)
            }
        }
    }

    suspend fun streamChatCompletion(
        provider: AiProviderType,
        modelId: String,
        systemPrompt: String,
        messages: List<GroqChatMessage>,
        apiKeyOverride: String? = null,
        onDelta: suspend (String) -> Unit
    ): Result<Pair<String, String>> = withContext(Dispatchers.IO) {
        val baseUrl = provider.officialBaseUrl
        val apiKey = NetworkResilience.cleanApiKey(apiKeyOverride ?: configuredApiKey(provider))
        if (apiKey.isBlank()) {
            return@withContext Result.failure(
                DedicatedProviderHttpException(0, ProviderFailureCategory.AUTH_OR_KEY, null, "${provider.label} API Key সংযুক্ত নেই।")
            )
        }
        val cleanModel = modelId.trim()
        if (cleanModel.isBlank()) {
            return@withContext Result.failure(
                DedicatedProviderHttpException(0, ProviderFailureCategory.MODEL_UNSUPPORTED, null, "কোনো ${provider.label} মডেল নির্বাচিত নেই।")
            )
        }

        var emittedAny = false
        try {
            val payload = GroqClient.buildChatCompletionPayload(
                modelId = cleanModel,
                systemPrompt = systemPrompt,
                messages = messages,
                stream = true,
                jsonMode = false
            )
            val req = buildRequestBuilder(provider, "$baseUrl/chat/completions", apiKey)
                .addHeader("Content-Type", "application/json")
                .addHeader("Accept", "text/event-stream")
                .post(payload.toRequestBody("application/json; charset=utf-8".toMediaType()))
                .build()

            client.newCall(req).execute().use { resp ->
                val usage = extractRateLimitHeaders(resp) ?: NO_QUOTA_INFO_BN
                if (!resp.isSuccessful) {
                    val errBody = resp.body?.string().orEmpty()
                    if (resp.code == 400 || resp.code == 404) {
                        val fallback = executeCompletion(provider, baseUrl, apiKey, cleanModel, systemPrompt, messages, jsonMode = false)
                        fallback.onSuccess { (text, _) ->
                            if (text.isNotBlank()) onDelta(text)
                        }
                        return@withContext fallback
                    }
                    return@withContext Result.failure(
                        buildHttpException(provider, resp, errBody, apiKey, "${provider.label} স্ট্রিম ব্যর্থ")
                    )
                }

                val stream = resp.body?.byteStream()
                    ?: return@withContext Result.failure(IllegalStateException("${provider.label} স্ট্রিম খালি।"))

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
                if (full.isBlank()) {
                    Result.failure(IllegalStateException("${provider.label} কোনো টেক্সট পাঠায়নি।"))
                } else {
                    Result.success(full to usage)
                }
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            val host = runCatching { java.net.URI(baseUrl).host }.getOrNull() ?: provider.label
            val diagnosed = NetworkResilience.classifyNetworkException(context, e, host)
            val safe = SecretRedactor.sanitize(diagnosed, apiKey)
            if (emittedAny) {
                Result.failure(AlreadyStreamedException(safe))
            } else {
                Result.failure(
                    DedicatedProviderHttpException(0, classifyNetworkCategory(e), null, "${provider.label} সংযোগ ত্রুটি: $safe")
                )
            }
        }
    }

    private fun buildRequestBuilder(provider: AiProviderType, url: String, apiKey: String): Request.Builder {
        val b = Request.Builder()
            .url(url)
            .addHeader("Authorization", "Bearer $apiKey")
        if (provider == AiProviderType.OPENROUTER) {
            b.addHeader("HTTP-Referer", "https://ayra-ai.app")
            b.addHeader("X-Title", "AYRA AI")
        }
        return b
    }

    private fun buildHttpException(
        provider: AiProviderType,
        resp: Response,
        rawBody: String,
        apiKey: String,
        prefix: String
    ): DedicatedProviderHttpException {
        val code = resp.code
        val retryAfter = resp.header("retry-after")?.trim()?.toLongOrNull()
        val apiMsg = runCatching {
            val root = JSONObject(rawBody)
            root.optJSONObject("error")?.optString("message").orEmpty()
                .ifBlank { root.optString("message").orEmpty() }
                .ifBlank { root.optString("error").orEmpty() }
        }.getOrDefault("")
        val clean = SecretRedactor.sanitize(apiMsg, apiKey)
        val category = when (code) {
            401, 403 -> ProviderFailureCategory.AUTH_OR_KEY
            402, 429 -> ProviderFailureCategory.QUOTA_OR_RATE_LIMIT
            400, 404, 422 -> ProviderFailureCategory.MODEL_UNSUPPORTED
            in 500..599 -> ProviderFailureCategory.SERVER_ERROR
            else -> ProviderFailureCategory.UNKNOWN
        }
        val msg = when (code) {
            400, 422 -> if (clean.isNotBlank()) "${provider.label} অনুরোধ ব্যর্থ (HTTP $code): $clean" else "${provider.label} অনুরোধ ব্যর্থ (HTTP $code)।"
            401, 403 -> "${provider.label} API Key সঠিক নয় বা অনুমতি নেই (HTTP $code)।"
            402 -> "${provider.label} ক্রেডিট/ব্যালেন্স শেষ হয়েছে (HTTP 402)।"
            404 -> "নির্বাচিত ${provider.label} মডেলটি পাওয়া যায়নি (HTTP 404)।"
            429 -> "${provider.label} ব্যবহারের সীমা পূর্ণ হয়েছে (HTTP 429)।"
            in 500..599 -> "${provider.label} সার্ভার সাময়িকভাবে ব্যস্ত আছে (HTTP $code)।"
            else -> if (clean.isNotBlank()) "$prefix (HTTP $code): $clean" else "$prefix (HTTP $code)।"
        }
        return DedicatedProviderHttpException(code, category, retryAfter, msg)
    }

    companion object {
        const val NO_QUOTA_INFO_BN = "API কোটা/ব্যালেন্স তথ্য দেয় না"

        val ZAI_OFFICIAL_GLM_MODELS = listOf(
            "glm-4.5",
            "glm-4.5-air",
            "glm-4-flash",
            "glm-4-plus"
        )

        private val EXCLUDED_KEYWORDS = listOf(
            "embedding", "tts", "whisper", "audio", "dall-e", "image", "moderation",
            "realtime", "transcribe", "rerank", "guard", "video", "sora", "cogview", "cogvideo"
        )

        fun isModelUsableForChat(modelId: String): Boolean {
            val lower = modelId.lowercase().trim()
            if (lower.isBlank()) return false
            return EXCLUDED_KEYWORDS.none { it in lower }
        }

        fun parseAndFilterChatModels(provider: AiProviderType, rawJson: String): List<String> {
            return runCatching {
                val root = JSONObject(rawJson)
                val arr = root.optJSONArray("data") ?: root.optJSONArray("models") ?: JSONArray()
                buildList {
                    for (i in 0 until arr.length()) {
                        val item = arr.optJSONObject(i) ?: continue
                        val id = item.optString("id").trim()
                            .ifBlank { item.optString("name").removePrefix("models/").trim() }
                        if (!isModelUsableForChat(id)) continue
                        if (provider == AiProviderType.OPENAI) {
                            val lower = id.lowercase()
                            if (!("gpt-" in lower || lower.startsWith("o1") || lower.startsWith("o3") || lower.startsWith("o4"))) {
                                continue
                            }
                        }
                        add(id)
                    }
                }.distinct().sortedByDescending { scoreModel(provider, it) }
            }.getOrDefault(emptyList())
        }

        fun scoreModel(provider: AiProviderType, modelId: String): Int {
            val lower = modelId.lowercase()
            var score = 100
            when (provider) {
                AiProviderType.OPENROUTER -> {
                    if ("gemini-2.5" in lower || "gpt-4o" in lower || "claude-3.5" in lower || "claude-3.7" in lower) score += 80
                    if (":free" in lower) score += 20
                    if ("llama-3.3" in lower || "qwen" in lower || "deepseek" in lower) score += 45
                }
                AiProviderType.AIMLAPI -> {
                    if ("gpt-4o" in lower || "gemini" in lower || "claude" in lower) score += 75
                    if ("llama-3.3" in lower || "deepseek" in lower) score += 45
                }
                AiProviderType.OPENAI -> {
                    if (lower == "gpt-4o-mini") score += 90
                    else if (lower == "gpt-4o") score += 85
                    else if ("gpt-4.1" in lower) score += 80
                    else if ("gpt-4" in lower) score += 60
                }
                AiProviderType.ZAI -> {
                    if ("glm-4.5-air" in lower) score += 85
                    else if ("glm-4.5" in lower) score += 80
                    else if ("glm-4-flash" in lower) score += 70
                    else if ("glm-4" in lower) score += 60
                }
                else -> Unit
            }
            if ("mini" in lower || "flash" in lower || "air" in lower) score += 10
            if ("preview" in lower || "beta" in lower) score -= 10
            return score
        }

        fun selectBestModel(provider: AiProviderType, models: List<String>, preferred: String = ""): String {
            if (models.isEmpty()) return preferred.trim()
            if (preferred.isNotBlank()) {
                models.firstOrNull { it.equals(preferred.trim(), ignoreCase = true) }?.let { return it }
            }
            return models.maxByOrNull { scoreModel(provider, it) } ?: models.first()
        }

        fun isModelToolCapable(provider: AiProviderType, modelId: String): Boolean {
            val lower = modelId.lowercase().trim()
            if (lower.isBlank() || !isModelUsableForChat(lower)) return false
            if ("gemma" in lower || lower.startsWith("o1-mini") || lower.startsWith("o1-preview")) return false
            if ("compound" in lower || "deepseek-r1-distill" in lower) return false
            return when (provider) {
                AiProviderType.GEMINI -> GeminiClient.isGeminiModelToolCapable(lower)
                AiProviderType.GROQ -> GroqClient.isGroqModelToolCapable(lower)
                else -> true
            }
        }

        fun isFreeTierModel(provider: AiProviderType, modelId: String): Boolean {
            val lower = modelId.lowercase().trim()
            return when (provider) {
                AiProviderType.OPENROUTER -> ":free" in lower
                AiProviderType.GEMINI, AiProviderType.GROQ -> true
                AiProviderType.AIMLAPI, AiProviderType.OPENAI, AiProviderType.ZAI, AiProviderType.OPTIONAL ->
                    ":free" in lower || "free" in lower
            }
        }

        fun hasFreeTierConstraintConflict(
            provider: AiProviderType,
            currentModelId: String,
            candidateModelId: String
        ): Boolean {
            if (provider != AiProviderType.OPENROUTER) return false
            return isFreeTierModel(provider, currentModelId) && !isFreeTierModel(provider, candidateModelId)
        }

        fun extractRateLimitHeaders(resp: Response): String? {
            val remReq = resp.header("x-ratelimit-remaining-requests")?.trim().orEmpty()
            val remTok = resp.header("x-ratelimit-remaining-tokens")?.trim().orEmpty()
            val resetReq = resp.header("x-ratelimit-reset-requests")?.trim().orEmpty()
            val parts = buildList {
                if (remReq.isNotBlank()) add("বাকি অনুরোধ: $remReq")
                if (remTok.isNotBlank()) add("বাকি টোকেন: $remTok")
                if (resetReq.isNotBlank()) add("রিসেট: $resetReq")
            }
            return parts.joinToString(" • ").takeIf { it.isNotBlank() }
        }

        fun classifyNetworkCategory(e: Throwable): ProviderFailureCategory {
            val msg = e.message.orEmpty().lowercase()
            return when {
                e is java.net.SocketTimeoutException || "timeout" in msg -> ProviderFailureCategory.TIMEOUT
                e is java.net.UnknownHostException || "unable to resolve host" in msg || "dns" in msg ->
                    ProviderFailureCategory.DNS_OR_NETWORK
                else -> ProviderFailureCategory.DNS_OR_NETWORK
            }
        }
    }
}
