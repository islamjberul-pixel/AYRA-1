package com.example.ai

import android.content.Context
import android.graphics.Bitmap
import android.util.Base64
import android.util.Log
import com.example.data.repository.AiProviderType
import com.example.network.NetworkResilience
import com.example.security.ApiKeyStore
import com.example.security.ApiProviderKey
import com.example.security.SecretRedactor
import com.example.security.SharedAiProvider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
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

data class OpenRouterModelInfo(
    val id: String,
    val name: String,
    val isFree: Boolean,
    val contextLength: Long = 0L,
    val supportsToolCalling: Boolean = true,
    val supportsStreaming: Boolean = true,
    val bengaliScore: Int = 50,
    val supportsBengaliDetected: Boolean = false
)

data class OpenRouterKeyStatus(
    val usageSummary: String,
    val hasPositiveBalance: Boolean,
    val isFreeTier: Boolean
)

data class DedicatedProviderConnectionResult(
    val provider: AiProviderType,
    val selectedModel: String,
    val availableModels: List<String>,
    val usageOrCredits: String,
    val testedAtMs: Long,
    val latencyMs: Long,
    val openRouterModels: List<OpenRouterModelInfo> = emptyList(),
    val openRouterKeyStatus: OpenRouterKeyStatus? = null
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
    private val context: Context? = null,
    okHttpClientOverride: OkHttpClient? = null
) {
    private val client = okHttpClientOverride ?: NetworkResilience.buildResilientOkHttpClient(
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

    fun configuredApiKeyForGroup(provider: AiProviderType, groupId: Int? = null): String {
        val shared = SharedAiProvider.fromApiProviderKey(apiKeySlotFor(provider))
        return if (groupId != null && shared != null) {
            NetworkResilience.cleanApiKey(apiKeyStore?.getGroupKey(groupId, shared))
        } else {
            configuredApiKey(provider)
        }
    }

    fun isConfigured(provider: AiProviderType): Boolean =
        configuredApiKey(provider).isNotBlank()

    fun isConfiguredForGroup(provider: AiProviderType, groupId: Int): Boolean =
        configuredApiKeyForGroup(provider, groupId).isNotBlank()

    fun configuredBackupOpenRouterKey(): String =
        NetworkResilience.cleanApiKey(apiKeyStore?.getKey(ApiProviderKey.OPENROUTER_BACKUP))

    fun isBackupOpenRouterConfigured(): Boolean =
        configuredBackupOpenRouterKey().isNotBlank()

    suspend fun connectAndDetectBackupOpenRouter(
        apiKeyOverride: String? = null,
        preferredModel: String = ""
    ): Result<DedicatedProviderConnectionResult> {
        val effectiveKey = NetworkResilience.cleanApiKey(apiKeyOverride ?: configuredBackupOpenRouterKey())
        return connectAndDetect(
            provider = AiProviderType.OPENROUTER,
            apiKeyOverride = effectiveKey,
            preferredModel = preferredModel
        )
    }

    suspend fun fetchBackupOpenRouterModelsDetailed(
        apiKeyOverride: String? = null
    ): Result<List<OpenRouterModelInfo>> {
        val effectiveKey = NetworkResilience.cleanApiKey(apiKeyOverride ?: configuredBackupOpenRouterKey())
        return fetchOpenRouterModelsDetailed(apiKeyOverride = effectiveKey)
    }

    suspend fun queryBackupOpenRouterKeyStatus(
        apiKeyOverride: String? = null
    ): OpenRouterKeyStatus? {
        val effectiveKey = NetworkResilience.cleanApiKey(apiKeyOverride ?: configuredBackupOpenRouterKey())
        if (effectiveKey.isBlank()) return null
        return fetchOpenRouterKeyStatus(effectiveKey)
    }

    suspend fun connectAndDetect(
        provider: AiProviderType,
        apiKeyOverride: String? = null,
        preferredModel: String = "",
        groupId: Int? = null
    ): Result<DedicatedProviderConnectionResult> = withContext(Dispatchers.IO) {
        val baseUrl = provider.officialBaseUrl
        if (baseUrl.isBlank()) {
            return@withContext Result.failure(
                IllegalArgumentException("${provider.label}-এর কোনো নির্দিষ্ট এন্ডপয়েন্ট নেই।")
            )
        }
        val apiKey = NetworkResilience.cleanApiKey(apiKeyOverride ?: configuredApiKeyForGroup(provider, groupId))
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
            var discoveredOpenRouterInfos: List<OpenRouterModelInfo> = emptyList()
            val discoveredModels = if (provider == AiProviderType.OPENROUTER) {
                val infoRes = fetchOpenRouterModelsDetailed(apiKey)
                val infos = infoRes.getOrElse { err ->
                    return@withContext Result.failure(err)
                }
                discoveredOpenRouterInfos = infos
                infos.map { it.id }
            } else {
                val modelsRes = fetchAvailableModels(provider, apiKey)
                modelsRes.getOrElse { err ->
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
            }

            if (discoveredModels.isEmpty()) {
                return@withContext Result.failure(
                    IllegalStateException("${provider.label}-এ ব্যবহারযোগ্য কোনো চ্যাট মডেল পাওয়া যায়নি।")
                )
            }

            val openRouterStatus = if (provider == AiProviderType.OPENROUTER) {
                fetchOpenRouterKeyStatus(apiKey)
            } else null

            val preferredClean = preferredModel.trim()
            val candidatePool = if (provider == AiProviderType.OPENROUTER &&
                preferredClean.isBlank() &&
                openRouterStatus?.hasPositiveBalance != true
            ) {
                val freeIds = discoveredModels.filter { isFreeTierModel(AiProviderType.OPENROUTER, it) }
                if (freeIds.isNotEmpty()) freeIds else discoveredModels
            } else {
                discoveredModels
            }
            val primaryChoice = selectBestModel(provider, candidatePool, preferredClean)
            val probeCandidates = (listOf(primaryChoice) + candidatePool.filter { it != primaryChoice }).take(4)

            var lastErr: Throwable? = null
            var latestUsage = NO_QUOTA_INFO_BN
            for (candidateId in probeCandidates) {
                val probe = runLiveProbe(provider, baseUrl, apiKey, candidateId)
                if (probe.isSuccess) {
                    latestUsage = probe.getOrNull().orEmpty().ifBlank { NO_QUOTA_INFO_BN }
                    if (provider == AiProviderType.OPENROUTER) {
                        openRouterStatus?.usageSummary?.takeIf { it.isNotBlank() }?.let { creditText ->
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
                            latencyMs = (now - startMs).coerceAtLeast(1L),
                            openRouterModels = discoveredOpenRouterInfos,
                            openRouterKeyStatus = openRouterStatus
                        )
                    )
                } else {
                    lastErr = probe.exceptionOrNull()
                    val cat = (lastErr as? DedicatedProviderHttpException)?.category
                    if (cat == ProviderFailureCategory.AUTH_OR_KEY) {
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

    suspend fun fetchOpenRouterModelsDetailed(
        apiKeyOverride: String? = null
    ): Result<List<OpenRouterModelInfo>> = withContext(Dispatchers.IO) {
        val provider = AiProviderType.OPENROUTER
        val baseUrl = provider.officialBaseUrl
        val apiKey = NetworkResilience.cleanApiKey(apiKeyOverride ?: configuredApiKey(provider))
        if (apiKey.isBlank()) {
            return@withContext Result.failure(IllegalStateException("OpenRouter API Key সংযুক্ত নেই।"))
        }
        try {
            val req = buildRequestBuilder(provider, "$baseUrl/models", apiKey)
                .addHeader("Accept", "application/json")
                .get()
                .build()

            client.newCall(req).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    return@withContext Result.failure(
                        buildHttpException(provider, resp, body, apiKey, "OpenRouter মডেল তালিকা ব্যর্থ")
                    )
                }
                Result.success(parseOpenRouterModelInfos(body))
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            val host = runCatching { java.net.URI(baseUrl).host }.getOrNull() ?: "openrouter.ai"
            val diagnosed = NetworkResilience.classifyNetworkException(context, e, host)
            val safe = SecretRedactor.sanitize(diagnosed, apiKey)
            Result.failure(
                DedicatedProviderHttpException(
                    httpCode = 0,
                    category = classifyNetworkCategory(e),
                    message = "OpenRouter মডেল তালিকা ব্যর্থ: $safe"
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
            fetchOpenRouterKeyStatus(apiKey)?.usageSummary?.let { return@withContext it }
        }
        NO_QUOTA_INFO_BN
    }

    suspend fun queryOpenRouterKeyStatus(apiKeyOverride: String? = null): OpenRouterKeyStatus? =
        withContext(Dispatchers.IO) {
            val apiKey = NetworkResilience.cleanApiKey(apiKeyOverride ?: configuredApiKey(AiProviderType.OPENROUTER))
            if (apiKey.isBlank()) return@withContext null
            fetchOpenRouterKeyStatus(apiKey)
        }

    private fun fetchOpenRouterCredits(apiKey: String): String? =
        fetchOpenRouterKeyStatus(apiKey)?.usageSummary

    private fun fetchOpenRouterKeyStatus(apiKey: String): OpenRouterKeyStatus? {
        return runCatching {
            val req = buildRequestBuilder(AiProviderType.OPENROUTER, "https://openrouter.ai/api/v1/key", apiKey)
                .addHeader("Accept", "application/json")
                .get()
                .build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use null
                val raw = resp.body?.string().orEmpty()
                parseOpenRouterKeyStatusJson(raw)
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

    private suspend fun executeCompletion(
        provider: AiProviderType,
        baseUrl: String,
        apiKey: String,
        modelId: String,
        systemPrompt: String,
        messages: List<GroqChatMessage>,
        jsonMode: Boolean,
        bitmap: Bitmap? = null
    ): Result<Pair<String, String>> {
        val payload = if (bitmap != null) {
            buildVisionChatCompletionPayload(
                modelId = modelId,
                systemPrompt = systemPrompt,
                messages = messages,
                bitmap = bitmap,
                stream = false,
                jsonMode = jsonMode
            )
        } else {
            GroqClient.buildChatCompletionPayload(
                modelId = modelId,
                systemPrompt = systemPrompt,
                messages = messages,
                stream = false,
                jsonMode = jsonMode
            )
        }
        val req = buildRequestBuilder(provider, "$baseUrl/chat/completions", apiKey)
            .addHeader("Content-Type", "application/json")
            .addHeader("Accept", "application/json")
            .post(payload.toRequestBody("application/json; charset=utf-8".toMediaType()))
            .build()

        return NetworkResilience.executeCancellableCall(client, req) { resp ->
            val usage = extractRateLimitHeaders(resp) ?: NO_QUOTA_INFO_BN
            val body = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                Result.failure(
                    buildHttpException(provider, resp, body, apiKey, "${provider.label} অনুরোধ ব্যর্থ")
                )
            } else {
                val content = GroqClient.extractChatCompletionContent(body)
                if (content.isNullOrBlank()) {
                    Result.failure(IllegalStateException("${provider.label} থেকে ফাঁকা উত্তর এসেছে।"))
                } else {
                    Result.success(content to usage)
                }
            }
        }
    }

    suspend fun streamChatCompletion(
        provider: AiProviderType,
        modelId: String,
        systemPrompt: String,
        messages: List<GroqChatMessage>,
        apiKeyOverride: String? = null,
        bitmap: Bitmap? = null,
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
            val payload = if (bitmap != null) {
                buildVisionChatCompletionPayload(
                    modelId = cleanModel,
                    systemPrompt = systemPrompt,
                    messages = messages,
                    bitmap = bitmap,
                    stream = true,
                    jsonMode = false
                )
            } else {
                GroqClient.buildChatCompletionPayload(
                    modelId = cleanModel,
                    systemPrompt = systemPrompt,
                    messages = messages,
                    stream = true,
                    jsonMode = false
                )
            }
            val req = buildRequestBuilder(provider, "$baseUrl/chat/completions", apiKey)
                .addHeader("Content-Type", "application/json")
                .addHeader("Accept", "text/event-stream")
                .post(payload.toRequestBody("application/json; charset=utf-8".toMediaType()))
                .build()

            NetworkResilience.executeCancellableCall(client, req) { resp ->
                val usage = extractRateLimitHeaders(resp) ?: NO_QUOTA_INFO_BN
                if (!resp.isSuccessful) {
                    val errBody = resp.body?.string().orEmpty()
                    if (resp.code == 400 || resp.code == 404) {
                        val fallback = executeCompletion(provider, baseUrl, apiKey, cleanModel, systemPrompt, messages, jsonMode = false, bitmap = bitmap)
                        fallback.onSuccess { (text, _) ->
                            if (text.isNotBlank()) onDelta(text)
                        }
                        return@executeCancellableCall fallback
                    }
                    return@executeCancellableCall Result.failure(
                        buildHttpException(provider, resp, errBody, apiKey, "${provider.label} স্ট্রিম ব্যর্থ")
                    )
                }

                val stream = resp.body?.byteStream()
                    ?: return@executeCancellableCall Result.failure(IllegalStateException("${provider.label} স্ট্রিম খালি।"))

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

        fun buildVisionChatCompletionPayload(
            modelId: String,
            systemPrompt: String,
            messages: List<GroqChatMessage>,
            bitmap: Bitmap,
            stream: Boolean,
            jsonMode: Boolean,
            maxTokens: Int = 1400
        ): String {
            val jpegBase64 = ByteArrayOutputStream().use { out ->
                bitmap.compress(Bitmap.CompressFormat.JPEG, 82, out)
                Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
            }
            val msgArray = JSONArray().apply {
                if (systemPrompt.isNotBlank()) {
                    put(JSONObject().apply {
                        put("role", "system")
                        put("content", systemPrompt)
                    })
                }
                val lastUserIdx = messages.indexOfLast { it.role != "assistant" && it.role != "model" }
                messages.forEachIndexed { idx, msg ->
                    val role = if (msg.role == "assistant" || msg.role == "model") "assistant" else "user"
                    if (idx == lastUserIdx) {
                        put(JSONObject().apply {
                            put("role", role)
                            put("content", JSONArray().apply {
                                put(JSONObject().apply {
                                    put("type", "text")
                                    put("text", msg.content)
                                })
                                put(JSONObject().apply {
                                    put("type", "image_url")
                                    put("image_url", JSONObject().apply {
                                        put("url", "data:image/jpeg;base64,$jpegBase64")
                                    })
                                })
                            })
                        })
                    } else {
                        put(JSONObject().apply {
                            put("role", role)
                            put("content", msg.content)
                        })
                    }
                }
            }
            return JSONObject().apply {
                put("model", modelId)
                put("messages", msgArray)
                put("stream", stream)
                put("temperature", if (jsonMode) 0.2 else 0.5)
                put("max_tokens", maxTokens)
            }.toString()
        }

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

        fun parseOpenRouterModelInfos(rawJson: String): List<OpenRouterModelInfo> {
            return runCatching {
                val root = JSONObject(rawJson)
                val arr = root.optJSONArray("data") ?: JSONArray()
                buildList {
                    for (i in 0 until arr.length()) {
                        val item = arr.optJSONObject(i) ?: continue
                        val id = item.optString("id").trim()
                        if (!isModelUsableForChat(id)) continue
                        val name = item.optString("name").trim().ifBlank { id }
                        val pricing = item.optJSONObject("pricing")
                        val promptPrice = pricing?.optString("prompt")?.trim()?.toDoubleOrNull()
                        val completionPrice = pricing?.optString("completion")?.trim()?.toDoubleOrNull()
                        val isFree = ":free" in id.lowercase() ||
                            (promptPrice != null && promptPrice == 0.0 && (completionPrice == null || completionPrice == 0.0))
                        val contextLen = item.optLong("context_length", 0L).coerceAtLeast(0L)
                        val paramsArr = item.optJSONArray("supported_parameters")
                        val supportsTools = if (paramsArr != null && paramsArr.length() > 0) {
                            (0 until paramsArr.length()).any { idx ->
                                val p = paramsArr.optString(idx).lowercase()
                                p == "tools" || p == "tool_choice"
                            }
                        } else {
                            isModelToolCapable(AiProviderType.OPENROUTER, id)
                        }
                        val description = item.optString("description", "")
                        val archModality = item.optJSONObject("architecture")?.optString("modality").orEmpty()
                        val bengaliReliable = detectReliableBengaliSupport(id, name, description, archModality)
                        add(
                            OpenRouterModelInfo(
                                id = id,
                                name = name,
                                isFree = isFree,
                                contextLength = contextLen,
                                supportsToolCalling = supportsTools,
                                supportsStreaming = true,
                                bengaliScore = computeOpenRouterBengaliScore(id),
                                supportsBengaliDetected = bengaliReliable
                            )
                        )
                    }
                }.distinctBy { it.id }
                    .sortedByDescending { scoreModel(AiProviderType.OPENROUTER, it.id) + it.bengaliScore }
            }.getOrDefault(emptyList())
        }

        fun parseOpenRouterKeyStatusJson(raw: String): OpenRouterKeyStatus? {
            return runCatching {
                val data = JSONObject(raw).optJSONObject("data") ?: return@runCatching null
                val remaining = if (data.has("limit_remaining") && !data.isNull("limit_remaining")) {
                    data.optDouble("limit_remaining", Double.NaN)
                } else Double.NaN
                val usage = if (data.has("usage") && !data.isNull("usage")) {
                    data.optDouble("usage", Double.NaN)
                } else Double.NaN
                val isFreeTier = data.optBoolean("is_free_tier", false)
                val hasPositiveBalance = !remaining.isNaN() && remaining > 0.0001
                val parts = buildList {
                    if (!remaining.isNaN()) add(String.format(Locale.US, "বাকি ক্রেডিট: $%.4f", remaining))
                    if (!usage.isNaN()) add(String.format(Locale.US, "ব্যবহৃত: $%.4f", usage))
                    if (isFreeTier && !hasPositiveBalance) add("ফ্রি টিয়ার")
                }
                val summary = parts.joinToString(" • ").ifBlank {
                    if (isFreeTier) "ফ্রি টিয়ার" else NO_QUOTA_INFO_BN
                }
                OpenRouterKeyStatus(
                    usageSummary = summary,
                    hasPositiveBalance = hasPositiveBalance,
                    isFreeTier = isFreeTier
                )
            }.getOrNull()
        }

        private fun detectReliableBengaliSupport(
            modelId: String,
            name: String,
            description: String,
            @Suppress("UNUSED_PARAMETER") modality: String
        ): Boolean {
            val haystack = "$modelId $name $description".lowercase()
            return "bengali" in haystack ||
                "bangla" in haystack ||
                "multilingual" in haystack ||
                "indic" in haystack ||
                "gemini-2." in haystack ||
                "claude-3" in haystack ||
                "claude-sonnet-4" in haystack ||
                "gpt-4o" in haystack ||
                "qwen-2.5" in haystack ||
                "qwen2.5" in haystack ||
                "qwen3" in haystack
        }

        private fun computeOpenRouterBengaliScore(modelId: String): Int {
            val lower = modelId.lowercase()
            var score = 50
            if ("gemini-2.5" in lower || "gemini-2.0" in lower) score += 45
            else if ("claude-3.5" in lower || "claude-3.7" in lower || "claude-sonnet-4" in lower) score += 42
            else if ("gpt-4o" in lower || "gpt-4.1" in lower) score += 40
            else if ("qwen" in lower || "llama-3.3" in lower || "llama-4" in lower) score += 32
            else if ("deepseek" in lower || "mistral" in lower || "gemma-3" in lower) score += 26
            if (":free" in lower) score += 12
            return score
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
            candidateModelId: String,
            paidSwitchApproved: Boolean = false,
            hasPositiveBalance: Boolean = false
        ): Boolean {
            if (provider != AiProviderType.OPENROUTER) return false
            val targetIsPaid = !isFreeTierModel(provider, candidateModelId)
            if (!targetIsPaid) return false
            if (!paidSwitchApproved || !hasPositiveBalance) {
                // Block any unpaid / unapproved switch to a paid OpenRouter model
                if (isFreeTierModel(provider, currentModelId) || currentModelId.isBlank() || !paidSwitchApproved) {
                    return true
                }
            }
            return false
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
