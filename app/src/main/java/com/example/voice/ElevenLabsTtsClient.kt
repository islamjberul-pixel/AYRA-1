package com.example.voice

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.os.Build
import android.util.Log
import com.example.security.ApiKeyStore
import com.example.security.ApiProviderKey
import com.example.security.SecretRedactor
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.ConnectionPool
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.InputStream
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.sqrt

private const val EL_TAG = "ElevenLabsTtsClient"
private const val ELEVENLABS_BASE_URL = "https://api.elevenlabs.io/v1"
private const val ELEVENLABS_SAMPLE_RATE = 24000

data class ElevenLabsVoiceInfo(
    val voiceId: String,
    val name: String,
    val gender: String = "",
    val category: String = "",
    val description: String = "",
    val previewUrl: String = ""
)

data class ElevenLabsSubscriptionInfo(
    val tier: String = "",
    val characterCount: Int = 0,
    val characterLimit: Int = 0,
    val status: String = ""
) {
    val remainingCharacters: Int get() = (characterLimit - characterCount).coerceAtLeast(0)
    fun summaryBn(): String {
        if (characterLimit <= 0) return if (tier.isNotBlank()) "Tier: $tier" else "ব্যবহার তথ্য পাওয়া যায়নি"
        return "অবশিষ্ট ক্যারেক্টার: $remainingCharacters / $characterLimit (${tier.ifBlank { "active" }})"
    }
}

sealed interface ElevenLabsStatus {
    data object Unconfigured : ElevenLabsStatus
    data object Connecting : ElevenLabsStatus
    data class Connected(
        val voiceName: String,
        val voiceId: String,
        val modelId: String,
        val usageText: String = "",
        val testedAtMs: Long? = null
    ) : ElevenLabsStatus
    data class Error(val message: String) : ElevenLabsStatus
}

data class ElevenLabsDetectionResult(
    val selectedVoice: ElevenLabsVoiceInfo,
    val voices: List<ElevenLabsVoiceInfo>,
    val selectedModelId: String,
    val subscription: ElevenLabsSubscriptionInfo,
    val testedAtMs: Long
)

class ElevenLabsTtsClient(
    private val context: Context,
    private val apiKeyStore: ApiKeyStore? = null,
    okHttpClientOverride: OkHttpClient? = null
) {
    private val client = okHttpClientOverride ?: OkHttpClient.Builder()
        .connectionPool(ConnectionPool(2, 3, TimeUnit.MINUTES))
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(28, TimeUnit.SECONDS)
        .writeTimeout(15, TimeUnit.SECONDS)
        .build()

    private val _status = MutableStateFlow<ElevenLabsStatus>(ElevenLabsStatus.Unconfigured)
    val status: StateFlow<ElevenLabsStatus> = _status.asStateFlow()

    private val _voices = MutableStateFlow<List<ElevenLabsVoiceInfo>>(emptyList())
    val voices: StateFlow<List<ElevenLabsVoiceInfo>> = _voices.asStateFlow()

    private val _subscription = MutableStateFlow(ElevenLabsSubscriptionInfo())
    val subscription: StateFlow<ElevenLabsSubscriptionInfo> = _subscription.asStateFlow()

    private val playbackEpoch = AtomicLong(0L)
    private val lock = Any()
    private var activeTrack: AudioTrack? = null
    private var activeCall: Call? = null
    private var activeFocusRequest: AudioFocusRequest? = null

    fun configuredApiKey(): String = apiKeyStore?.getKey(ApiProviderKey.ELEVENLABS).orEmpty().trim()

    fun isConfigured(): Boolean = configuredApiKey().isNotBlank()

    fun disconnect() {
        stopPlayback()
        apiKeyStore?.clearKey(ApiProviderKey.ELEVENLABS)
        _voices.value = emptyList()
        _subscription.value = ElevenLabsSubscriptionInfo()
        _status.value = ElevenLabsStatus.Unconfigured
    }

    suspend fun connectAndAutoDetect(
        apiKeyOverride: String? = null,
        preferredVoiceId: String = "",
        preferredModelId: String = DEFAULT_MODEL_ID
    ): Result<ElevenLabsDetectionResult> = withContext(Dispatchers.IO) {
        val candidate = apiKeyOverride?.trim()?.takeIf { it.isNotBlank() } ?: configuredApiKey()
        if (candidate.isBlank()) {
            _status.value = ElevenLabsStatus.Unconfigured
            return@withContext Result.failure(IllegalStateException("ElevenLabs API Key সংযুক্ত নেই।"))
        }

        _status.value = ElevenLabsStatus.Connecting
        try {
            val subInfo = fetchSubscription(candidate).getOrElse { err ->
                val msg = err.localizedMessage ?: "ElevenLabs সংযোগ ব্যর্থ"
                _status.value = ElevenLabsStatus.Error(msg)
                return@withContext Result.failure(IllegalStateException(msg))
            }
            _subscription.value = subInfo

            val allVoices = fetchVoices(candidate).getOrElse { err ->
                val msg = err.localizedMessage ?: "ElevenLabs ভয়েস তালিকা পাওয়া যায়নি"
                _status.value = ElevenLabsStatus.Error(msg)
                return@withContext Result.failure(IllegalStateException(msg))
            }
            val femalePreferred = filterAndRankFemaleVoices(allVoices)
            _voices.value = femalePreferred

            val selected = femalePreferred.firstOrNull { it.voiceId == preferredVoiceId.trim() }
                ?: femalePreferred.firstOrNull()
                ?: allVoices.firstOrNull()
                ?: run {
                    val err = "ElevenLabs-এ কোনো ভয়েস পাওয়া যায়নি।"
                    _status.value = ElevenLabsStatus.Error(err)
                    return@withContext Result.failure(IllegalStateException(err))
                }

            val model = preferredModelId.trim().ifBlank { DEFAULT_MODEL_ID }
            if (!apiKeyOverride.isNullOrBlank()) {
                apiKeyStore?.saveKey(ApiProviderKey.ELEVENLABS, candidate)
            }
            val now = System.currentTimeMillis()
            _status.value = ElevenLabsStatus.Connected(
                voiceName = selected.name,
                voiceId = selected.voiceId,
                modelId = model,
                usageText = subInfo.summaryBn(),
                testedAtMs = now
            )
            Result.success(
                ElevenLabsDetectionResult(
                    selectedVoice = selected,
                    voices = femalePreferred,
                    selectedModelId = model,
                    subscription = subInfo,
                    testedAtMs = now
                )
            )
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            val msg = "ElevenLabs সংযোগ ব্যর্থ: ${SecretRedactor.sanitize(e.localizedMessage ?: "নেটওয়ার্ক ত্রুটি", candidate)}"
            _status.value = ElevenLabsStatus.Error(msg)
            Result.failure(IllegalStateException(msg))
        }
    }

    private fun fetchSubscription(apiKey: String): Result<ElevenLabsSubscriptionInfo> {
        val req = Request.Builder()
            .url("$ELEVENLABS_BASE_URL/user/subscription")
            .addHeader("xi-api-key", apiKey)
            .addHeader("Accept", "application/json")
            .get()
            .build()
        return runCatching {
            client.newCall(req).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    return Result.failure(IllegalStateException(mapHttpError(resp.code, body)))
                }
                parseSubscriptionJson(body)
            }
        }
    }

    private fun fetchVoices(apiKey: String): Result<List<ElevenLabsVoiceInfo>> {
        val req = Request.Builder()
            .url("$ELEVENLABS_BASE_URL/voices")
            .addHeader("xi-api-key", apiKey)
            .addHeader("Accept", "application/json")
            .get()
            .build()
        return runCatching {
            client.newCall(req).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    return Result.failure(IllegalStateException(mapHttpError(resp.code, body)))
                }
                parseVoicesJson(body)
            }
        }
    }

    suspend fun streamSpeak(
        text: String,
        voiceId: String,
        modelId: String = DEFAULT_MODEL_ID,
        speed: Float = 1.0f,
        onEnergyPulse: (Float) -> Unit = {},
        onLipSyncFrame: (LipSyncFrame) -> Unit = {}
    ): Result<Unit> = withContext(Dispatchers.IO) {
        val apiKey = configuredApiKey()
        if (apiKey.isBlank()) {
            return@withContext Result.failure(IllegalStateException("ElevenLabs API Key সংযুক্ত নেই।"))
        }
        val targetVoiceId = voiceId.trim().ifBlank { _voices.value.firstOrNull()?.voiceId.orEmpty() }
        if (targetVoiceId.isBlank()) {
            return@withContext Result.failure(IllegalStateException("ElevenLabs ভয়েস নির্বাচিত নেই।"))
        }
        val cleanText = text.trim()
        if (cleanText.isBlank()) return@withContext Result.success(Unit)

        val myEpoch = playbackEpoch.incrementAndGet()
        val chosenModel = modelId.trim().ifBlank { DEFAULT_MODEL_ID }
        val chunks = CartesiaTtsClient.splitIntoSpeechChunks(cleanText, maxChunkChars = 320)
            .ifEmpty { listOf(cleanText) }

        var focusRequest: AudioFocusRequest? = null
        var audioTrack: AudioTrack? = null
        try {
            val minBuf = AudioTrack.getMinBufferSize(
                ELEVENLABS_SAMPLE_RATE,
                AudioFormat.CHANNEL_OUT_MONO,
                AudioFormat.ENCODING_PCM_16BIT
            ).coerceAtLeast(4800)

            focusRequest = requestPlaybackAudioFocus()
            val track = AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ASSISTANT)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build()
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setSampleRate(ELEVENLABS_SAMPLE_RATE)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .build()
                )
                .setBufferSizeInBytes(minBuf * 3)
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build()
            audioTrack = track
            synchronized(lock) { activeTrack = track }
            track.play()

            val url = "$ELEVENLABS_BASE_URL/text-to-speech/$targetVoiceId/stream?output_format=pcm_24000&optimize_streaming_latency=2"
            val buf = ByteArray(minBuf)

            for (chunkText in chunks) {
                if (playbackEpoch.get() != myEpoch) break
                val payload = JSONObject().apply {
                    put("text", chunkText)
                    put("model_id", chosenModel)
                    put("voice_settings", JSONObject().apply {
                        put("stability", 0.5)
                        put("similarity_boost", 0.78)
                        put("style", 0.25)
                        put("speed", speed.coerceIn(0.75f, 1.25f).toDouble())
                    })
                }.toString()

                val request = Request.Builder()
                    .url(url)
                    .addHeader("xi-api-key", apiKey)
                    .addHeader("Content-Type", "application/json")
                    .addHeader("Accept", "application/octet-stream")
                    .post(payload.toRequestBody("application/json; charset=utf-8".toMediaType()))
                    .build()

                val call = client.newCall(request)
                synchronized(lock) { activeCall = call }

                var bytesWrittenForChunk = 0L
                call.execute().use { resp ->
                    if (!resp.isSuccessful) {
                        val errBody = resp.body?.string().orEmpty()
                        val msg = mapHttpError(resp.code, errBody)
                        _status.value = ElevenLabsStatus.Error(msg)
                        return@withContext Result.failure(IllegalStateException(msg))
                    }
                    val stream: InputStream = resp.body?.byteStream()
                        ?: return@withContext Result.failure(IllegalStateException("ElevenLabs অডিও স্ট্রিম খালি।"))

                    val visemes = LipSyncEngine.textToVisemeSequence(chunkText)
                    var visemeIdx = 0
                    var leftoverOddByte: Byte? = null

                    while (playbackEpoch.get() == myEpoch) {
                        val read = stream.read(buf)
                        if (read <= 0) break
                        val frameBytes = if (leftoverOddByte != null) {
                            val combined = ByteArray(read + 1)
                            combined[0] = leftoverOddByte
                            System.arraycopy(buf, 0, combined, 1, read)
                            leftoverOddByte = null
                            combined
                        } else {
                            buf.copyOf(read)
                        }
                        val alignedLen = if (frameBytes.size % 2 == 1) {
                            leftoverOddByte = frameBytes[frameBytes.lastIndex]
                            frameBytes.size - 1
                        } else {
                            frameBytes.size
                        }
                        if (alignedLen > 0) {
                            val alignedSlice = if (alignedLen == frameBytes.size) frameBytes else frameBytes.copyOf(alignedLen)
                            track.write(alignedSlice, 0, alignedLen)
                            bytesWrittenForChunk += alignedLen
                            val sample = LipSyncEngine.analyzePcm16Mono(alignedSlice)
                            val nextViseme = if (visemes.isNotEmpty()) {
                                visemes[visemeIdx++ % visemes.size]
                            } else {
                                Viseme.CONSONANT_OPEN
                            }
                            val lipFrame = LipSyncEngine.buildLipSyncFrame(sample, nextViseme)
                            onEnergyPulse(lipFrame.energy)
                            onLipSyncFrame(lipFrame)
                        }
                    }
                }
                if (playbackEpoch.get() == myEpoch && bytesWrittenForChunk == 0L) {
                    val emptyMsg = "ElevenLabs কোনো অডিও ডেটা পাঠায়নি।"
                    _status.value = ElevenLabsStatus.Error(emptyMsg)
                    return@withContext Result.failure(IllegalStateException(emptyMsg))
                }
            }

            onEnergyPulse(0f)
            onLipSyncFrame(LipSyncFrame())
            if (playbackEpoch.get() != myEpoch || !currentCoroutineContext().isActive) {
                Result.failure(CancellationException("ElevenLabs speech interrupted by user"))
            } else {
                Result.success(Unit)
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            val safeErr = SecretRedactor.sanitize(e.localizedMessage ?: "ElevenLabs অডিও প্লেব্যাক ব্যর্থ", apiKey)
            Log.w(EL_TAG, "ElevenLabs stream failed: $safeErr")
            _status.value = ElevenLabsStatus.Error(safeErr)
            Result.failure(IllegalStateException(safeErr))
        } finally {
            synchronized(lock) {
                if (activeCall != null) activeCall = null
                if (activeTrack === audioTrack) activeTrack = null
            }
            runCatching { audioTrack?.stop() }
            runCatching { audioTrack?.release() }
            abandonPlaybackAudioFocus(focusRequest)
        }
    }

    fun setPlaybackDucked(ducked: Boolean) {
        val vol = if (ducked) 0.12f else 1.0f
        val track = synchronized(lock) { activeTrack }
        track?.let { runCatching { it.setVolume(vol) } }
    }

    fun stopPlayback() {
        playbackEpoch.incrementAndGet()
        val (call, track, focusReq) = synchronized(lock) {
            val c = activeCall; activeCall = null
            val t = activeTrack; activeTrack = null
            val f = activeFocusRequest; activeFocusRequest = null
            Triple(c, t, f)
        }
        runCatching { call?.cancel() }
        runCatching {
            track?.pause()
            track?.flush()
            track?.stop()
            track?.release()
        }
        abandonPlaybackAudioFocus(focusReq)
    }

    private val focusChangeListener = AudioManager.OnAudioFocusChangeListener { change ->
        when (change) {
            AudioManager.AUDIOFOCUS_LOSS -> stopPlayback()
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> {
                synchronized(lock) { activeTrack }?.let { runCatching { it.pause() } }
            }
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> setPlaybackDucked(true)
            AudioManager.AUDIOFOCUS_GAIN -> {
                setPlaybackDucked(false)
                synchronized(lock) { activeTrack }?.let { runCatching { it.play() } }
            }
        }
    }

    private fun requestPlaybackAudioFocus(): AudioFocusRequest? {
        val am = runCatching { context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager }.getOrNull() ?: return null
        val prev = synchronized(lock) {
            val existing = activeFocusRequest
            activeFocusRequest = null
            existing
        }
        if (prev != null) {
            abandonPlaybackAudioFocus(prev)
        }
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ASSISTANT)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build()
                )
                .setOnAudioFocusChangeListener(focusChangeListener)
                .build()
            runCatching { am.requestAudioFocus(req) }
            synchronized(lock) { activeFocusRequest = req }
            req
        } else {
            @Suppress("DEPRECATION")
            runCatching {
                am.requestAudioFocus(focusChangeListener, AudioManager.STREAM_MUSIC, AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
            }
            null
        }
    }

    private fun abandonPlaybackAudioFocus(req: AudioFocusRequest?) {
        val am = runCatching { context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager }.getOrNull() ?: return
        synchronized(lock) {
            if (activeFocusRequest === req) activeFocusRequest = null
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && req != null) {
            runCatching { am.abandonAudioFocusRequest(req) }
        } else {
            @Suppress("DEPRECATION")
            runCatching { am.abandonAudioFocus(focusChangeListener) }
        }
    }

    private fun computePcmRmsNormalized(pcmBytes: ByteArray, length: Int): Float {
        if (length < 2) return 0f
        var sumSq = 0.0
        val sampleCount = length / 2
        var i = 0
        while (i + 1 < length) {
            val sample = (pcmBytes[i].toInt() and 0xFF) or (pcmBytes[i + 1].toInt() shl 8)
            val norm = sample.toShort().toDouble() / 32768.0
            sumSq += norm * norm
            i += 2
        }
        val rms = sqrt(sumSq / sampleCount.coerceAtLeast(1))
        return (rms * 4.2).toFloat().coerceIn(0f, 1f)
    }

    companion object {
        const val DEFAULT_MODEL_ID = "eleven_multilingual_v2"
        const val API_KEY_DOCS_URL = "https://elevenlabs.io/app/settings/api-keys"
        val AVAILABLE_MODELS = listOf(
            "eleven_multilingual_v2",
            "eleven_flash_v2_5",
            "eleven_turbo_v2_5"
        )

        fun parseSubscriptionJson(jsonText: String): ElevenLabsSubscriptionInfo {
            val obj = runCatching { JSONObject(jsonText) }.getOrNull() ?: return ElevenLabsSubscriptionInfo()
            return ElevenLabsSubscriptionInfo(
                tier = obj.optString("tier", "").trim(),
                characterCount = obj.optInt("character_count", 0),
                characterLimit = obj.optInt("character_limit", 0),
                status = obj.optString("status", "").trim()
            )
        }

        fun parseVoicesJson(jsonText: String): List<ElevenLabsVoiceInfo> {
            val root = runCatching { JSONObject(jsonText) }.getOrNull() ?: return emptyList()
            val arr = root.optJSONArray("voices") ?: return emptyList()
            val list = ArrayList<ElevenLabsVoiceInfo>(arr.length())
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val voiceId = obj.optString("voice_id", "").trim()
                val name = obj.optString("name", "").trim()
                if (voiceId.isBlank() || name.isBlank()) continue
                val labels = obj.optJSONObject("labels")
                val gender = labels?.optString("gender", "")?.trim().orEmpty()
                list += ElevenLabsVoiceInfo(
                    voiceId = voiceId,
                    name = name,
                    gender = gender,
                    category = obj.optString("category", "").trim(),
                    description = obj.optString("description", "").trim(),
                    previewUrl = obj.optString("preview_url", "").trim()
                )
            }
            return list
        }

        fun filterAndRankFemaleVoices(all: List<ElevenLabsVoiceInfo>): List<ElevenLabsVoiceInfo> {
            val female = all.filter {
                FemaleVoicePolicy.classifyGenderLabel(it.gender, it.name, it.description) == VoiceGenderClassification.FEMALE
            }
            val pool = female.ifEmpty {
                all.filter {
                    FemaleVoicePolicy.classifyGenderLabel(it.gender, it.name, it.description) != VoiceGenderClassification.MALE
                }
            }
            return pool.ifEmpty { all }
        }

        fun mapHttpError(code: Int, rawBody: String): String {
            val lower = rawBody.lowercase()
            return when (code) {
                401 -> "ElevenLabs API Key সঠিক নয় বা মেয়াদোত্তীর্ণ (HTTP 401)।"
                402, 429 -> if ("quota" in lower || "credit" in lower || "character" in lower) {
                    "ElevenLabs ক্যারেক্টার কোটা/ক্রেডিট শেষ হয়েছে (HTTP $code)।"
                } else {
                    "ElevenLabs রেট লিমিট পূর্ণ হয়েছে (HTTP $code)।"
                }
                403 -> "ElevenLabs অ্যাক্সেস অনুমোদিত নয় (HTTP 403)।"
                else -> "ElevenLabs সার্ভার ত্রুটি (HTTP $code)।"
            }
        }
    }
}
