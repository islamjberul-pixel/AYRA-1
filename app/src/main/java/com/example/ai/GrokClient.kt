package com.example.ai

import android.util.Log
import com.example.security.ApiKeyStore
import com.example.security.ApiProviderKey
import com.example.security.SecretRedactor
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import okhttp3.ConnectionPool
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

private const val TAG = "GrokClient"
private const val XAI_BASE_URL = "https://api.x.ai/v1"

sealed interface GrokStatus {
    data object Unconfigured : GrokStatus
    data object Checking : GrokStatus
    data class Connected(val activeModel: String, val availableModels: List<String>) : GrokStatus
    data class Error(val message: String) : GrokStatus
}

data class GrokChatMessage(
    val role: String,
    val content: String
)

data class GrokModelInfo(
    val id: String,
    val supportsTextGeneration: Boolean = true,
    val supportsStreaming: Boolean = true,
    val supportsJsonMode: Boolean = true,
    val supportsVision: Boolean = false
)

data class GrokConnectionResult(
    val selectedModel: String,
    val availableModels: List<String>,
    val modelInfos: List<GrokModelInfo>,
    val testedAtMs: Long,
    val latencyMs: Long
)

class GrokClient(
    private val apiKeyStore: ApiKeyStore? = null
) {

    private val client = OkHttpClient.Builder()
        .connectionPool(ConnectionPool(3, 2, TimeUnit.MINUTES))
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(35, TimeUnit.SECONDS)
        .writeTimeout(20, TimeUnit.SECONDS)
        .build()

    fun configuredApiKey(): String = apiKeyStore?.getKey(ApiProviderKey.GROK).orEmpty().trim()

    fun isConfigured(): Boolean = configuredApiKey().isNotBlank()

    suspend fun connectAndDetect(
        apiKeyOverride: String? = null,
        preferredModel: String = ""
    ): Result<GrokConnectionResult> = withContext(Dispatchers.IO) {
        val apiKey = (apiKeyOverride ?: configuredApiKey()).trim()
        if (apiKey.length < 8) {
            return@withContext Result.failure(
                IllegalStateException("সঠিক Grok API Key প্রদান করুন।")
            )
        }

        val startMs = System.currentTimeMillis()
        try {
            val listReq = Request.Builder()
                .url("$XAI_BASE_URL/models")
                .addHeader("Authorization", "Bearer $apiKey")
                .addHeader("Accept", "application/json")
                .get()
                .build()

            val modelInfos = client.newCall(listReq).execute().use { response ->
                val body = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    return@withContext Result.failure(
                        IllegalStateException(mapHttpError(response.code, body, apiKey, "Grok সংযোগ ব্যর্থ"))
                    )
                }
                parseAndFilterModelsJson(body)
            }

            if (modelInfos.isEmpty()) {
                return@withContext Result.failure(
                    IllegalStateException("এই Grok API Key-তে কোনো উপযুক্ত চ্যাট মডেল পাওয়া যায়নি।")
                )
            }

            val modelIds = modelInfos.map { it.id }
            val chosen = selectBestGrokModel(modelIds, preferredModel)
            val candidates = (listOf(chosen) + modelIds.filter { it != chosen }).take(3)

            var lastErr: Throwable? = null
            for (candidateId in candidates) {
                val probe = runLiveCompletionProbe(apiKey, candidateId)
                if (probe.isSuccess) {
                    val now = System.currentTimeMillis()
                    return@withContext Result.success(
                        GrokConnectionResult(
                            selectedModel = candidateId,
                            availableModels = modelIds,
                            modelInfos = modelInfos,
                            testedAtMs = now,
                            latencyMs = (now - startMs).coerceAtLeast(1L)
                        )
                    )
                } else {
                    lastErr = probe.exceptionOrNull()
                    val msg = lastErr?.message.orEmpty()
                    if ("API কী সঠিক নয়" in msg || "অনুমতি নেই" in msg) {
                        return@withContext Result.failure(lastErr!!)
                    }
                }
            }

            Result.failure(lastErr ?: IllegalStateException("Grok মডেল যাচাই ব্যর্থ হয়েছে।"))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val safe = SecretRedactor.sanitize(e.localizedMessage ?: "নেটওয়ার্ক ত্রুটি", apiKey)
            Log.w(TAG, "Grok connection check failed: $safe")
            Result.failure(IllegalStateException("Grok সার্ভারে সংযোগ করা যায়নি: $safe"))
        }
    }

    private fun runLiveCompletionProbe(apiKey: String, modelId: String): Result<String> {
        val payload = buildChatCompletionPayload(
            modelId = modelId,
            systemPrompt = "Reply ONLY with: সংযোগ সফল",
            messages = listOf(GrokChatMessage("user", "সংযোগ পরীক্ষা")),
            stream = false,
            jsonMode = false,
            maxTokens = 20
        )
        val request = Request.Builder()
            .url("$XAI_BASE_URL/chat/completions")
            .addHeader("Authorization", "Bearer $apiKey")
            .addHeader("Content-Type", "application/json")
            .addHeader("Accept", "application/json")
            .post(payload.toRequestBody("application/json; charset=utf-8".toMediaType()))
            .build()

        client.newCall(request).execute().use { resp ->
            val body = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                return Result.failure(
                    IllegalStateException(mapHttpError(resp.code, body, apiKey, "Grok টেস্ট ব্যর্থ ($modelId)"))
                )
            }
            val content = extractChatCompletionContent(body)
            return if (content.isNullOrBlank()) {
                Result.failure(IllegalStateException("Grok ($modelId) থেকে খালি উত্তর এসেছে।"))
            } else {
                Result.success(content)
            }
        }
    }

    suspend fun testConnectionAndFetchModels(preferredModel: String): Result<Pair<String, List<String>>> {
        return connectAndDetect(preferredModel = preferredModel).map { res ->
            res.selectedModel to res.availableModels
        }
    }

    suspend fun requestStructuredJson(
        modelId: String,
        systemPrompt: String,
        messages: List<GrokChatMessage>,
        apiKeyOverride: String? = null
    ): Result<String> = withContext(Dispatchers.IO) {
        val apiKey = (apiKeyOverride ?: configuredApiKey()).trim()
        if (apiKey.isBlank()) {
            return@withContext Result.failure(IllegalStateException("Grok API Key সংযুক্ত নেই।"))
        }
        val cleanModel = modelId.trim()
        if (cleanModel.isBlank()) {
            return@withContext Result.failure(IllegalStateException("কোনো Grok মডেল নির্বাচিত নেই।"))
        }

        try {
            val firstRes = executeCompletion(apiKey, cleanModel, systemPrompt, messages, jsonMode = true)
            if (firstRes.isSuccess) return@withContext firstRes
            val msg = firstRes.exceptionOrNull()?.message.orEmpty()
            if ("HTTP 400" in msg || "json_object" in msg.lowercase()) {
                return@withContext executeCompletion(apiKey, cleanModel, systemPrompt, messages, jsonMode = false)
            }
            firstRes
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val safe = SecretRedactor.sanitize(e.localizedMessage ?: "নেটওয়ার্ক সমস্যা", apiKey)
            Result.failure(IllegalStateException("Grok সংযোগ ত্রুটি: $safe"))
        }
    }

    private fun executeCompletion(
        apiKey: String,
        modelId: String,
        systemPrompt: String,
        messages: List<GrokChatMessage>,
        jsonMode: Boolean
    ): Result<String> {
        val payload = buildChatCompletionPayload(
            modelId = modelId,
            systemPrompt = systemPrompt,
            messages = messages,
            stream = false,
            jsonMode = jsonMode
        )
        val request = Request.Builder()
            .url("$XAI_BASE_URL/chat/completions")
            .addHeader("Authorization", "Bearer $apiKey")
            .addHeader("Content-Type", "application/json")
            .addHeader("Accept", "application/json")
            .post(payload.toRequestBody("application/json; charset=utf-8".toMediaType()))
            .build()

        client.newCall(request).execute().use { response ->
            val body = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                return Result.failure(
                    IllegalStateException(mapHttpError(response.code, body, apiKey, "Grok অনুরোধ ব্যর্থ"))
                )
            }
            val content = extractChatCompletionContent(body)
            return if (content.isNullOrBlank()) {
                Result.failure(IllegalStateException("Grok থেকে ফাঁকা উত্তর এসেছে।"))
            } else {
                Result.success(content)
            }
        }
    }

    suspend fun streamChatCompletion(
        modelId: String,
        systemPrompt: String,
        messages: List<GrokChatMessage>,
        apiKeyOverride: String? = null,
        onDelta: suspend (String) -> Unit
    ): Result<String> = withContext(Dispatchers.IO) {
        val apiKey = (apiKeyOverride ?: configuredApiKey()).trim()
        if (apiKey.isBlank()) {
            return@withContext Result.failure(IllegalStateException("Grok API Key সংযুক্ত নেই।"))
        }
        val cleanModel = modelId.trim()
        if (cleanModel.isBlank()) {
            return@withContext Result.failure(IllegalStateException("কোনো Grok মডেল নির্বাচিত নেই।"))
        }

        try {
            val payload = buildChatCompletionPayload(
                modelId = cleanModel,
                systemPrompt = systemPrompt,
                messages = messages,
                stream = true,
                jsonMode = false
            )
            val request = Request.Builder()
                .url("$XAI_BASE_URL/chat/completions")
                .addHeader("Authorization", "Bearer $apiKey")
                .addHeader("Content-Type", "application/json")
                .addHeader("Accept", "text/event-stream")
                .post(payload.toRequestBody("application/json; charset=utf-8".toMediaType()))
                .build()

            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    val body = response.body?.string().orEmpty()
                    return@withContext Result.failure(
                        IllegalStateException(mapHttpError(response.code, body, apiKey, "Grok স্ট্রিম ব্যর্থ"))
                    )
                }
                val stream = response.body?.byteStream()
                    ?: return@withContext Result.failure(IllegalStateException("Grok স্ট্রিম খালি।"))

                val acc = StringBuilder()
                stream.bufferedReader().use { reader ->
                    while (currentCoroutineContext().isActive) {
                        val line = reader.readLine() ?: break
                        if (!line.startsWith("data:")) continue
                        val delta = extractSseDeltaText(line) ?: continue
                        if (delta.isNotEmpty()) {
                            acc.append(delta)
                            onDelta(delta)
                        }
                    }
                }
                val full = acc.toString().trim()
                if (full.isBlank()) {
                    Result.failure(IllegalStateException("Grok কোনো টেক্সট পাঠায়নি।"))
                } else {
                    Result.success(full)
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val safe = SecretRedactor.sanitize(e.localizedMessage ?: "নেটওয়ার্ক সমস্যা", apiKey)
            Result.failure(IllegalStateException("Grok স্ট্রিম ত্রুটি: $safe"))
        }
    }

    private fun mapHttpError(code: Int, rawBody: String, apiKey: String, prefix: String): String {
        val detail = runCatching { JSONObject(rawBody).optString("error") }.getOrDefault("")
        val clean = SecretRedactor.sanitize(detail, apiKey)
        return when (code) {
            401, 403 -> "Grok API কী সঠিক নয় বা অনুমতি নেই (HTTP $code)।"
            404 -> "নির্বাচিত Grok মডেলটি পাওয়া যায়নি (HTTP 404)।"
            429 -> "Grok অনুরোধ সীমা পূর্ণ হয়েছে (HTTP 429)।"
            500, 502, 503, 504 -> "Grok সার্ভার সাময়িকভাবে ব্যস্ত আছে (HTTP $code)।"
            else -> if (clean.isNotBlank()) "$prefix (HTTP $code): $clean" else "$prefix (HTTP $code)।"
        }
    }

    companion object {
        private val NON_CHAT_KEYWORDS = listOf("image", "imagine", "video", "audio", "tts", "embedding")
        private val VERSION_REGEX = Regex("grok-(\\d+(?:\\.\\d+)?)", RegexOption.IGNORE_CASE)

        fun buildChatCompletionPayload(
            modelId: String,
            systemPrompt: String,
            messages: List<GrokChatMessage>,
            stream: Boolean,
            jsonMode: Boolean,
            maxTokens: Int? = null
        ): String {
            val msgArray = JSONArray().apply {
                if (systemPrompt.isNotBlank()) {
                    put(JSONObject().apply {
                        put("role", "system")
                        put("content", systemPrompt)
                    })
                }
                messages.forEach { msg ->
                    put(JSONObject().apply {
                        put("role", if (msg.role == "assistant" || msg.role == "model") "assistant" else "user")
                        put("content", msg.content)
                    })
                }
            }
            return JSONObject().apply {
                put("model", modelId)
                put("messages", msgArray)
                put("stream", stream)
                put("temperature", if (jsonMode) 0.2 else 0.7)
                if (maxTokens != null) {
                    put("max_tokens", maxTokens)
                }
                if (jsonMode) {
                    put("response_format", JSONObject().apply { put("type", "json_object") })
                }
            }.toString()
        }

        fun parseModelIdsJson(rawJson: String): List<String> =
            parseAndFilterModelsJson(rawJson).map { it.id }

        fun parseAndFilterModelsJson(rawJson: String): List<GrokModelInfo> {
            return runCatching {
                val root = JSONObject(rawJson)
                val arr = root.optJSONArray("data") ?: return emptyList()
                buildList {
                    for (i in 0 until arr.length()) {
                        val obj = arr.optJSONObject(i) ?: continue
                        val id = obj.optString("id").trim()
                        val lower = id.lowercase()
                        if (id.isBlank() || "grok" !in lower) continue
                        if (NON_CHAT_KEYWORDS.any { it in lower }) continue
                        add(
                            GrokModelInfo(
                                id = id,
                                supportsTextGeneration = true,
                                supportsStreaming = true,
                                supportsJsonMode = true,
                                supportsVision = "vision" in lower || "4" in lower || "2" in lower
                            )
                        )
                    }
                }.distinctBy { it.id }
            }.getOrDefault(emptyList())
        }

        fun selectBestGrokModel(available: List<String>, preferred: String): String {
            if (available.isEmpty()) return preferred.trim()
            if (preferred.isNotBlank() && available.any { it.equals(preferred.trim(), ignoreCase = true) }) {
                return available.first { it.equals(preferred.trim(), ignoreCase = true) }
            }
            return available.maxByOrNull { id ->
                val lower = id.lowercase()
                var score = 100
                val ver = VERSION_REGEX.find(lower)?.groupValues?.getOrNull(1)?.toFloatOrNull() ?: 1.0f
                score += (ver * 30f).toInt()
                if ("fast" in lower || "mini" in lower) score += 25
                if ("non-reasoning" in lower) score += 10
                if ("beta" in lower || "preview" in lower) score -= 5
                score
            } ?: available.first()
        }

        fun extractChatCompletionContent(rawJson: String): String? {
            return runCatching {
                val root = JSONObject(rawJson)
                val choices = root.optJSONArray("choices") ?: return null
                if (choices.length() == 0) return null
                choices.getJSONObject(0).optJSONObject("message")?.optString("content")?.trim()
            }.getOrNull()
        }

        fun extractSseDeltaText(sseLine: String): String? {
            val raw = sseLine.removePrefix("data:").trim()
            if (raw.isBlank() || raw == "[DONE]" || !raw.startsWith("{")) return null
            return runCatching {
                val root = JSONObject(raw)
                val choices = root.optJSONArray("choices") ?: return null
                if (choices.length() == 0) return null
                val delta = choices.getJSONObject(0).optJSONObject("delta") ?: return null
                if (delta.isNull("content")) null else delta.optString("content")
            }.getOrNull()
        }
    }
}
