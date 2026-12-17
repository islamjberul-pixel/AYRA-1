package com.example.ai

import android.content.Context
import android.util.Log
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
import okhttp3.MultipartBody
import okhttp3.Request
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

private const val TAG = "GroqClient"
const val GROQ_API_BASE_URL = "https://api.groq.com/openai/v1"

data class GroqChatMessage(
    val role: String,
    val content: String
)

data class GroqModelInfo(
    val id: String,
    val ownedBy: String = "",
    val contextWindow: Int = 0,
    val supportsTextGeneration: Boolean = true,
    val supportsStreaming: Boolean = true,
    val supportsJsonMode: Boolean = true,
    val supportsVision: Boolean = false,
    val supportsToolCalling: Boolean = true,
    val isFreeTier: Boolean = true
)

data class GroqConnectionResult(
    val selectedModel: String,
    val availableModels: List<String>,
    val modelInfos: List<GroqModelInfo>,
    val testedAtMs: Long,
    val latencyMs: Long
)

/**
 * Dedicated Official Groq Cloud client (https://api.groq.com/openai/v1).
 * Uses Bearer token authentication with console.groq.com keys, auto-discovers active chat models,
 * and validates with a real /chat/completions probe. Completely separate from xAI Grok.
 */
class GroqClient(
    private val apiKeyStore: ApiKeyStore? = null,
    private val context: Context? = null
) {
    private val client = NetworkResilience.buildResilientOkHttpClient(
        connectTimeoutSec = 15L,
        readTimeoutSec = 40L,
        writeTimeoutSec = 20L
    )

    @Volatile
    var lastUsageInfo: String = "API কোটা/ব্যালেন্স তথ্য দেয় না"
        private set

    fun configuredApiKey(): String =
        NetworkResilience.cleanApiKey(apiKeyStore?.getKey(ApiProviderKey.GROQ))

    fun configuredApiKeyForGroup(groupId: Int? = null): String =
        if (groupId != null) {
            NetworkResilience.cleanApiKey(apiKeyStore?.getGroupKey(groupId, SharedAiProvider.GROQ))
        } else {
            configuredApiKey()
        }

    fun isConfigured(): Boolean = configuredApiKey().isNotBlank()

    fun isConfiguredForGroup(groupId: Int): Boolean = configuredApiKeyForGroup(groupId).isNotBlank()

    private fun captureRateLimitHeaders(resp: okhttp3.Response) {
        val remReq = resp.header("x-ratelimit-remaining-requests")?.trim().orEmpty()
        val remTok = resp.header("x-ratelimit-remaining-tokens")?.trim().orEmpty()
        val resetReq = resp.header("x-ratelimit-reset-requests")?.trim().orEmpty()
        val parts = buildList {
            if (remReq.isNotBlank()) add("বাকি অনুরোধ: $remReq")
            if (remTok.isNotBlank()) add("বাকি টোকেন: $remTok")
            if (resetReq.isNotBlank()) add("রিসেট: $resetReq")
        }
        if (parts.isNotEmpty()) {
            lastUsageInfo = parts.joinToString(" • ")
        }
    }

    suspend fun connectAndDetect(
        apiKeyOverride: String? = null,
        preferredModel: String = "",
        groupId: Int? = null
    ): Result<GroqConnectionResult> = withContext(Dispatchers.IO) {
        val apiKey = NetworkResilience.cleanApiKey(apiKeyOverride ?: configuredApiKeyForGroup(groupId))
        if (apiKey.length < 8) {
            return@withContext Result.failure(
                IllegalArgumentException("সঠিক Groq API Key প্রদান করুন (console.groq.com)।")
            )
        }

        val netDiag = NetworkResilience.inspectConnectivity(context)
        if (!netDiag.canAttemptNetwork) {
            return@withContext Result.failure(IllegalStateException(netDiag.summaryBn))
        }

        val startMs = System.currentTimeMillis()
        try {
            val modelsRes = fetchAvailableModels(apiKey, groupId)
            val modelInfos = modelsRes.getOrElse { return@withContext Result.failure(it) }
            if (modelInfos.isEmpty()) {
                return@withContext Result.failure(
                    IllegalStateException("এই Groq API Key-তে কোনো উপযুক্ত চ্যাট মডেল পাওয়া যায়নি।")
                )
            }

            val modelIds = modelInfos.map { it.id }
            val chosen = selectBestGroqModel(modelIds, preferredModel)
            val candidates = (listOf(chosen) + modelIds.filter { it != chosen }).take(4)

            var lastErr: Throwable? = null
            for (candidateId in candidates) {
                val probe = runLiveCompletionProbe(apiKey, candidateId)
                if (probe.isSuccess) {
                    val now = System.currentTimeMillis()
                    return@withContext Result.success(
                        GroqConnectionResult(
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
                    if ("API Key সঠিক নয়" in msg || "অনুমতি নেই" in msg) {
                        return@withContext Result.failure(lastErr!!)
                    }
                }
            }

            Result.failure(lastErr ?: IllegalStateException("Groq মডেল যাচাই পরীক্ষা ব্যর্থ হয়েছে।"))
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            val diagnosed = NetworkResilience.classifyNetworkException(
                context = context,
                e = e,
                hostLabel = "api.groq.com"
            )
            val safe = SecretRedactor.sanitize(diagnosed, apiKey)
            Log.w(TAG, "Groq connectAndDetect failed: $safe")
            Result.failure(IllegalStateException("Groq সার্ভারে সংযোগ করা যায়নি: $safe"))
        }
    }

    suspend fun fetchAvailableModels(
        apiKeyOverride: String? = null,
        groupId: Int? = null
    ): Result<List<GroqModelInfo>> =
        withContext(Dispatchers.IO) {
            val apiKey = NetworkResilience.cleanApiKey(apiKeyOverride ?: configuredApiKeyForGroup(groupId))
            if (apiKey.isBlank()) {
                return@withContext Result.failure(IllegalStateException("Groq API Key সংযুক্ত নেই।"))
            }

            val req = Request.Builder()
                .url("$GROQ_API_BASE_URL/models")
                .addHeader("Authorization", "Bearer $apiKey")
                .addHeader("Accept", "application/json")
                .get()
                .build()

            client.newCall(req).execute().use { resp ->
                captureRateLimitHeaders(resp)
                val body = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    return@withContext Result.failure(
                        IllegalStateException(mapHttpError(resp.code, body, apiKey, "Groq মডেল তালিকা লোড ব্যর্থ"))
                    )
                }
                Result.success(parseAndFilterModelsJson(body))
            }
        }

    private fun runLiveCompletionProbe(apiKey: String, modelId: String): Result<String> {
        val payload = buildChatCompletionPayload(
            modelId = modelId,
            systemPrompt = "Reply ONLY with: সংযোগ সফল",
            messages = listOf(GroqChatMessage("user", "সংযোগ পরীক্ষা")),
            stream = false,
            jsonMode = false,
            maxTokens = 24
        )
        val req = Request.Builder()
            .url("$GROQ_API_BASE_URL/chat/completions")
            .addHeader("Authorization", "Bearer $apiKey")
            .addHeader("Content-Type", "application/json")
            .addHeader("Accept", "application/json")
            .post(payload.toRequestBody("application/json; charset=utf-8".toMediaType()))
            .build()

        client.newCall(req).execute().use { resp ->
            captureRateLimitHeaders(resp)
            val body = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                return Result.failure(
                    IllegalStateException(mapHttpError(resp.code, body, apiKey, "Groq পরীক্ষা ব্যর্থ ($modelId)"))
                )
            }
            val content = extractChatCompletionContent(body)
            return if (content.isNullOrBlank()) {
                Result.failure(IllegalStateException("Groq ($modelId) থেকে খালি উত্তর এসেছে।"))
            } else {
                Result.success(content)
            }
        }
    }

    suspend fun requestStructuredJson(
        modelId: String,
        systemPrompt: String,
        messages: List<GroqChatMessage>,
        apiKeyOverride: String? = null
    ): Result<String> = withContext(Dispatchers.IO) {
        val apiKey = NetworkResilience.cleanApiKey(apiKeyOverride ?: configuredApiKey())
        if (apiKey.isBlank()) {
            return@withContext Result.failure(IllegalStateException("Groq API Key সংযুক্ত নেই।"))
        }
        val cleanModel = modelId.trim()
        if (cleanModel.isBlank()) {
            return@withContext Result.failure(IllegalStateException("কোনো Groq মডেল নির্বাচিত নেই।"))
        }

        try {
            val firstRes = executeCompletion(apiKey, cleanModel, systemPrompt, messages, jsonMode = true)
            if (firstRes.isSuccess) return@withContext firstRes
            val msg = firstRes.exceptionOrNull()?.message.orEmpty().lowercase()
            if ("http 400" in msg || "json" in msg || "response_format" in msg) {
                return@withContext executeCompletion(apiKey, cleanModel, systemPrompt, messages, jsonMode = false)
            }
            firstRes
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            val diagnosed = NetworkResilience.classifyNetworkException(context, e, "api.groq.com")
            val safe = SecretRedactor.sanitize(diagnosed, apiKey)
            Result.failure(IllegalStateException("Groq সংযোগ ত্রুটি: $safe"))
        }
    }

    private fun executeCompletion(
        apiKey: String,
        modelId: String,
        systemPrompt: String,
        messages: List<GroqChatMessage>,
        jsonMode: Boolean
    ): Result<String> {
        val payload = buildChatCompletionPayload(
            modelId = modelId,
            systemPrompt = systemPrompt,
            messages = messages,
            stream = false,
            jsonMode = jsonMode
        )
        val req = Request.Builder()
            .url("$GROQ_API_BASE_URL/chat/completions")
            .addHeader("Authorization", "Bearer $apiKey")
            .addHeader("Content-Type", "application/json")
            .addHeader("Accept", "application/json")
            .post(payload.toRequestBody("application/json; charset=utf-8".toMediaType()))
            .build()

        client.newCall(req).execute().use { resp ->
            captureRateLimitHeaders(resp)
            val body = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                return Result.failure(
                    IllegalStateException(mapHttpError(resp.code, body, apiKey, "Groq অনুরোধ ব্যর্থ"))
                )
            }
            val content = extractChatCompletionContent(body)
            return if (content.isNullOrBlank()) {
                Result.failure(IllegalStateException("Groq থেকে ফাঁকা উত্তর এসেছে।"))
            } else {
                Result.success(content)
            }
        }
    }

    suspend fun streamChatCompletion(
        modelId: String,
        systemPrompt: String,
        messages: List<GroqChatMessage>,
        apiKeyOverride: String? = null,
        onDelta: suspend (String) -> Unit
    ): Result<String> = withContext(Dispatchers.IO) {
        val apiKey = NetworkResilience.cleanApiKey(apiKeyOverride ?: configuredApiKey())
        if (apiKey.isBlank()) {
            return@withContext Result.failure(IllegalStateException("Groq API Key সংযুক্ত নেই।"))
        }
        val cleanModel = modelId.trim()
        if (cleanModel.isBlank()) {
            return@withContext Result.failure(IllegalStateException("কোনো Groq মডেল নির্বাচিত নেই।"))
        }

        var emittedAny = false
        try {
            val payload = buildChatCompletionPayload(
                modelId = cleanModel,
                systemPrompt = systemPrompt,
                messages = messages,
                stream = true,
                jsonMode = false
            )
            val req = Request.Builder()
                .url("$GROQ_API_BASE_URL/chat/completions")
                .addHeader("Authorization", "Bearer $apiKey")
                .addHeader("Content-Type", "application/json")
                .addHeader("Accept", "text/event-stream")
                .post(payload.toRequestBody("application/json; charset=utf-8".toMediaType()))
                .build()

            NetworkResilience.executeCancellableCall(client, req) { resp ->
                captureRateLimitHeaders(resp)
                if (!resp.isSuccessful) {
                    val body = resp.body?.string().orEmpty()
                    return@executeCancellableCall Result.failure(
                        IllegalStateException(mapHttpError(resp.code, body, apiKey, "Groq স্ট্রিম ব্যর্থ"))
                    )
                }
                val stream = resp.body?.byteStream()
                    ?: return@executeCancellableCall Result.failure(IllegalStateException("Groq স্ট্রিম খালি।"))

                val acc = StringBuilder()
                stream.bufferedReader().use { reader ->
                    while (currentCoroutineContext().isActive) {
                        val line = reader.readLine() ?: break
                        if (!line.startsWith("data:")) continue
                        val delta = extractSseDeltaText(line) ?: continue
                        if (delta.isNotEmpty()) {
                            emittedAny = true
                            acc.append(delta)
                            onDelta(delta)
                        }
                    }
                }
                val full = acc.toString().trim()
                if (full.isBlank()) {
                    Result.failure(IllegalStateException("Groq কোনো টেক্সট পাঠায়নি।"))
                } else {
                    Result.success(full)
                }
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            val diagnosed = NetworkResilience.classifyNetworkException(context, e, "api.groq.com")
            val safe = SecretRedactor.sanitize(diagnosed, apiKey)
            if (emittedAny) {
                Result.failure(AlreadyStreamedException(safe))
            } else {
                Result.failure(IllegalStateException("Groq সংযোগ ত্রুটি: $safe"))
            }
        }
    }

    suspend fun transcribeAudioWav(
        audioFile: File,
        languageHint: String? = null,
        apiKeyOverride: String? = null
    ): Result<String> = withContext(Dispatchers.IO) {
        val apiKey = NetworkResilience.cleanApiKey(apiKeyOverride ?: configuredApiKey())
        if (apiKey.isBlank()) {
            return@withContext Result.failure(IllegalStateException("ভয়েস মেসেজ ট্রান্সক্রিপশনের জন্য Groq API Key প্রয়োজন।"))
        }
        if (!audioFile.exists() || audioFile.length() <= 44L) {
            return@withContext Result.failure(IllegalArgumentException("অডিও ফাইল খালি বা পাওয়া যায়নি।"))
        }
        val whisperModels = listOf("whisper-large-v3-turbo", "whisper-large-v3")
        var lastError: Throwable? = null
        for (whisperModel in whisperModels) {
            try {
                val bodyBuilder = MultipartBody.Builder()
                    .setType(MultipartBody.FORM)
                    .addFormDataPart(
                        "file",
                        audioFile.name,
                        audioFile.asRequestBody("audio/wav".toMediaType())
                    )
                    .addFormDataPart("model", whisperModel)
                    .addFormDataPart("response_format", "verbose_json")
                    .addFormDataPart("prompt", "বাংলা, Banglish, এবং English মিশ্র কণ্ঠস্বর সঠিকভাবে লিখো।")
                if (!languageHint.isNullOrBlank()) {
                    bodyBuilder.addFormDataPart("language", languageHint)
                }
                val req = Request.Builder()
                    .url("$GROQ_API_BASE_URL/audio/transcriptions")
                    .addHeader("Authorization", "Bearer $apiKey")
                    .addHeader("Accept", "application/json")
                    .post(bodyBuilder.build())
                    .build()
                client.newCall(req).execute().use { resp ->
                    captureRateLimitHeaders(resp)
                    val raw = resp.body?.string().orEmpty()
                    if (!resp.isSuccessful) {
                        val msg = mapHttpError(resp.code, raw, apiKey, "Groq Whisper ট্রান্সক্রিপশন ব্যর্থ ($whisperModel)")
                        val err = IllegalStateException(msg)
                        lastError = err
                        if (resp.code == 401 || resp.code == 403) {
                            return@withContext Result.failure(err)
                        }
                    } else {
                        val transcript = parseWhisperTranscriptionJson(raw)
                        if (!transcript.isNullOrBlank()) {
                            return@withContext Result.success(transcript)
                        }
                        lastError = IllegalStateException("অডিও থেকে কোনো স্পষ্ট কথা পাওয়া যায়নি।")
                    }
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                val diagnosed = NetworkResilience.classifyNetworkException(context, e, "api.groq.com")
                lastError = IllegalStateException("Groq Whisper ত্রুটি: ${SecretRedactor.sanitize(diagnosed, apiKey)}")
            }
        }
        Result.failure(lastError ?: IllegalStateException("ভয়েস মেসেজ ট্রান্সক্রিপশন ব্যর্থ হয়েছে।"))
    }

    private fun mapHttpError(code: Int, rawBody: String, apiKey: String, prefix: String): String {
        val apiMsg = runCatching {
            val root = JSONObject(rawBody)
            root.optJSONObject("error")?.optString("message").orEmpty()
                .ifBlank { root.optString("error").orEmpty() }
        }.getOrDefault("")
        val clean = SecretRedactor.sanitize(apiMsg, apiKey)
        return when (code) {
            400 -> if (clean.isNotBlank()) "Groq অনুরোধ ব্যর্থ (HTTP 400): $clean" else "Groq অনুরোধ ব্যর্থ (HTTP 400)।"
            401, 403 -> "Groq API Key সঠিক নয় বা অনুমতি নেই (HTTP $code)।"
            404 -> "নির্বাচিত Groq মডেলটি পাওয়া যায়নি (HTTP 404)।"
            429 -> "Groq ব্যবহারের সীমা পূর্ণ হয়েছে (HTTP 429)।"
            500, 502, 503, 504 -> "Groq সার্ভার সাময়িকভাবে ব্যস্ত আছে (HTTP $code)।"
            else -> if (clean.isNotBlank()) "$prefix (HTTP $code): $clean" else "$prefix (HTTP $code)।"
        }
    }

    companion object {
        private val EXCLUDED_KEYWORDS = listOf(
            "whisper", "distil-whisper", "tts", "playai", "orpheus",
            "guard", "safeguard", "embed", "rerank", "moderation", "audio"
        )

        fun isModelUsableForChat(modelId: String, active: Boolean = true): Boolean {
            if (!active) return false
            val lower = modelId.lowercase().trim()
            if (lower.isBlank()) return false
            return EXCLUDED_KEYWORDS.none { it in lower }
        }

        fun buildChatCompletionPayload(
            modelId: String,
            systemPrompt: String,
            messages: List<GroqChatMessage>,
            stream: Boolean,
            jsonMode: Boolean,
            maxTokens: Int? = 2048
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

        fun parseAndFilterModelsJson(rawJson: String): List<GroqModelInfo> {
            return runCatching {
                val root = JSONObject(rawJson)
                val arr = root.optJSONArray("data") ?: return emptyList()
                buildList {
                    for (i in 0 until arr.length()) {
                        val obj = arr.optJSONObject(i) ?: continue
                        val id = obj.optString("id").trim()
                        val active = obj.optBoolean("active", true)
                        if (!isModelUsableForChat(id, active)) continue
                        val lower = id.lowercase()
                        add(
                            GroqModelInfo(
                                id = id,
                                ownedBy = obj.optString("owned_by").trim(),
                                contextWindow = obj.optInt("context_window", 0),
                                supportsTextGeneration = true,
                                supportsStreaming = true,
                                supportsJsonMode = "compound" !in lower,
                                supportsVision = "vision" in lower || "scout" in lower || "maverick" in lower,
                                supportsToolCalling = isGroqModelToolCapable(id),
                                isFreeTier = true
                            )
                        )
                    }
                }.distinctBy { it.id }.sortedByDescending { scoreGroqModel(it.id) }
            }.getOrDefault(emptyList())
        }

        fun isGroqModelToolCapable(modelId: String): Boolean {
            val lower = modelId.lowercase().trim()
            if (lower.isBlank()) return false
            if (EXCLUDED_KEYWORDS.any { it in lower }) return false
            return "compound" !in lower
        }

        fun parseWhisperTranscriptionJson(rawJson: String): String? {
            return runCatching {
                val root = JSONObject(rawJson)
                root.optString("text").trim().takeIf { it.isNotBlank() }
            }.getOrNull()
        }

        fun scoreGroqModel(modelId: String): Int {
            val lower = modelId.lowercase()
            var score = 100
            if ("llama-3.3" in lower) score += 80
            else if ("llama-3.1" in lower || "llama-4" in lower) score += 65
            else if ("llama" in lower) score += 45
            if ("qwen" in lower) score += 40
            if ("gpt-oss" in lower) score += 35
            if ("versatile" in lower) score += 35
            if ("instant" in lower) score += 20
            if ("70b" in lower) score += 25
            if ("8b" in lower) score += 10
            if ("preview" in lower || "specdec" in lower) score -= 10
            if ("compound" in lower) score -= 25
            return score
        }

        fun selectBestGroqModel(available: List<String>, preferred: String): String {
            if (available.isEmpty()) return preferred.trim()
            if (preferred.isNotBlank()) {
                available.firstOrNull { it.equals(preferred.trim(), ignoreCase = true) }?.let { return it }
            }
            return available.maxByOrNull { scoreGroqModel(it) } ?: available.first()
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
