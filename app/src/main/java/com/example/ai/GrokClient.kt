package com.example.ai

import android.util.Log
import com.example.BuildConfig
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

class GrokClient {

    private val client = OkHttpClient.Builder()
        .connectionPool(ConnectionPool(4, 3, TimeUnit.MINUTES))
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(35, TimeUnit.SECONDS)
        .writeTimeout(20, TimeUnit.SECONDS)
        .build()

    fun configuredApiKey(): String {
        val raw = runCatching { BuildConfig.GROK_API_KEY }.getOrDefault("").trim()
        return if (raw.isBlank() || raw == "GROK_API_KEY_DEFAULT_VALUE") "" else raw
    }

    fun isConfigured(): Boolean = configuredApiKey().isNotBlank()

    suspend fun testConnectionAndFetchModels(preferredModel: String): Result<Pair<String, List<String>>> =
        withContext(Dispatchers.IO) {
            val apiKey = configuredApiKey()
            if (apiKey.isBlank()) {
                return@withContext Result.failure(
                    IllegalStateException("GROK_API_KEY সেট করা নেই। AI Studio Secrets প্যানেলে GROK_API_KEY যোগ করুন।")
                )
            }

            try {
                val request = Request.Builder()
                    .url("$XAI_BASE_URL/models")
                    .addHeader("Authorization", "Bearer $apiKey")
                    .addHeader("Accept", "application/json")
                    .get()
                    .build()

                client.newCall(request).execute().use { response ->
                    val body = response.body?.string().orEmpty()
                    if (!response.isSuccessful) {
                        return@withContext Result.failure(
                            IllegalStateException(mapHttpError(response.code, "Grok সংযোগ ব্যর্থ"))
                        )
                    }
                    val models = parseModelIdsJson(body)
                    val chosen = selectBestGrokModel(models, preferredModel)
                    Result.success(chosen to models)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Grok connection check failed", e)
                Result.failure(
                    IllegalStateException("Grok সার্ভারে সংযোগ করা যায়নি: ${e.localizedMessage ?: "নেটওয়ার্ক ত্রুটি"}")
                )
            }
        }

    suspend fun requestStructuredJson(
        modelId: String,
        systemPrompt: String,
        messages: List<GrokChatMessage>
    ): Result<String> = withContext(Dispatchers.IO) {
        val apiKey = configuredApiKey()
        if (apiKey.isBlank()) {
            return@withContext Result.failure(IllegalStateException("GROK_API_KEY সেট করা নেই।"))
        }

        try {
            val payload = buildChatCompletionPayload(
                modelId = modelId.ifBlank { "grok-3-mini" },
                systemPrompt = systemPrompt,
                messages = messages,
                stream = false,
                jsonMode = true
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
                    return@withContext Result.failure(
                        IllegalStateException(mapHttpError(response.code, "Grok অনুরোধ ব্যর্থ"))
                    )
                }
                val content = extractChatCompletionContent(body)
                if (content.isNullOrBlank()) {
                    Result.failure(IllegalStateException("Grok থেকে ফাঁকা উত্তর এসেছে।"))
                } else {
                    Result.success(content)
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(IllegalStateException("Grok সংযোগ ত্রুটি: ${e.localizedMessage ?: "নেটওয়ার্ক সমস্যা"}"))
        }
    }

    suspend fun streamChatCompletion(
        modelId: String,
        systemPrompt: String,
        messages: List<GrokChatMessage>,
        onDelta: suspend (String) -> Unit
    ): Result<String> = withContext(Dispatchers.IO) {
        val apiKey = configuredApiKey()
        if (apiKey.isBlank()) {
            return@withContext Result.failure(IllegalStateException("GROK_API_KEY সেট করা নেই।"))
        }

        try {
            val payload = buildChatCompletionPayload(
                modelId = modelId.ifBlank { "grok-3-mini" },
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
                    return@withContext Result.failure(
                        IllegalStateException(mapHttpError(response.code, "Grok স্ট্রিম ব্যর্থ"))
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
            Result.failure(IllegalStateException("Grok স্ট্রিম ত্রুটি: ${e.localizedMessage ?: "নেটওয়ার্ক সমস্যা"}"))
        }
    }

    private fun mapHttpError(code: Int, prefix: String): String {
        return when (code) {
            401, 403 -> "Grok API কী সঠিক নয় বা অনুমতি নেই (HTTP $code)।"
            404 -> "নির্বাচিত Grok মডেলটি পাওয়া যায়নি (HTTP 404)।"
            429 -> "Grok অনুরোধ সীমা পূর্ণ হয়েছে (HTTP 429)।"
            else -> "$prefix (HTTP $code)।"
        }
    }

    companion object {
        fun buildChatCompletionPayload(
            modelId: String,
            systemPrompt: String,
            messages: List<GrokChatMessage>,
            stream: Boolean,
            jsonMode: Boolean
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
                if (jsonMode) {
                    put("response_format", JSONObject().apply { put("type", "json_object") })
                }
            }.toString()
        }

        fun parseModelIdsJson(rawJson: String): List<String> {
            return runCatching {
                val root = JSONObject(rawJson)
                val arr = root.optJSONArray("data") ?: return emptyList()
                buildList {
                    for (i in 0 until arr.length()) {
                        val id = arr.optJSONObject(i)?.optString("id")?.trim().orEmpty()
                        if (id.isNotBlank() && "grok" in id.lowercase()) add(id)
                    }
                }.distinct()
            }.getOrDefault(emptyList())
        }

        fun selectBestGrokModel(available: List<String>, preferred: String): String {
            if (available.isEmpty()) return preferred.ifBlank { "grok-3-mini" }
            if (preferred.isNotBlank() && available.any { it.equals(preferred, ignoreCase = true) }) {
                return available.first { it.equals(preferred, ignoreCase = true) }
            }
            val priority = listOf("grok-3-mini", "grok-3-fast", "grok-3")
            for (p in priority) {
                available.firstOrNull { it.equals(p, ignoreCase = true) }?.let { return it }
            }
            return available.first()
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
