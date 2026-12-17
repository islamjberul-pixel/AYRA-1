package com.example.ai

import android.content.Context
import android.graphics.Bitmap
import android.util.Base64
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
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File

private const val TAG = "GeminiClient"
private const val GEMINI_BASE_URL = "https://generativelanguage.googleapis.com/v1beta"

data class GeminiModelInfo(
    val id: String,
    val displayName: String,
    val description: String = "",
    val inputTokenLimit: Int = 0,
    val outputTokenLimit: Int = 0,
    val supportsTextGeneration: Boolean = true,
    val supportsStreaming: Boolean = true,
    val supportsJsonMode: Boolean = true,
    val supportsVision: Boolean = true,
    val supportsToolCalling: Boolean = true,
    val isFreeTier: Boolean = true
)

data class GeminiConnectionResult(
    val selectedModel: GeminiModelInfo,
    val availableModels: List<GeminiModelInfo>,
    val testedAtMs: Long,
    val latencyMs: Long
)

data class GeminiChatMessage(
    val role: String,
    val text: String
)

class GeminiClient(
    internal val apiKeyStore: ApiKeyStore? = null,
    private val context: Context? = null
) {
    private val client = NetworkResilience.buildResilientOkHttpClient(
        connectTimeoutSec = 15L,
        readTimeoutSec = 40L,
        writeTimeoutSec = 20L
    )

    val lastUsageInfo: String
        get() = OpenAiCompatibleProviderClient.NO_QUOTA_INFO_BN

    fun configuredApiKey(): String =
        NetworkResilience.cleanApiKey(apiKeyStore?.getKey(ApiProviderKey.GEMINI))

    fun configuredApiKeyForGroup(groupId: Int? = null): String =
        if (groupId != null) {
            NetworkResilience.cleanApiKey(apiKeyStore?.getGroupKey(groupId, SharedAiProvider.GEMINI))
        } else {
            configuredApiKey()
        }

    fun isConfigured(): Boolean = configuredApiKey().isNotBlank()

    fun isConfiguredForGroup(groupId: Int): Boolean = configuredApiKeyForGroup(groupId).isNotBlank()

    /**
     * Fetches models from the official Gemini API, filters out non-chat models, inspects capabilities,
     * dynamically picks the best usable model (never hardcoded), and executes a real generateContent probe.
     */
    suspend fun connectAndDetect(
        apiKeyOverride: String? = null,
        preferredModelId: String = "",
        groupId: Int? = null
    ): Result<GeminiConnectionResult> = withContext(Dispatchers.IO) {
        val apiKey = NetworkResilience.cleanApiKey(apiKeyOverride ?: configuredApiKeyForGroup(groupId))
        if (apiKey.length < 10) {
            return@withContext Result.failure(
                IllegalArgumentException("সঠিক Gemini API Key প্রদান করুন।")
            )
        }

        val netDiag = NetworkResilience.inspectConnectivity(context)
        if (!netDiag.canAttemptNetwork) {
            return@withContext Result.failure(IllegalStateException(netDiag.summaryBn))
        }

        val startMs = System.currentTimeMillis()
        try {
            val modelsRes = fetchAvailableModels(apiKey, groupId)
            val usableModels = modelsRes.getOrElse { return@withContext Result.failure(it) }
            if (usableModels.isEmpty()) {
                return@withContext Result.failure(
                    IllegalStateException("এই Gemini API Key-তে কোনো উপযুক্ত চ্যাট/টেক্সট মডেল পাওয়া যায়নি।")
                )
            }

            val topChoice = selectBestModel(usableModels, preferredModelId)
            val probeQueue = (listOf(topChoice) + usableModels.filter { it.id != topChoice.id }).take(3)

            var lastProbeError: Throwable? = null
            for (candidate in probeQueue) {
                val probe = testGenerateContent(apiKey, candidate.id)
                if (probe.isSuccess) {
                    val now = System.currentTimeMillis()
                    return@withContext Result.success(
                        GeminiConnectionResult(
                            selectedModel = candidate,
                            availableModels = usableModels,
                            testedAtMs = now,
                            latencyMs = (now - startMs).coerceAtLeast(1L)
                        )
                    )
                } else {
                    lastProbeError = probe.exceptionOrNull()
                    val msg = lastProbeError?.message.orEmpty()
                    if ("API Key সঠিক নয়" in msg || "অনুমতি নেই" in msg) {
                        return@withContext Result.failure(lastProbeError!!)
                    }
                }
            }

            Result.failure(
                lastProbeError ?: IllegalStateException("Gemini মডেল যাচাই পরীক্ষা ব্যর্থ হয়েছে।")
            )
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            val diagnosed = NetworkResilience.classifyNetworkException(
                context = context,
                e = e,
                hostLabel = "generativelanguage.googleapis.com"
            )
            val safeMsg = SecretRedactor.sanitize(diagnosed, apiKey)
            Log.w(TAG, "Gemini connectAndDetect failed: $safeMsg")
            Result.failure(IllegalStateException("Gemini সার্ভারে সংযোগ করা যায়নি: $safeMsg"))
        }
    }

    suspend fun fetchAvailableModels(
        apiKeyOverride: String? = null,
        groupId: Int? = null
    ): Result<List<GeminiModelInfo>> =
        withContext(Dispatchers.IO) {
            val apiKey = NetworkResilience.cleanApiKey(apiKeyOverride ?: configuredApiKeyForGroup(groupId))
            if (apiKey.isBlank()) {
                return@withContext Result.failure(IllegalStateException("Gemini API Key সেট করা নেই।"))
            }

            val req = Request.Builder()
                .url("$GEMINI_BASE_URL/models?pageSize=100")
                .addHeader("x-goog-api-key", apiKey)
                .addHeader("Accept", "application/json")
                .get()
                .build()

            NetworkResilience.executeCancellableCall(client, req) { resp ->
                val body = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    Result.failure(
                        IllegalStateException(mapHttpError(resp.code, body, apiKey, "Gemini মডেল তালিকা লোড ব্যর্থ"))
                    )
                } else {
                    Result.success(parseAndFilterModelsJson(body))
                }
            }
        }

    private suspend fun testGenerateContent(apiKey: String, modelId: String): Result<String> {
        val payload = JSONObject().apply {
            put("contents", JSONArray().apply {
                put(JSONObject().apply {
                    put("role", "user")
                    put("parts", JSONArray().apply {
                        put(JSONObject().apply { put("text", "Reply ONLY with: সংযোগ সফল") })
                    })
                })
            })
            put("generationConfig", JSONObject().apply {
                put("maxOutputTokens", 24)
                put("temperature", 0.0)
            })
        }.toString()

        val req = Request.Builder()
            .url("$GEMINI_BASE_URL/models/$modelId:generateContent")
            .addHeader("x-goog-api-key", apiKey)
            .addHeader("Content-Type", "application/json")
            .addHeader("Accept", "application/json")
            .post(payload.toRequestBody("application/json; charset=utf-8".toMediaType()))
            .build()

        return NetworkResilience.executeCancellableCall(client, req) { resp ->
            val body = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                Result.failure(
                    IllegalStateException(mapHttpError(resp.code, body, apiKey, "Gemini সংযোগ পরীক্ষা ব্যর্থ ($modelId)"))
                )
            } else {
                val reply = extractGenerateContentText(body)
                if (reply.isNullOrBlank()) {
                    Result.failure(IllegalStateException("Gemini ($modelId) থেকে খালি উত্তর এসেছে।"))
                } else {
                    Result.success(reply)
                }
            }
        }
    }

    suspend fun requestStructuredJson(
        modelId: String,
        systemPrompt: String,
        messages: List<GeminiChatMessage>,
        supportsJsonMode: Boolean = true,
        apiKeyOverride: String? = null
    ): Result<String> = withContext(Dispatchers.IO) {
        val apiKey = NetworkResilience.cleanApiKey(apiKeyOverride ?: configuredApiKey())
        if (apiKey.isBlank()) {
            return@withContext Result.failure(IllegalStateException("Gemini API Key সংযুক্ত নেই।"))
        }
        val targetModel = modelId.trim()
        if (targetModel.isBlank()) {
            return@withContext Result.failure(IllegalStateException("কোনো Gemini মডেল নির্বাচিত নেই।"))
        }

        try {
            val useJsonMime = supportsJsonMode && !isGemmaModel(targetModel)
            val firstTry = executeGenerateContent(
                apiKey = apiKey,
                modelId = targetModel,
                systemPrompt = systemPrompt,
                messages = messages,
                jsonMode = useJsonMime,
                embedSystemInUserPrompt = isGemmaModel(targetModel)
            )
            if (firstTry.isSuccess) return@withContext firstTry

            // Compatibility retry: if model rejected JSON MIME or system_instruction (400), retry plain structured prompt
            val errMsg = firstTry.exceptionOrNull()?.message.orEmpty()
            if ("HTTP 400" in errMsg || "সমর্থন করে না" in errMsg) {
                return@withContext executeGenerateContent(
                    apiKey = apiKey,
                    modelId = targetModel,
                    systemPrompt = systemPrompt,
                    messages = messages,
                    jsonMode = false,
                    embedSystemInUserPrompt = true
                )
            }
            firstTry
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            val diagnosed = NetworkResilience.classifyNetworkException(context, e, "generativelanguage.googleapis.com")
            val safe = SecretRedactor.sanitize(diagnosed, apiKey)
            Result.failure(IllegalStateException("Gemini অনুরোধ ব্যর্থ: $safe"))
        }
    }

    suspend fun streamChatCompletion(
        modelId: String,
        systemPrompt: String,
        messages: List<GeminiChatMessage>,
        bitmap: Bitmap? = null,
        apiKeyOverride: String? = null,
        onDelta: suspend (String) -> Unit
    ): Result<String> = withContext(Dispatchers.IO) {
        val apiKey = NetworkResilience.cleanApiKey(apiKeyOverride ?: configuredApiKey())
        if (apiKey.isBlank()) {
            return@withContext Result.failure(IllegalStateException("Gemini API Key সংযুক্ত নেই।"))
        }
        val targetModel = modelId.trim()
        if (targetModel.isBlank()) {
            return@withContext Result.failure(IllegalStateException("কোনো Gemini মডেল নির্বাচিত নেই।"))
        }

        val embedSys = isGemmaModel(targetModel)
        val payload = buildGenerateContentPayload(
            systemPrompt = systemPrompt,
            messages = messages,
            bitmap = bitmap,
            jsonMode = false,
            embedSystemInUserPrompt = embedSys,
            maxOutputTokens = 2048
        )

        val streamReq = Request.Builder()
            .url("$GEMINI_BASE_URL/models/$targetModel:streamGenerateContent?alt=sse")
            .addHeader("x-goog-api-key", apiKey)
            .addHeader("Content-Type", "application/json")
            .addHeader("Accept", "text/event-stream")
            .post(payload.toRequestBody("application/json; charset=utf-8".toMediaType()))
            .build()

        var emittedAny = false
        try {
            val outcome = NetworkResilience.executeCancellableCall(client, streamReq) { resp ->
                if (!resp.isSuccessful) {
                    val errBody = resp.body?.string().orEmpty()
                    if (resp.code == 400 || resp.code == 404) {
                        return@executeCancellableCall Result.failure(IllegalStateException("RETRY_NON_STREAM"))
                    }
                    return@executeCancellableCall Result.failure(
                        IllegalStateException(mapHttpError(resp.code, errBody, apiKey, "Gemini স্ট্রিম ব্যর্থ"))
                    )
                }

                val stream = resp.body?.byteStream()
                    ?: return@executeCancellableCall Result.failure(IllegalStateException("Gemini স্ট্রিম খালি।"))

                val acc = StringBuilder()
                stream.bufferedReader().use { reader ->
                    while (currentCoroutineContext().isActive) {
                        val line = reader.readLine() ?: break
                        if (!line.startsWith("data:")) continue
                        val delta = extractGenerateContentText(line.removePrefix("data:").trim()) ?: continue
                        if (delta.isNotEmpty()) {
                            emittedAny = true
                            acc.append(delta)
                            onDelta(delta)
                        }
                    }
                }
                val full = acc.toString().trim()
                if (full.isBlank()) {
                    Result.failure(IllegalStateException("Gemini কোনো উত্তর পাঠায়নি।"))
                } else {
                    Result.success(full)
                }
            }
            if (outcome.exceptionOrNull()?.message == "RETRY_NON_STREAM") {
                val fallbackRes = executeGenerateContent(
                    apiKey = apiKey,
                    modelId = targetModel,
                    systemPrompt = systemPrompt,
                    messages = messages,
                    bitmap = bitmap,
                    jsonMode = false,
                    embedSystemInUserPrompt = true
                )
                fallbackRes.onSuccess { full ->
                    if (full.isNotBlank()) onDelta(full)
                }
                fallbackRes
            } else {
                outcome
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            val diagnosed = NetworkResilience.classifyNetworkException(context, e, "generativelanguage.googleapis.com")
            val safe = SecretRedactor.sanitize(diagnosed, apiKey)
            if (!emittedAny) {
                Result.failure(IllegalStateException("Gemini সংযোগ ত্রুটি: $safe"))
            } else {
                Result.failure(AlreadyStreamedException(safe))
            }
        }
    }

    suspend fun transcribeAudioWav(
        audioFile: File,
        modelId: String = "gemini-2.5-flash",
        apiKeyOverride: String? = null
    ): Result<String> = withContext(Dispatchers.IO) {
        val apiKey = NetworkResilience.cleanApiKey(apiKeyOverride ?: configuredApiKey())
        if (apiKey.isBlank()) {
            return@withContext Result.failure(IllegalStateException("Gemini API Key সংযুক্ত নেই।"))
        }
        if (!audioFile.exists() || audioFile.length() <= 44L) {
            return@withContext Result.failure(IllegalArgumentException("অডিও ফাইল খালি বা পাওয়া যায়নি।"))
        }
        val targetModel = modelId.trim().ifBlank { "gemini-2.5-flash" }
        try {
            val audioBytes = audioFile.readBytes()
            val b64 = Base64.encodeToString(audioBytes, Base64.NO_WRAP)
            val payload = JSONObject().apply {
                put("contents", JSONArray().apply {
                    put(JSONObject().apply {
                        put("role", "user")
                        put("parts", JSONArray().apply {
                            put(JSONObject().apply {
                                put("inlineData", JSONObject().apply {
                                    put("mimeType", "audio/wav")
                                    put("data", b64)
                                })
                            })
                            put(JSONObject().apply {
                                put(
                                    "text",
                                    "Transcribe this voice message verbatim. Preserve Bengali, Banglish, or English words accurately. Output ONLY the exact spoken text with no extra commentary."
                                )
                            })
                        })
                    })
                })
                put("generationConfig", JSONObject().apply {
                    put("temperature", 0.0)
                    put("maxOutputTokens", 1024)
                })
            }.toString()

            val req = Request.Builder()
                .url("$GEMINI_BASE_URL/models/$targetModel:generateContent")
                .addHeader("x-goog-api-key", apiKey)
                .addHeader("Content-Type", "application/json")
                .addHeader("Accept", "application/json")
                .post(payload.toRequestBody("application/json; charset=utf-8".toMediaType()))
                .build()

            NetworkResilience.executeCancellableCall(client, req) { resp ->
                val body = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    Result.failure(
                        IllegalStateException(mapHttpError(resp.code, body, apiKey, "Gemini অডিও ট্রান্সক্রিপশন ব্যর্থ"))
                    )
                } else {
                    val text = extractGenerateContentText(body)?.trim()
                    if (text.isNullOrBlank()) {
                        Result.failure(IllegalStateException("অডিও থেকে কোনো স্পষ্ট কথা শনাক্ত হয়নি।"))
                    } else {
                        Result.success(text)
                    }
                }
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            val diagnosed = NetworkResilience.classifyNetworkException(context, e, "generativelanguage.googleapis.com")
            Result.failure(IllegalStateException("Gemini অডিও ট্রান্সক্রিপশন ত্রুটি: ${SecretRedactor.sanitize(diagnosed, apiKey)}"))
        }
    }

    private suspend fun executeGenerateContent(
        apiKey: String,
        modelId: String,
        systemPrompt: String,
        messages: List<GeminiChatMessage>,
        bitmap: Bitmap? = null,
        jsonMode: Boolean,
        embedSystemInUserPrompt: Boolean
    ): Result<String> {
        val payload = buildGenerateContentPayload(
            systemPrompt = systemPrompt,
            messages = messages,
            bitmap = bitmap,
            jsonMode = jsonMode,
            embedSystemInUserPrompt = embedSystemInUserPrompt,
            maxOutputTokens = 2048
        )
        val req = Request.Builder()
            .url("$GEMINI_BASE_URL/models/$modelId:generateContent")
            .addHeader("x-goog-api-key", apiKey)
            .addHeader("Content-Type", "application/json")
            .addHeader("Accept", "application/json")
            .post(payload.toRequestBody("application/json; charset=utf-8".toMediaType()))
            .build()

        return NetworkResilience.executeCancellableCall(client, req) { resp ->
            val body = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                Result.failure(
                    IllegalStateException(mapHttpError(resp.code, body, apiKey, "Gemini অনুরোধ ব্যর্থ"))
                )
            } else {
                val text = extractGenerateContentText(body)
                if (text.isNullOrBlank()) {
                    Result.failure(IllegalStateException("Gemini থেকে ফাঁকা উত্তর এসেছে।"))
                } else {
                    Result.success(text)
                }
            }
        }
    }

    private fun mapHttpError(code: Int, rawBody: String, apiKey: String, prefix: String): String {
        val apiMsg = runCatching {
            JSONObject(rawBody).optJSONObject("error")?.optString("message").orEmpty()
        }.getOrDefault("")
        val cleanApiMsg = SecretRedactor.sanitize(apiMsg, apiKey)
        return when (code) {
            400 -> if (cleanApiMsg.isNotBlank()) "Gemini অনুরোধ ফরম্যাট সমর্থন করে না (HTTP 400): $cleanApiMsg" else "Gemini অনুরোধ ব্যর্থ (HTTP 400)।"
            401, 403 -> "Gemini API Key সঠিক নয় বা অনুমতি নেই (HTTP $code)।"
            404 -> "নির্বাচিত Gemini মডেলটি পাওয়া যায়নি (HTTP 404)।"
            429 -> "Gemini ব্যবহারের সীমা পূর্ণ হয়েছে (HTTP 429)।"
            500, 502, 503, 504 -> "Gemini সার্ভার সাময়িকভাবে ব্যস্ত আছে (HTTP $code)।"
            else -> if (cleanApiMsg.isNotBlank()) "$prefix (HTTP $code): $cleanApiMsg" else "$prefix (HTTP $code)।"
        }
    }

    companion object {
        private val EXCLUDED_MODEL_KEYWORDS = listOf(
            "embedding", "text-embedding", "aqa", "imagen", "veo", "lyria",
            "tts", "native-audio", "live", "robotics", "gecko", "bison", "attribution"
        )

        private val VERSION_NUMBER_REGEX = Regex("gemini-(\\d+(?:\\.\\d+)?)", RegexOption.IGNORE_CASE)

        fun isGemmaModel(modelId: String): Boolean = "gemma" in modelId.lowercase()

        fun isModelUsableForChat(modelId: String, supportedMethods: List<String>): Boolean {
            val lower = modelId.lowercase().trim()
            if (lower.isBlank()) return false
            if ("generateContent" !in supportedMethods) return false
            if (EXCLUDED_MODEL_KEYWORDS.any { it in lower }) return false
            return "gemini" in lower || "gemma" in lower
        }

        fun parseAndFilterModelsJson(rawJson: String): List<GeminiModelInfo> {
            return runCatching {
                val root = JSONObject(rawJson)
                val arr = root.optJSONArray("models") ?: return emptyList()
                buildList {
                    for (i in 0 until arr.length()) {
                        val obj = arr.optJSONObject(i) ?: continue
                        val rawName = obj.optString("name").trim()
                        val id = rawName.removePrefix("models/").trim()
                        val methodsArr = obj.optJSONArray("supportedGenerationMethods")
                        val methods = buildList {
                            if (methodsArr != null) {
                                for (j in 0 until methodsArr.length()) {
                                    add(methodsArr.optString(j))
                                }
                            }
                        }
                        if (!isModelUsableForChat(id, methods)) continue

                        val displayName = obj.optString("displayName").trim().ifBlank { id }
                        val lower = id.lowercase()
                        add(
                            GeminiModelInfo(
                                id = id,
                                displayName = displayName,
                                description = obj.optString("description").trim(),
                                inputTokenLimit = obj.optInt("inputTokenLimit", 0),
                                outputTokenLimit = obj.optInt("outputTokenLimit", 0),
                                supportsTextGeneration = true,
                                supportsStreaming = "streamGenerateContent" in methods || "generateContent" in methods,
                                supportsJsonMode = !isGemmaModel(id),
                                supportsVision = !isGemmaModel(id) && "text-only" !in lower,
                                supportsToolCalling = isGeminiModelToolCapable(id),
                                isFreeTier = true
                            )
                        )
                    }
                }.distinctBy { it.id }.sortedByDescending { scoreModel(it) }
            }.getOrDefault(emptyList())
        }

        fun isGeminiModelToolCapable(modelId: String): Boolean {
            val lower = modelId.lowercase().trim()
            if (lower.isBlank()) return false
            if (isGemmaModel(lower)) return false
            return EXCLUDED_MODEL_KEYWORDS.none { it in lower }
        }

        fun scoreModel(info: GeminiModelInfo): Int {
            val lower = info.id.lowercase()
            var score = 0
            if ("gemini" in lower) score += 200
            if ("flash" in lower) score += 120
            if ("flash-lite" in lower) score -= 10 // prefer standard flash over lite unless lite is newer
            if ("pro" in lower) score += 80
            if (info.supportsJsonMode) score += 40
            if (info.supportsVision) score += 30
            if ("exp" in lower || "experimental" in lower) score -= 45
            if ("preview" in lower) score -= 15
            if ("latest" in lower) score -= 5

            val ver = VERSION_NUMBER_REGEX.find(lower)?.groupValues?.getOrNull(1)?.toFloatOrNull() ?: 1.0f
            score += (ver * 40f).toInt()
            if (info.outputTokenLimit >= 8192) score += 15
            return score
        }

        fun selectBestModel(models: List<GeminiModelInfo>, preferredModelId: String = ""): GeminiModelInfo {
            if (preferredModelId.isNotBlank()) {
                models.firstOrNull { it.id.equals(preferredModelId.trim(), ignoreCase = true) }?.let { return it }
            }
            return models.maxByOrNull { scoreModel(it) } ?: models.first()
        }

        fun buildGenerateContentPayload(
            systemPrompt: String,
            messages: List<GeminiChatMessage>,
            bitmap: Bitmap? = null,
            jsonMode: Boolean = false,
            embedSystemInUserPrompt: Boolean = false,
            maxOutputTokens: Int = 2048
        ): String {
            val cleanMessages = messages.ifEmpty { listOf(GeminiChatMessage("user", "")) }
            val contents = JSONArray()

            cleanMessages.forEachIndexed { idx, msg ->
                val isLastUser = idx == cleanMessages.lastIndex && msg.role != "model" && msg.role != "assistant"
                val role = if (msg.role == "model" || msg.role == "assistant") "model" else "user"
                val parts = JSONArray()

                if (isLastUser && bitmap != null) {
                    val b64 = encodeBitmapJpegBase64(bitmap)
                    if (b64.isNotBlank()) {
                        parts.put(JSONObject().apply {
                            put("inlineData", JSONObject().apply {
                                put("mimeType", "image/jpeg")
                                put("data", b64)
                            })
                        })
                    }
                }

                val textToPut = if (embedSystemInUserPrompt && systemPrompt.isNotBlank() && idx == 0 && role == "user") {
                    "$systemPrompt\n\nUser request:\n${msg.text}"
                } else {
                    msg.text
                }
                parts.put(JSONObject().apply { put("text", textToPut) })

                contents.put(JSONObject().apply {
                    put("role", role)
                    put("parts", parts)
                })
            }

            return JSONObject().apply {
                put("contents", contents)
                if (!embedSystemInUserPrompt && systemPrompt.isNotBlank()) {
                    put("system_instruction", JSONObject().apply {
                        put("parts", JSONArray().apply {
                            put(JSONObject().apply { put("text", systemPrompt) })
                        })
                    })
                }
                put("generationConfig", JSONObject().apply {
                    put("maxOutputTokens", maxOutputTokens)
                    put("temperature", if (jsonMode) 0.2 else 0.7)
                    if (jsonMode) {
                        put("responseMimeType", "application/json")
                    }
                })
            }.toString()
        }

        fun extractGenerateContentText(rawJson: String): String? {
            if (rawJson.isBlank() || rawJson == "[DONE]") return null
            return runCatching {
                val root = JSONObject(rawJson)
                val candidates = root.optJSONArray("candidates") ?: return null
                if (candidates.length() == 0) return null
                val parts = candidates.getJSONObject(0)
                    .optJSONObject("content")
                    ?.optJSONArray("parts") ?: return null
                buildString {
                    for (i in 0 until parts.length()) {
                        val p = parts.optJSONObject(i) ?: continue
                        val t = p.optString("text")
                        if (t.isNotEmpty()) append(t)
                    }
                }.takeIf { it.isNotEmpty() }
            }.getOrNull()
        }

        private fun encodeBitmapJpegBase64(bitmap: Bitmap): String {
            return runCatching {
                val baos = ByteArrayOutputStream()
                bitmap.compress(Bitmap.CompressFormat.JPEG, 78, baos)
                Base64.encodeToString(baos.toByteArray(), Base64.NO_WRAP)
            }.getOrDefault("")
        }
    }
}
