package com.example.voice

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.media.MediaPlayer
import android.os.Build
import android.speech.tts.Voice
import android.util.Base64
import android.util.Log
import com.example.security.ApiKeyStore
import com.example.security.ApiProviderKey
import com.example.security.SecretRedactor
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentLinkedDeque
import okhttp3.Call
import okhttp3.ConnectionPool
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.RandomAccessFile
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.sqrt

private const val TAG = "CartesiaTtsClient"
private const val CARTESIA_BASE_URL = "https://api.cartesia.ai"
private const val CARTESIA_API_VERSION = "2025-04-16"
private const val CARTESIA_SAMPLE_RATE = 24000
private const val MAX_CLONE_FILE_BYTES = 16L * 1024L * 1024L

data class CartesiaVoiceInfo(
    val voiceId: String,
    val name: String,
    val gender: String,
    val language: String,
    val description: String = "",
    val isOwner: Boolean = false
)

data class CartesiaDetectionResult(
    val selectedVoice: CartesiaVoiceInfo,
    val femaleVoices: List<CartesiaVoiceInfo>,
    val selectedTtsModelId: String,
    val availableTtsModels: List<String>,
    val testedAtMs: Long
)

sealed interface CartesiaStatus {
    data object Unconfigured : CartesiaStatus
    data object Connecting : CartesiaStatus
    data class Connected(
        val voiceName: String,
        val voiceId: String,
        val ttsModelId: String = "",
        val isCustom: Boolean = false,
        val testedAtMs: Long? = null
    ) : CartesiaStatus
    data class Error(val message: String) : CartesiaStatus
}

enum class VoiceGenderClassification {
    FEMALE,
    MALE,
    UNKNOWN
}

object FemaleVoicePolicy {
    private val KNOWN_MALE_TOKENS = setOf(
        "male", "masculine", "man", "boy", "adam", "antoni", "arnold", "bill", "brian", "callum",
        "charlie", "chris", "clyde", "daniel", "dave", "drew", "ethan", "fin",
        "george", "harry", "james", "jeremy", "josh", "liam", "marcus", "michael",
        "patrick", "paul", "sam", "thomas", "will", "ronald", "barbershop", "clyde",
        // Google TTS male markers
        "bnm", "bdm", "smg", "tpd", "iom", "rjs", "esd", "inm", "eng-m"
    )

    private val KNOWN_FEMALE_TOKENS = setOf(
        "female", "feminine", "woman", "girl", "rachel", "aria", "sarah", "bella", "charlotte",
        "domi", "elli", "emily", "grace", "jessica", "laura", "lily", "matilda",
        "mimi", "nicole", "freya", "gigi", "glinda", "dorothy", "serena", "alice",
        "ananya", "aditi", "meera", "priya", "tanisha", "kobita", "tessa", "maya", "paloma",
        "jacqueline", "daniela", "noor", "anushka", "katie", "claire",
        // Google TTS Bengali & multilingual female voice IDs
        "bnf", "bdf", "ban", "bin", "sfg", "tpf", "gba", "ene", "eng-f", "bn-f"
    )

    fun classifyGenderLabel(rawGender: String?, voiceName: String = "", description: String = ""): VoiceGenderClassification {
        val g = rawGender.orEmpty().trim().lowercase()
        if (g == "female" || g == "feminine" || g == "woman") return VoiceGenderClassification.FEMALE
        if (g == "male" || g == "masculine" || g == "man") return VoiceGenderClassification.MALE

        val tokens = "$voiceName $description"
            .lowercase()
            .split(Regex("[^a-z0-9]+"))
            .filter { it.isNotBlank() }

        if (tokens.any { it == "male" || it == "masculine" || it == "man" || it == "m" || it in KNOWN_MALE_TOKENS }) {
            return VoiceGenderClassification.MALE
        }
        if (tokens.any { it == "female" || it == "feminine" || it == "woman" || it == "f" || it in KNOWN_FEMALE_TOKENS }) {
            return VoiceGenderClassification.FEMALE
        }
        return VoiceGenderClassification.UNKNOWN
    }

    fun selectBestCartesiaFemaleVoice(voices: List<CartesiaVoiceInfo>): CartesiaVoiceInfo? {
        val femaleOnly = voices.filter {
            classifyGenderLabel(it.gender, it.name, "${it.language} ${it.description}") == VoiceGenderClassification.FEMALE
        }
        if (femaleOnly.isEmpty()) return null

        val preferredNames = listOf("ananya", "anushka", "priya", "aria", "tessa", "maya", "katie", "claire", "sarah")
        return femaleOnly.maxByOrNull { v ->
            var score = 0
            val nameLower = v.name.lowercase()
            val metaLower = "${v.language} ${v.description}".lowercase()
            if (v.language.equals("bn", ignoreCase = true) || "bengali" in metaLower || "bangla" in metaLower) score += 120
            if (v.language.equals("hi", ignoreCase = true) || "indian" in metaLower || "south asian" in metaLower) score += 50
            if ("multilingual" in metaLower || "natural" in metaLower || "warm" in metaLower) score += 25
            val prefIdx = preferredNames.indexOfFirst { it in nameLower }
            if (prefIdx >= 0) score += (25 - prefIdx * 2)
            score
        }
    }

    fun isAndroidTtsVoiceConfirmedFemale(voiceName: String, localeLanguage: String): Boolean {
        val classification = classifyGenderLabel(null, voiceName)
        if (classification == VoiceGenderClassification.MALE) return false
        if (classification == VoiceGenderClassification.FEMALE) return true
        val lower = voiceName.lowercase()
        return localeLanguage == "bn" && ("ban" in lower || "bnf" in lower || "bdf" in lower || "bin" in lower)
    }

    fun selectBestNativeFemaleVoice(voices: Collection<Voice>?, preferredVoiceName: String): Voice? {
        if (voices.isNullOrEmpty()) return null
        val confirmedFemales = voices.filter { voice ->
            val lang = voice.locale.language.lowercase()
            (lang == "bn" || lang == "en") &&
                isAndroidTtsVoiceConfirmedFemale(voice.name, lang)
        }
        if (confirmedFemales.isEmpty()) return null

        if (preferredVoiceName.isNotBlank()) {
            confirmedFemales.firstOrNull { it.name == preferredVoiceName && it.locale.language == "bn" }
                ?.let { return it }
            confirmedFemales.firstOrNull { it.name == preferredVoiceName }
                ?.let { return it }
        }

        return confirmedFemales.maxByOrNull { voice ->
            var score = 0
            if (voice.locale.language == "bn") score += 100
            if (voice.locale.country.equals("BD", ignoreCase = true)) score += 20
            if (!voice.isNetworkConnectionRequired) score += 15
            if ("female" in voice.name.lowercase()) score += 10
            score
        }
    }
}

class CartesiaTtsClient(
    private val context: Context,
    private val apiKeyStore: ApiKeyStore? = null
) {

    private val client = OkHttpClient.Builder()
        .connectionPool(ConnectionPool(3, 2, TimeUnit.MINUTES))
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(35, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .build()

    private val _status = MutableStateFlow<CartesiaStatus>(CartesiaStatus.Unconfigured)
    val status: StateFlow<CartesiaStatus> = _status.asStateFlow()

    private val _femaleVoices = MutableStateFlow<List<CartesiaVoiceInfo>>(emptyList())
    val femaleVoices: StateFlow<List<CartesiaVoiceInfo>> = _femaleVoices.asStateFlow()

    private val _detectedModels = MutableStateFlow<List<String>>(emptyList())
    val detectedModels: StateFlow<List<String>> = _detectedModels.asStateFlow()

    @Volatile
    private var activeTtsModelId: String = ""

    @Volatile
    private var activeCall: Call? = null

    @Volatile
    private var activeAudioTrack: AudioTrack? = null

    @Volatile
    private var activeMediaPlayer: MediaPlayer? = null

    @Volatile
    private var activeFocusRequest: AudioFocusRequest? = null

    @Volatile
    private var stopRequested: Boolean = false

    private val playbackEpoch = AtomicLong(0L)

    @Volatile
    private var activeLipSyncTracker: PlaybackLipSyncTracker? = null

    private val audioManager: AudioManager?
        get() = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager

    fun configuredApiKey(): String = apiKeyStore?.getKey(ApiProviderKey.CARTESIA).orEmpty().trim()

    fun isConfigured(): Boolean = configuredApiKey().isNotBlank()

    fun disconnect() {
        stopPlayback()
        activeTtsModelId = ""
        _femaleVoices.value = emptyList()
        _detectedModels.value = emptyList()
        _status.value = CartesiaStatus.Unconfigured
    }

    fun beginStreamingAudioSession(
        onEnergyPulse: (Float) -> Unit = {},
        onLipSyncFrame: (LipSyncFrame) -> Unit = {}
    ): AudioTrack? {
        stopRequested = false
        playbackEpoch.incrementAndGet()
        requestSpeechAudioFocus()
        val track = createStreamingAudioTrack() ?: run {
            abandonSpeechAudioFocus()
            return null
        }
        activeAudioTrack = track
        runCatching { track.play() }.onFailure {
            releaseAudioTrack(track)
            abandonSpeechAudioFocus()
            return null
        }
        activeLipSyncTracker?.stopImmediate()
        activeLipSyncTracker = PlaybackLipSyncTracker(
            track = track,
            onEnergyPulse = onEnergyPulse,
            onLipSyncFrame = onLipSyncFrame
        ).also { it.start() }
        return track
    }

    suspend fun streamChunkIntoOpenTrack(
        track: AudioTrack,
        text: String,
        voiceId: String,
        ttsModelId: String = "",
        speed: Float = 1.0f,
        languageCode: String = "bn",
        isCustomVoice: Boolean = false,
        onEnergyPulse: (Float) -> Unit,
        onLipSyncFrame: (LipSyncFrame) -> Unit = {}
    ): Result<Unit> = withContext(Dispatchers.IO) {
        val apiKey = configuredApiKey()
        if (apiKey.isBlank()) return@withContext Result.failure(IllegalStateException("Cartesia API Key সংযুক্ত নেই।"))
        val cleanVoiceId = voiceId.trim()
        if (cleanVoiceId.isBlank()) return@withContext Result.failure(IllegalStateException("কোনো Cartesia ফিমেল ভয়েস নির্বাচিত নেই।"))
        val chunks = splitIntoSpeechChunks(text)
        if (chunks.isEmpty()) return@withContext Result.success(Unit)

        val tracker = activeLipSyncTracker ?: PlaybackLipSyncTracker(
            track = track,
            onEnergyPulse = onEnergyPulse,
            onLipSyncFrame = onLipSyncFrame
        ).also {
            activeLipSyncTracker = it
            it.start()
        }

        val sessionEpoch = playbackEpoch.get()
        try {
            val models = resolveCandidateModels(ttsModelId)
            var lastSuccessModel = models.first()
            for (chunk in deduplicateAdjacentChunks(chunks)) {
                if (stopRequested || playbackEpoch.get() != sessionEpoch || !currentCoroutineContext().isActive) {
                    throw CancellationException("Speech interrupted by user")
                }
                var streamed = false
                var lastErr: Exception? = null
                for (modelId in models) {
                    if (stopRequested || playbackEpoch.get() != sessionEpoch || !currentCoroutineContext().isActive) {
                        throw CancellationException("Speech interrupted by user")
                    }
                    val res = streamSingleChunkViaSse(
                        chunk = chunk,
                        voiceId = cleanVoiceId,
                        modelId = modelId,
                        speed = speed,
                        languageCode = languageCode,
                        apiKey = apiKey,
                        track = track,
                        tracker = tracker,
                        expectedEpoch = sessionEpoch
                    )
                    if (res.isSuccess) {
                        lastSuccessModel = modelId
                        streamed = true
                        break
                    } else {
                        lastErr = res.exceptionOrNull() as? Exception
                        val msg = lastErr?.message.orEmpty()
                        if ("HTTP 401" in msg || "HTTP 403" in msg) throw lastErr!!
                    }
                }
                if (!streamed && !stopRequested && playbackEpoch.get() == sessionEpoch) {
                    val bytesRes = streamSingleChunkViaBytesFallback(
                        chunk = chunk,
                        voiceId = cleanVoiceId,
                        modelId = lastSuccessModel,
                        speed = speed,
                        languageCode = languageCode,
                        apiKey = apiKey,
                        track = track,
                        tracker = tracker,
                        expectedEpoch = sessionEpoch
                    )
                    if (bytesRes.isFailure) {
                        throw (bytesRes.exceptionOrNull() ?: lastErr ?: IllegalStateException("Cartesia chunk TTS ব্যর্থ"))
                    }
                }
            }
            activeTtsModelId = lastSuccessModel
            _status.value = CartesiaStatus.Connected(
                voiceName = (_status.value as? CartesiaStatus.Connected)?.voiceName ?: "Cartesia Sonic",
                voiceId = cleanVoiceId,
                ttsModelId = lastSuccessModel,
                isCustom = isCustomVoice,
                testedAtMs = (_status.value as? CartesiaStatus.Connected)?.testedAtMs
            )
            Result.success(Unit)
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            Log.w(TAG, "Cartesia chunk stream failed: ${SecretRedactor.sanitize(e.message, apiKey)}")
            Result.failure(IllegalStateException(SecretRedactor.sanitize(e.localizedMessage ?: "Cartesia TTS ব্যর্থ", apiKey)))
        }
    }

    suspend fun finishStreamingAudioSession(track: AudioTrack?) {
        val tracker = activeLipSyncTracker
        if (track != null && tracker != null && !stopRequested) {
            tracker.awaitDrainAndStop()
        } else {
            tracker?.stopImmediate()
        }
        activeLipSyncTracker = null
        if (track != null) {
            if (!stopRequested) {
                runCatching { track.stop() }
            }
            releaseAudioTrack(track)
        }
        abandonSpeechAudioFocus()
    }

    suspend fun verifyConnectionAndFetchFemaleVoices(
        preferredVoiceId: String = "",
        preferredModelId: String = ""
    ): Result<CartesiaVoiceInfo> {
        return connectAndAutoDetect(
            preferredVoiceId = preferredVoiceId,
            preferredModelId = preferredModelId
        ).map { it.selectedVoice }
    }

    suspend fun connectAndAutoDetect(
        apiKeyOverride: String? = null,
        preferredVoiceId: String = "",
        preferredModelId: String = ""
    ): Result<CartesiaDetectionResult> = withContext(Dispatchers.IO) {
        val apiKey = (apiKeyOverride ?: configuredApiKey()).trim()
        if (apiKey.length < 8) {
            val msg = "সঠিক Cartesia API Key প্রদান করুন।"
            _status.value = CartesiaStatus.Unconfigured
            return@withContext Result.failure(IllegalStateException(msg))
        }

        _status.value = CartesiaStatus.Connecting
        try {
            var parsed = fetchVoiceCatalog("$CARTESIA_BASE_URL/voices?gender=feminine&limit=50", apiKey)
                .getOrElse { err ->
                    val safe = SecretRedactor.sanitize(err.message ?: "Cartesia সংযোগ ব্যর্থ।", apiKey)
                    _status.value = CartesiaStatus.Error(safe)
                    return@withContext Result.failure(IllegalStateException(safe))
                }

            if (parsed.isEmpty()) {
                parsed = fetchVoiceCatalog("$CARTESIA_BASE_URL/voices?limit=100", apiKey)
                    .getOrElse { emptyList() }
            }

            val femaleOnly = parsed.filter {
                FemaleVoicePolicy.classifyGenderLabel(
                    it.gender,
                    it.name,
                    "${it.language} ${it.description}"
                ) == VoiceGenderClassification.FEMALE
            }
            _femaleVoices.value = femaleOnly

            val selected = femaleOnly.firstOrNull { it.voiceId == preferredVoiceId.trim() }
                ?: FemaleVoicePolicy.selectBestCartesiaFemaleVoice(femaleOnly)

            if (selected == null) {
                val msg = "Cartesia অ্যাকাউন্টে কোনো ফিমেল ভয়েস পাওয়া যায়নি।"
                _status.value = CartesiaStatus.Error(msg)
                return@withContext Result.failure(IllegalStateException(msg))
            }

            // Probe TTS models dynamically using /models if exposed + real /tts/bytes synthesis check
            val discoveredModels = fetchAvailableTtsModelsIfSupported(apiKey)
            val probeOrder = (
                listOfNotNull(preferredModelId.trim().takeIf { it.isNotBlank() }) +
                    discoveredModels +
                    listOf("sonic-3", "sonic-2", "sonic-multilingual")
                ).distinct()

            val verifiedModels = mutableListOf<String>()
            var lastProbeError: String? = null
            for (modelCandidate in probeOrder.take(4)) {
                val probeRes = testTtsBytesSynthesis(apiKey, selected.voiceId, modelCandidate)
                if (probeRes.isSuccess) {
                    verifiedModels.add(modelCandidate)
                    if (verifiedModels.size >= 2) break
                } else {
                    lastProbeError = probeRes.exceptionOrNull()?.message
                    if (lastProbeError != null && ("HTTP 401" in lastProbeError || "HTTP 403" in lastProbeError)) {
                        _status.value = CartesiaStatus.Error(lastProbeError)
                        return@withContext Result.failure(IllegalStateException(lastProbeError))
                    }
                }
            }

            if (verifiedModels.isEmpty()) {
                val errMsg = lastProbeError ?: "Cartesia TTS অডিও তৈরি যাচাই ব্যর্থ হয়েছে।"
                _status.value = CartesiaStatus.Error(errMsg)
                return@withContext Result.failure(IllegalStateException(errMsg))
            }

            val chosenModel = verifiedModels.first()
            val allAvailable = (verifiedModels + discoveredModels).distinct()
            val now = System.currentTimeMillis()
            activeTtsModelId = chosenModel
            _detectedModels.value = allAvailable

            _status.value = CartesiaStatus.Connected(
                voiceName = selected.name,
                voiceId = selected.voiceId,
                ttsModelId = chosenModel,
                isCustom = false,
                testedAtMs = now
            )

            Result.success(
                CartesiaDetectionResult(
                    selectedVoice = selected,
                    femaleVoices = femaleOnly,
                    selectedTtsModelId = chosenModel,
                    availableTtsModels = allAvailable,
                    testedAtMs = now
                )
            )
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            val msg = "Cartesia সার্ভারে সংযোগ করা যায়নি: ${SecretRedactor.sanitize(e.localizedMessage ?: "নেটওয়ার্ক ত্রুটি", apiKey)}"
            Log.w(TAG, msg)
            _status.value = CartesiaStatus.Error(msg)
            Result.failure(IllegalStateException(msg))
        }
    }

    private fun fetchAvailableTtsModelsIfSupported(apiKey: String): List<String> {
        return runCatching {
            val req = Request.Builder()
                .url("$CARTESIA_BASE_URL/models")
                .addHeader("Authorization", "Bearer $apiKey")
                .addHeader("Cartesia-Version", CARTESIA_API_VERSION)
                .addHeader("Accept", "application/json")
                .get()
                .build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@runCatching emptyList()
                val body = resp.body?.string().orEmpty()
                parseTtsModelsJson(body)
            }
        }.getOrDefault(emptyList())
    }

    private fun testTtsBytesSynthesis(apiKey: String, voiceId: String, modelId: String): Result<Unit> {
        val payload = buildTtsJsonPayload(
            chunk = "হ্যালো",
            voiceId = voiceId,
            modelId = modelId,
            speed = 1.0f,
            languageCode = "bn",
            container = "wav"
        )
        val req = Request.Builder()
            .url("$CARTESIA_BASE_URL/tts/bytes")
            .addHeader("Authorization", "Bearer $apiKey")
            .addHeader("Cartesia-Version", CARTESIA_API_VERSION)
            .addHeader("Accept", "audio/wav")
            .post(payload.toRequestBody("application/json; charset=utf-8".toMediaType()))
            .build()

        return client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) {
                Result.failure(IllegalStateException(mapHttpError(resp.code, "Cartesia TTS মডেল যাচাই ব্যর্থ ($modelId)")))
            } else {
                val bytes = resp.body?.bytes()
                if (bytes != null && bytes.size > 64) {
                    Result.success(Unit)
                } else {
                    Result.failure(IllegalStateException("Cartesia ($modelId) খালি অডিও পাঠিয়েছে।"))
                }
            }
        }
    }

    private fun resolveCandidateModels(requestedModelId: String): List<String> {
        val detected = _detectedModels.value
        return (listOfNotNull(
            requestedModelId.trim().takeIf { it.isNotBlank() },
            activeTtsModelId.trim().takeIf { it.isNotBlank() }
        ) + detected + listOf("sonic-3", "sonic-2", "sonic-multilingual")).distinct()
    }

    suspend fun verifyVoiceById(voiceId: String): Result<CartesiaVoiceInfo> = withContext(Dispatchers.IO) {
        val cleanId = voiceId.trim()
        if (cleanId.isBlank()) {
            return@withContext Result.failure(IllegalArgumentException("একটি বৈধ Private Voice ID লিখুন।"))
        }
        val apiKey = configuredApiKey()
        if (apiKey.isBlank()) {
            val msg = "Cartesia API Key সংযুক্ত নেই। Settings → API Connect থেকে Cartesia API Key যুক্ত করুন।"
            _status.value = CartesiaStatus.Unconfigured
            return@withContext Result.failure(IllegalStateException(msg))
        }

        _status.value = CartesiaStatus.Connecting
        try {
            val request = Request.Builder()
                .url("$CARTESIA_BASE_URL/voices/$cleanId")
                .addHeader("Authorization", "Bearer $apiKey")
                .addHeader("Cartesia-Version", CARTESIA_API_VERSION)
                .addHeader("Accept", "application/json")
                .get()
                .build()

            client.newCall(request).execute().use { response ->
                val body = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    val errMsg = mapHttpError(response.code, "ভয়েস আইডি পাওয়া যায়নি বা যাচাই ব্যর্থ হয়েছে")
                    _status.value = CartesiaStatus.Error(errMsg)
                    return@withContext Result.failure(IllegalStateException(errMsg))
                }
                val info = parseSingleVoiceJson(body)
                    ?: return@withContext Result.failure(IllegalStateException("Cartesia থেকে ভয়েস তথ্য পড়া যায়নি।"))
                _status.value = CartesiaStatus.Connected(
                    voiceName = info.name,
                    voiceId = info.voiceId,
                    isCustom = true
                )
                Result.success(info)
            }
        } catch (e: Exception) {
            val msg = "ভয়েস যাচাই করা যায়নি: ${e.localizedMessage ?: "নেটওয়ার্ক ত্রুটি"}"
            _status.value = CartesiaStatus.Error(msg)
            Result.failure(e)
        }
    }

    suspend fun cloneVoiceFromFile(
        audioFile: File,
        voiceName: String,
        description: String = "AYRA AI custom voice clone",
        language: String = "bn"
    ): Result<CartesiaVoiceInfo> = withContext(Dispatchers.IO) {
        val apiKey = configuredApiKey()
        if (apiKey.isBlank()) {
            val msg = "Cartesia API Key সংযুক্ত নেই। Settings → API Connect থেকে Cartesia API Key যুক্ত করুন।"
            _status.value = CartesiaStatus.Unconfigured
            return@withContext Result.failure(IllegalStateException(msg))
        }
        val cleanName = voiceName.trim().ifBlank { "AYRA Custom Voice" }
        if (!audioFile.exists() || audioFile.length() <= 0L) {
            return@withContext Result.failure(IllegalArgumentException("অডিও ফাইল পাওয়া যায়নি বা খালি।"))
        }
        if (audioFile.length() > MAX_CLONE_FILE_BYTES) {
            return@withContext Result.failure(IllegalArgumentException("অডিও ফাইল ১৬ মেগাবাইটের কম হতে হবে।"))
        }
        val wavDuration = readWavDurationSeconds(audioFile)
        if (wavDuration != null && wavDuration < 5.0f) {
            val formatted = String.format(java.util.Locale.US, "%.1f", wavDuration)
            return@withContext Result.failure(
                IllegalArgumentException("ভয়েস ক্লোন করার জন্য অন্তত ৫ সেকেন্ড পরিষ্কার অডিও প্রয়োজন (বর্তমান: $formatted সেকেন্ড)।")
            )
        }

        _status.value = CartesiaStatus.Connecting
        try {
            val mimeType = when (audioFile.extension.lowercase()) {
                "mp3" -> "audio/mpeg"
                "m4a", "mp4" -> "audio/mp4"
                "ogg" -> "audio/ogg"
                else -> "audio/wav"
            }
            val multipart = MultipartBody.Builder()
                .setType(MultipartBody.FORM)
                .addFormDataPart("clip", audioFile.name, audioFile.asRequestBody(mimeType.toMediaType()))
                .addFormDataPart("name", cleanName)
                .addFormDataPart("language", language)
                .apply {
                    if (description.isNotBlank()) {
                        addFormDataPart("description", description.trim())
                    }
                }
                .build()

            val request = Request.Builder()
                .url("$CARTESIA_BASE_URL/voices/clone")
                .addHeader("Authorization", "Bearer $apiKey")
                .addHeader("Cartesia-Version", CARTESIA_API_VERSION)
                .addHeader("Accept", "application/json")
                .post(multipart)
                .build()

            client.newCall(request).execute().use { response ->
                val body = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    val detail = runCatching {
                        JSONObject(body).optString("error").ifBlank { JSONObject(body).optString("message") }
                    }.getOrDefault("")
                    val errMsg = mapHttpError(response.code, detail.ifBlank { "ভয়েস ক্লোন তৈরি করা যায়নি" })
                    _status.value = CartesiaStatus.Error(errMsg)
                    return@withContext Result.failure(IllegalStateException(errMsg))
                }
                val created = parseSingleVoiceJson(body)
                    ?: return@withContext Result.failure(IllegalStateException("ভয়েস ক্লোন তৈরি হয়েছে কিন্তু আইডি পড়া যায়নি।"))
                _status.value = CartesiaStatus.Connected(
                    voiceName = created.name,
                    voiceId = created.voiceId,
                    isCustom = true
                )
                Result.success(created)
            }
        } catch (e: Exception) {
            val msg = "ভয়েস ক্লোনিং ব্যর্থ হয়েছে: ${e.localizedMessage ?: "নেটওয়ার্ক ত্রুটি"}"
            _status.value = CartesiaStatus.Error(msg)
            Result.failure(e)
        }
    }

    private data class PrefetchedChunk(
        val index: Int,
        val text: String,
        val pcmBytes: ByteArray,
        val modelUsed: String
    )

    suspend fun streamSpeak(
        text: String,
        voiceId: String,
        ttsModelId: String = "",
        speed: Float = 1.0f,
        languageCode: String = "bn",
        isCustomVoice: Boolean = false,
        onEnergyPulse: (Float) -> Unit,
        onLipSyncFrame: (LipSyncFrame) -> Unit = {}
    ): Result<Unit> = withContext(Dispatchers.IO) {
        val apiKey = configuredApiKey()
        if (apiKey.isBlank()) {
            return@withContext Result.failure(IllegalStateException("Cartesia API Key সংযুক্ত নেই।"))
        }
        val cleanVoiceId = voiceId.trim()
        if (cleanVoiceId.isBlank()) {
            return@withContext Result.failure(IllegalStateException("কোনো Cartesia ফিমেল ভয়েস নির্বাচিত নেই।"))
        }

        val chunks = deduplicateAdjacentChunks(splitIntoSpeechChunks(text))
        if (chunks.isEmpty()) return@withContext Result.success(Unit)

        stopRequested = false
        val sessionEpoch = playbackEpoch.incrementAndGet()
        requestSpeechAudioFocus()
        val track = createStreamingAudioTrack()
            ?: run {
                abandonSpeechAudioFocus()
                return@withContext Result.failure(IllegalStateException("AudioTrack তৈরি করা যায়নি।"))
            }
        activeAudioTrack = track
        val tracker = PlaybackLipSyncTracker(
            track = track,
            onEnergyPulse = onEnergyPulse,
            onLipSyncFrame = onLipSyncFrame
        )
        activeLipSyncTracker = tracker

        var trackStarted = false
        try {
            // Defer track.play() until pre-buffer threshold or chunk completion prevents M3 initial underrun pops
            tracker.start()
            val models = resolveCandidateModels(ttsModelId)
            var lastSuccessModel = models.first()
            var prebufferedBytes = 0
            val onBytesReadyForPlayback: (Int) -> Unit = { byteCount ->
                prebufferedBytes += byteCount
                if (!trackStarted && prebufferedBytes >= PREBUFFER_START_BYTES && !stopRequested && playbackEpoch.get() == sessionEpoch) {
                    track.play()
                    trackStarted = true
                }
            }

            if (chunks.size == 1) {
                streamFirstChunkDirectly(
                    chunk = chunks.first(),
                    voiceId = cleanVoiceId,
                    models = models,
                    speed = speed,
                    languageCode = languageCode,
                    apiKey = apiKey,
                    track = track,
                    tracker = tracker,
                    expectedEpoch = sessionEpoch,
                    onBytesWritten = onBytesReadyForPlayback
                ).onSuccess { lastSuccessModel = it }.getOrThrow()
                if (!trackStarted && prebufferedBytes > 0 && !stopRequested && playbackEpoch.get() == sessionEpoch) {
                    track.play()
                    trackStarted = true
                }
            } else {
                // 2-Stage Pipeline: stream chunk 0 immediately for ultra-low start latency
                // while concurrently pre-fetching chunks 1..N into a bounded Channel(2) with retry.
                coroutineScope {
                    val prefetchChannel = Channel<Result<PrefetchedChunk>>(capacity = 2)
                    val producerJob = launch(Dispatchers.IO) {
                        try {
                            for (idx in 1 until chunks.size) {
                                if (stopRequested || !isActive) break
                                val fetched = fetchChunkPcmWithRetry(
                                    index = idx,
                                    chunk = chunks[idx],
                                    voiceId = cleanVoiceId,
                                    models = listOf(lastSuccessModel) + models.filter { it != lastSuccessModel },
                                    speed = speed,
                                    languageCode = languageCode,
                                    apiKey = apiKey
                                )
                                prefetchChannel.send(fetched)
                                if (fetched.isFailure) break
                            }
                        } finally {
                            prefetchChannel.close()
                        }
                    }

                    try {
                        streamFirstChunkDirectly(
                            chunk = chunks.first(),
                            voiceId = cleanVoiceId,
                            models = models,
                            speed = speed,
                            languageCode = languageCode,
                            apiKey = apiKey,
                            track = track,
                            tracker = tracker,
                            expectedEpoch = sessionEpoch,
                            onBytesWritten = onBytesReadyForPlayback
                        ).onSuccess { lastSuccessModel = it }.getOrThrow()
                        if (!trackStarted && prebufferedBytes > 0 && !stopRequested && playbackEpoch.get() == sessionEpoch) {
                            track.play()
                            trackStarted = true
                        }

                        for (prefetchedRes in prefetchChannel) {
                            if (stopRequested || playbackEpoch.get() != sessionEpoch || !currentCoroutineContext().isActive) {
                                throw CancellationException("Speech interrupted by user")
                            }
                            val item = prefetchedRes.getOrThrow()
                            lastSuccessModel = item.modelUsed
                            writePrefetchedPcmToTrack(
                                item = item,
                                track = track,
                                tracker = tracker,
                                expectedEpoch = sessionEpoch
                            )
                        }
                    } finally {
                        producerJob.cancel()
                    }
                }
            }

            if (stopRequested || playbackEpoch.get() != sessionEpoch || !currentCoroutineContext().isActive) {
                return@withContext Result.failure(CancellationException("Cartesia speech interrupted by user"))
            }

            if (trackStarted) {
                tracker.awaitDrainAndStop()
                runCatching { track.stop() }
            }
            activeTtsModelId = lastSuccessModel
            _status.value = CartesiaStatus.Connected(
                voiceName = (_status.value as? CartesiaStatus.Connected)?.voiceName ?: "Cartesia Sonic",
                voiceId = cleanVoiceId,
                ttsModelId = lastSuccessModel,
                isCustom = isCustomVoice,
                testedAtMs = (_status.value as? CartesiaStatus.Connected)?.testedAtMs
            )
            Result.success(Unit)
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            val safeMsg = SecretRedactor.sanitize(e.localizedMessage ?: "Cartesia ভয়েস প্লেব্যাক ব্যর্থ হয়েছে।", apiKey)
            Log.w(TAG, "Cartesia streaming failed: $safeMsg")
            _status.value = CartesiaStatus.Error(safeMsg)
            Result.failure(IllegalStateException(safeMsg))
        } finally {
            tracker.stopImmediate()
            if (activeLipSyncTracker === tracker) activeLipSyncTracker = null
            releaseAudioTrack(track)
            abandonSpeechAudioFocus()
        }
    }

    private suspend fun streamFirstChunkDirectly(
        chunk: String,
        voiceId: String,
        models: List<String>,
        speed: Float,
        languageCode: String,
        apiKey: String,
        track: AudioTrack,
        tracker: PlaybackLipSyncTracker,
        expectedEpoch: Long,
        onBytesWritten: (Int) -> Unit = {}
    ): Result<String> {
        var lastErr: Throwable? = null
        for (modelId in models) {
            if (stopRequested || playbackEpoch.get() != expectedEpoch || !currentCoroutineContext().isActive) {
                throw CancellationException("Speech interrupted by user")
            }
            val sseRes = streamSingleChunkViaSse(
                chunk = chunk,
                voiceId = voiceId,
                modelId = modelId,
                speed = speed,
                languageCode = languageCode,
                apiKey = apiKey,
                track = track,
                tracker = tracker,
                expectedEpoch = expectedEpoch,
                onBytesWritten = onBytesWritten
            )
            if (sseRes.isSuccess) return Result.success(modelId)
            lastErr = sseRes.exceptionOrNull()
            if (lastErr is CancellationException) throw lastErr
            val msg = lastErr?.message.orEmpty()
            if ("HTTP 401" in msg || "HTTP 403" in msg) {
                return Result.failure(lastErr!!)
            }
        }
        val bytesRes = streamSingleChunkViaBytesFallback(
            chunk = chunk,
            voiceId = voiceId,
            modelId = models.first(),
            speed = speed,
            languageCode = languageCode,
            apiKey = apiKey,
            track = track,
            tracker = tracker,
            expectedEpoch = expectedEpoch,
            onBytesWritten = onBytesWritten
        )
        return bytesRes.map { models.first() }
            .recoverCatching { throw (lastErr ?: it) }
    }

    private suspend fun fetchChunkPcmWithRetry(
        index: Int,
        chunk: String,
        voiceId: String,
        models: List<String>,
        speed: Float,
        languageCode: String,
        apiKey: String
    ): Result<PrefetchedChunk> {
        var lastError: Throwable? = null
        repeat(2) { attempt ->
            if (stopRequested || !currentCoroutineContext().isActive) {
                return Result.failure(CancellationException("Interrupted"))
            }
            for (modelId in models) {
                val res = downloadChunkWavPcm(
                    chunk = chunk,
                    voiceId = voiceId,
                    modelId = modelId,
                    speed = speed,
                    languageCode = languageCode,
                    apiKey = apiKey
                )
                if (res.isSuccess) {
                    return Result.success(PrefetchedChunk(index, chunk, res.getOrThrow(), modelId))
                }
                lastError = res.exceptionOrNull()
                val msg = lastError?.message.orEmpty()
                if ("HTTP 401" in msg || "HTTP 403" in msg) {
                    return Result.failure(lastError!!)
                }
            }
            if (attempt == 0) delay(180L)
        }
        return Result.failure(lastError ?: IllegalStateException("Cartesia chunk prefetch ব্যর্থ"))
    }

    private fun downloadChunkWavPcm(
        chunk: String,
        voiceId: String,
        modelId: String,
        speed: Float,
        languageCode: String,
        apiKey: String
    ): Result<ByteArray> {
        val payload = buildTtsJsonPayload(
            chunk = chunk,
            voiceId = voiceId,
            modelId = modelId,
            speed = speed,
            languageCode = languageCode,
            container = "wav"
        )
        val request = Request.Builder()
            .url("$CARTESIA_BASE_URL/tts/bytes")
            .addHeader("Authorization", "Bearer $apiKey")
            .addHeader("Cartesia-Version", CARTESIA_API_VERSION)
            .addHeader("Accept", "audio/wav")
            .post(payload.toRequestBody("application/json; charset=utf-8".toMediaType()))
            .build()

        val call = client.newCall(request)
        activeCall = call
        return try {
            call.execute().use { response ->
                if (!response.isSuccessful) {
                    throw IllegalStateException(mapHttpError(response.code, "Cartesia অডিও তৈরি ব্যর্থ"))
                }
                val wavBytes = response.body?.bytes()
                    ?: throw IllegalStateException("Cartesia অডিও খালি।")
                val offset = findWavDataOffset(wavBytes)
                if (offset >= wavBytes.size) {
                    throw IllegalStateException("অকার্যকর WAV অডিও ডেটা।")
                }
                Result.success(wavBytes.copyOfRange(offset, wavBytes.size))
            }
        } catch (e: Exception) {
            Result.failure(e)
        } finally {
            if (activeCall === call) activeCall = null
        }
    }

    private suspend fun writePrefetchedPcmToTrack(
        item: PrefetchedChunk,
        track: AudioTrack,
        tracker: PlaybackLipSyncTracker,
        expectedEpoch: Long
    ) {
        tracker.prepareUtteranceVisemes(item.text)
        var cursor = 0
        val step = 2400
        while (cursor < item.pcmBytes.size &&
            !stopRequested &&
            playbackEpoch.get() == expectedEpoch &&
            currentCoroutineContext().isActive
        ) {
            val end = minOf(cursor + step, item.pcmBytes.size)
            val slice = item.pcmBytes.copyOfRange(cursor, end)
            tracker.registerPcmChunk(slice)
            writePcmToAudioTrack(track, slice, expectedEpoch)
            cursor = end
        }
    }

    private suspend fun streamSingleChunkViaSse(
        chunk: String,
        voiceId: String,
        modelId: String,
        speed: Float,
        languageCode: String,
        apiKey: String,
        track: AudioTrack,
        tracker: PlaybackLipSyncTracker,
        expectedEpoch: Long,
        onBytesWritten: (Int) -> Unit = {}
    ): Result<Unit> {
        val payload = buildTtsJsonPayload(
            chunk = chunk,
            voiceId = voiceId,
            modelId = modelId,
            speed = speed,
            languageCode = languageCode,
            container = "raw"
        )

        val request = Request.Builder()
            .url("$CARTESIA_BASE_URL/tts/sse")
            .addHeader("Authorization", "Bearer $apiKey")
            .addHeader("Cartesia-Version", CARTESIA_API_VERSION)
            .addHeader("Accept", "text/event-stream")
            .post(payload.toRequestBody("application/json; charset=utf-8".toMediaType()))
            .build()

        val call = client.newCall(request)
        activeCall = call
        tracker.prepareUtteranceVisemes(chunk)
        return try {
            call.execute().use { response ->
                if (!response.isSuccessful) {
                    val msg = mapHttpError(response.code, "Cartesia SSE ত্রুটি ($modelId)")
                    return Result.failure(IllegalStateException(msg))
                }
                val stream = response.body?.byteStream()
                    ?: return Result.failure(IllegalStateException("Cartesia SSE স্ট্রিম খালি।"))

                var receivedAudioBytes = 0
                var firstChunkFadedIn = false
                var leftoverOddByte: Byte? = null
                stream.bufferedReader().use { reader ->
                    while (!stopRequested && playbackEpoch.get() == expectedEpoch && currentCoroutineContext().isActive) {
                        val line = reader.readLine() ?: break
                        if (!line.startsWith("data:")) continue
                        val sseErr = extractSseErrorMessage(line)
                        if (!sseErr.isNullOrBlank()) {
                            return Result.failure(IllegalStateException("Cartesia SSE ত্রুটি: $sseErr"))
                        }
                        val b64 = extractSseAudioBase64(line)
                        if (!b64.isNullOrBlank()) {
                            val rawPcm = Base64.decode(b64, Base64.DEFAULT)
                            if (rawPcm.isNotEmpty() && !stopRequested && playbackEpoch.get() == expectedEpoch) {
                                val combined = if (leftoverOddByte != null) {
                                    ByteArray(rawPcm.size + 1).apply {
                                        this[0] = leftoverOddByte!!
                                        System.arraycopy(rawPcm, 0, this, 1, rawPcm.size)
                                        leftoverOddByte = null
                                    }
                                } else {
                                    rawPcm
                                }
                                val alignedLen = if (combined.size % 2 == 1) {
                                    leftoverOddByte = combined[combined.lastIndex]
                                    combined.size - 1
                                } else {
                                    combined.size
                                }
                                if (alignedLen > 0) {
                                    val aligned = if (alignedLen == combined.size) combined else combined.copyOf(alignedLen)
                                    if (!firstChunkFadedIn) {
                                        applyLinearFadeIn(aligned)
                                        firstChunkFadedIn = true
                                    }
                                    receivedAudioBytes += aligned.size
                                    tracker.registerPcmChunk(aligned)
                                    writePcmToAudioTrack(track, aligned, expectedEpoch)
                                    onBytesWritten(aligned.size)
                                }
                            }
                        }
                    }
                }
                if (stopRequested || playbackEpoch.get() != expectedEpoch || !currentCoroutineContext().isActive) {
                    Result.failure(CancellationException("Cartesia speech interrupted by user"))
                } else if (receivedAudioBytes == 0) {
                    Result.failure(IllegalStateException("Cartesia SSE কোনো অডিও চাঙ্ক পাঠায়নি।"))
                } else {
                    Result.success(Unit)
                }
            }
        } catch (ce: CancellationException) {
            Result.failure(ce)
        } catch (e: Exception) {
            Result.failure(e)
        } finally {
            if (activeCall === call) activeCall = null
        }
    }

    private suspend fun streamSingleChunkViaBytesFallback(
        chunk: String,
        voiceId: String,
        modelId: String = "sonic-3",
        speed: Float,
        languageCode: String,
        apiKey: String,
        track: AudioTrack,
        tracker: PlaybackLipSyncTracker,
        expectedEpoch: Long,
        onBytesWritten: (Int) -> Unit = {}
    ): Result<Unit> {
        val payload = buildTtsJsonPayload(
            chunk = chunk,
            voiceId = voiceId,
            modelId = modelId,
            speed = speed,
            languageCode = languageCode,
            container = "wav"
        )
        val request = Request.Builder()
            .url("$CARTESIA_BASE_URL/tts/bytes")
            .addHeader("Authorization", "Bearer $apiKey")
            .addHeader("Cartesia-Version", CARTESIA_API_VERSION)
            .addHeader("Accept", "audio/wav")
            .post(payload.toRequestBody("application/json; charset=utf-8".toMediaType()))
            .build()

        val call = client.newCall(request)
        activeCall = call
        tracker.prepareUtteranceVisemes(chunk)
        return try {
            call.execute().use { response ->
                if (!response.isSuccessful) {
                    return Result.failure(IllegalStateException(mapHttpError(response.code, "Cartesia অডিও তৈরি ব্যর্থ")))
                }
                val wavBytes = response.body?.bytes()
                    ?: return Result.failure(IllegalStateException("Cartesia অডিও খালি।"))
                val pcmOffset = findWavDataOffset(wavBytes)
                if (pcmOffset >= wavBytes.size) {
                    return Result.failure(IllegalStateException("অকার্যকর WAV অডিও ডেটা।"))
                }
                var cursor = pcmOffset
                var fadedIn = false
                val step = 2400 // ~50ms slices at 24kHz mono 16-bit for crisp lip-sync granularity
                while (cursor < wavBytes.size &&
                    !stopRequested &&
                    playbackEpoch.get() == expectedEpoch &&
                    currentCoroutineContext().isActive
                ) {
                    val end = minOf(cursor + step, wavBytes.size)
                    val slice = wavBytes.copyOfRange(cursor, end)
                    if (!fadedIn && slice.size >= 2) {
                        applyLinearFadeIn(slice)
                        fadedIn = true
                    }
                    tracker.registerPcmChunk(slice)
                    writePcmToAudioTrack(track, slice, expectedEpoch)
                    onBytesWritten(slice.size)
                    cursor = end
                }
                if (stopRequested || playbackEpoch.get() != expectedEpoch || !currentCoroutineContext().isActive) {
                    Result.failure(CancellationException("Cartesia speech interrupted by user"))
                } else {
                    Result.success(Unit)
                }
            }
        } catch (ce: CancellationException) {
            Result.failure(ce)
        } catch (e: Exception) {
            Result.failure(e)
        } finally {
            if (activeCall === call) activeCall = null
        }
    }

    private fun fetchVoiceCatalog(url: String, apiKey: String): Result<List<CartesiaVoiceInfo>> {
        val request = Request.Builder()
            .url(url)
            .addHeader("Authorization", "Bearer $apiKey")
            .addHeader("Cartesia-Version", CARTESIA_API_VERSION)
            .addHeader("Accept", "application/json")
            .get()
            .build()

        client.newCall(request).execute().use { response ->
            val bodyStr = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                val errMsg = mapHttpError(response.code, "Cartesia সংযোগ ব্যর্থ")
                return Result.failure(IllegalStateException(errMsg))
            }
            return Result.success(parseVoicesJson(bodyStr))
        }
    }

    private fun createStreamingAudioTrack(): AudioTrack? {
        val minBuf = AudioTrack.getMinBufferSize(
            CARTESIA_SAMPLE_RATE,
            AudioFormat.CHANNEL_OUT_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        ).coerceAtLeast(8192)
        return runCatching {
            AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ASSISTANT)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build()
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(CARTESIA_SAMPLE_RATE)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .build()
                )
                .setBufferSizeInBytes(minBuf * 4)
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build()
        }.getOrNull()
    }

    private fun writePcmToAudioTrack(track: AudioTrack, pcm: ByteArray, expectedEpoch: Long) {
        var offset = 0
        while (offset < pcm.size && !stopRequested && playbackEpoch.get() == expectedEpoch) {
            val written = runCatching {
                track.write(pcm, offset, pcm.size - offset)
            }.getOrDefault(-1)
            if (written < 0) {
                if (!stopRequested && playbackEpoch.get() == expectedEpoch) {
                    throw IllegalStateException("AudioTrack প্লেব্যাক write ব্যর্থ ($written)")
                }
                break
            }
            if (written == 0) {
                Thread.sleep(10L)
                continue
            }
            offset += written
        }
    }

    private fun releaseAudioTrack(track: AudioTrack) {
        if (activeAudioTrack === track) activeAudioTrack = null
        runCatching {
            if (track.playState == AudioTrack.PLAYSTATE_PLAYING) {
                track.pause()
                track.flush()
            }
            track.release()
        }
    }

    fun setPlaybackDucked(ducked: Boolean) {
        val vol = if (ducked) 0.12f else 1.0f
        activeAudioTrack?.let { track ->
            runCatching { track.setVolume(vol) }
        }
        activeMediaPlayer?.let { player ->
            runCatching { player.setVolume(vol, vol) }
        }
    }

    fun stopPlayback() {
        stopRequested = true
        playbackEpoch.incrementAndGet()
        activeLipSyncTracker?.stopImmediate()
        activeLipSyncTracker = null
        runCatching { activeCall?.cancel() }
        activeCall = null

        activeAudioTrack?.let { releaseAudioTrack(it) }

        val player = activeMediaPlayer
        activeMediaPlayer = null
        if (player != null) {
            runCatching {
                if (player.isPlaying) player.stop()
                player.reset()
                player.release()
            }
        }
        abandonSpeechAudioFocus()
    }

    fun isPlaying(): Boolean {
        val trackPlaying = runCatching { activeAudioTrack?.playState == AudioTrack.PLAYSTATE_PLAYING }.getOrDefault(false)
        val mpPlaying = runCatching { activeMediaPlayer?.isPlaying == true }.getOrDefault(false)
        return trackPlaying || mpPlaying
    }

    private val speechFocusListener = AudioManager.OnAudioFocusChangeListener { change ->
        when (change) {
            AudioManager.AUDIOFOCUS_LOSS -> stopPlayback()
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> {
                activeAudioTrack?.let { runCatching { it.pause() } }
                activeMediaPlayer?.let { runCatching { if (it.isPlaying) it.pause() } }
            }
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> setPlaybackDucked(true)
            AudioManager.AUDIOFOCUS_GAIN -> {
                setPlaybackDucked(false)
                activeAudioTrack?.let { runCatching { it.play() } }
                activeMediaPlayer?.let { runCatching { if (!it.isPlaying) it.start() } }
            }
        }
    }

    private fun requestSpeechAudioFocus(): Boolean {
        val am = audioManager ?: return true
        // Abandon any previous AudioFocusRequest before requesting a new one (L1)
        abandonSpeechAudioFocus()
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ASSISTANT)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build()
                )
                .setOnAudioFocusChangeListener(speechFocusListener)
                .build()
            activeFocusRequest = req
            am.requestAudioFocus(req) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        } else {
            @Suppress("DEPRECATION")
            am.requestAudioFocus(
                speechFocusListener,
                AudioManager.STREAM_MUSIC,
                AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK
            ) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        }
    }

    private fun abandonSpeechAudioFocus() {
        val am = audioManager ?: return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            activeFocusRequest?.let { req ->
                runCatching { am.abandonAudioFocusRequest(req) }
            }
            activeFocusRequest = null
        } else {
            @Suppress("DEPRECATION")
            am.abandonAudioFocus(speechFocusListener)
        }
    }

    private inner class PlaybackLipSyncTracker(
        private val track: AudioTrack,
        private val onEnergyPulse: (Float) -> Unit,
        private val onLipSyncFrame: (LipSyncFrame) -> Unit
    ) {
        private val windows = ConcurrentLinkedDeque<TimedLipSyncWindow>()
        private val trackerScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        private var pollJob: Job? = null

        @Volatile
        private var totalFramesWritten: Long = 0L

        @Volatile
        private var currentVisemes: List<Viseme> = emptyList()

        @Volatile
        private var visemeCursor: Int = 0

        @Volatile
        private var stopped: Boolean = false

        fun prepareUtteranceVisemes(chunkText: String) {
            currentVisemes = LipSyncEngine.textToVisemeSequence(chunkText)
            visemeCursor = 0
        }

        fun registerPcmChunk(pcmBytes: ByteArray) {
            val frames = (pcmBytes.size / 2).toLong()
            if (frames <= 0L) return
            val startFrame = totalFramesWritten
            val endFrame = startFrame + frames
            totalFramesWritten = endFrame

            // Split large PCM chunks (~2400+ frames = 100ms+) into 1600-byte (~33ms) acoustic windows
            val sliceBytes = 1600
            if (pcmBytes.size <= sliceBytes * 2) {
                val sample = LipSyncEngine.analyzePcm16Mono(pcmBytes)
                val v = nextViseme(sample.isVoicedSpeech)
                windows.addLast(TimedLipSyncWindow(startFrame, endFrame, sample, v))
            } else {
                var offset = 0
                var cursorFrame = startFrame
                while (offset < pcmBytes.size) {
                    val endOffset = minOf(offset + sliceBytes, pcmBytes.size)
                    val slice = pcmBytes.copyOfRange(offset, endOffset)
                    val sliceFrames = (slice.size / 2).toLong().coerceAtLeast(1L)
                    val sample = LipSyncEngine.analyzePcm16Mono(slice)
                    val v = nextViseme(sample.isVoicedSpeech)
                    windows.addLast(TimedLipSyncWindow(cursorFrame, cursorFrame + sliceFrames, sample, v))
                    cursorFrame += sliceFrames
                    offset = endOffset
                }
            }

            // Cap backlog cleanly for low-RAM safety
            while (windows.size > 400) {
                windows.pollFirst()
            }
        }

        private fun nextViseme(isVoiced: Boolean): Viseme {
            val list = currentVisemes
            if (list.isEmpty()) return if (isVoiced) Viseme.CONSONANT_OPEN else Viseme.REST
            if (!isVoiced) return Viseme.REST
            val v = list[visemeCursor % list.size]
            visemeCursor++
            return v
        }

        fun start() {
            if (pollJob != null) return
            stopped = false
            pollJob = trackerScope.launch {
                var lastIdleSent = false
                while (isActive && !stopped && !stopRequested) {
                    val headFrame = runCatching {
                        track.playbackHeadPosition.toLong() and 0xFFFFFFFFL
                    }.getOrDefault(0L)

                    while (true) {
                        val first = windows.peekFirst() ?: break
                        if (first.endFrame < headFrame) {
                            windows.pollFirst()
                        } else {
                            break
                        }
                    }

                    val active = windows.peekFirst()
                    if (active != null && headFrame >= active.startFrame - 480L) {
                        val frame = LipSyncEngine.buildLipSyncFrame(active.sample, active.viseme)
                        onLipSyncFrame(frame)
                        onEnergyPulse(frame.energy)
                        lastIdleSent = false
                    } else if (!lastIdleSent && totalFramesWritten > 0L && headFrame >= totalFramesWritten) {
                        onLipSyncFrame(LipSyncFrame())
                        onEnergyPulse(0f)
                        lastIdleSent = true
                    }
                    delay(40L)
                }
            }
        }

        suspend fun awaitDrainAndStop() {
            val deadlineMs = System.currentTimeMillis() + 3600L
            while (!stopRequested && !stopped && System.currentTimeMillis() < deadlineMs) {
                val headFrame = runCatching {
                    track.playbackHeadPosition.toLong() and 0xFFFFFFFFL
                }.getOrDefault(totalFramesWritten)
                if (headFrame >= totalFramesWritten || track.playState != AudioTrack.PLAYSTATE_PLAYING) {
                    break
                }
                delay(40L)
            }
            stopImmediate()
        }

        fun stopImmediate() {
            stopped = true
            pollJob?.cancel()
            pollJob = null
            trackerScope.cancel()
            windows.clear()
            onLipSyncFrame(LipSyncFrame())
            onEnergyPulse(0f)
        }
    }

    private fun mapHttpError(code: Int, fallbackLabel: String): String {
        return when (code) {
            401, 403 -> "Cartesia API কী সঠিক নয় বা অনুমতি নেই (HTTP $code)।"
            404 -> "উক্ত Voice ID-টি Cartesia অ্যাকাউন্টে পাওয়া যায়নি (HTTP 404)।"
            422 -> "ভয়েস ক্লোন/অডিও ফরম্যাট উপযুক্ত নয়। পরিষ্কার ৫-৩০ সেকেন্ডের WAV/MP3 ব্যবহার করুন (HTTP 422)।"
            429 -> "Cartesia অনুরোধ সীমা পূর্ণ হয়েছে, কিছুক্ষণ পর চেষ্টা করুন (HTTP 429)।"
            else -> "$fallbackLabel (HTTP $code)।"
        }
    }

    companion object {
        fun buildTtsJsonPayload(
            chunk: String,
            voiceId: String,
            modelId: String = "sonic-3",
            speed: Float = 1.0f,
            languageCode: String = "bn",
            container: String = "raw"
        ): String {
            return JSONObject().apply {
                put("model_id", modelId)
                put("transcript", chunk)
                put("voice", JSONObject().apply {
                    put("mode", "id")
                    put("id", voiceId)
                })
                put("output_format", JSONObject().apply {
                    put("container", container)
                    put("encoding", "pcm_s16le")
                    put("sample_rate", CARTESIA_SAMPLE_RATE)
                })
                put("language", languageCode)
                put("generation_config", JSONObject().apply {
                    put("speed", speed.coerceIn(0.75f, 1.25f).toDouble())
                    put("volume", 1.0)
                })
            }.toString()
        }

        private const val PREBUFFER_START_BYTES = 4800

        /**
         * Applies a gentle ~5ms linear fade-in ramp at PCM-16 start to avoid speaker click/pop (M4).
         */
        fun applyLinearFadeIn(pcmBytes: ByteArray, rampSamples: Int = 120) {
            val totalSamples = pcmBytes.size / 2
            val n = minOf(rampSamples, totalSamples)
            if (n <= 1) return
            for (s in 0 until n) {
                val idx = s * 2
                val lo = pcmBytes[idx].toInt() and 0xFF
                val hi = pcmBytes[idx + 1].toInt()
                val rawSample = ((hi shl 8) or lo).toShort().toInt()
                val gain = s.toFloat() / n.toFloat()
                val faded = (rawSample * gain).toInt().coerceIn(-32768, 32767)
                pcmBytes[idx] = (faded and 0xFF).toByte()
                pcmBytes[idx + 1] = ((faded shr 8) and 0xFF).toByte()
            }
        }

        fun extractSseErrorMessage(sseLine: String): String? {
            val raw = sseLine.removePrefix("data:").trim()
            if (raw.isBlank() || !raw.startsWith("{")) return null
            val typeMatch = Regex("\"type\"\\s*:\\s*\"([^\"]+)\"").find(raw)?.groupValues?.getOrNull(1)
            if (typeMatch != "error") return null
            return runCatching {
                val obj = JSONObject(raw)
                obj.optString("error").ifBlank { obj.optString("message") }.ifBlank { "অডিও স্ট্রিম ত্রুটি" }
            }.getOrDefault("অডিও স্ট্রিম ত্রুটি")
        }

        fun extractSseAudioBase64(sseLine: String): String? {
            val raw = sseLine.removePrefix("data:").trim()
            if (raw.isBlank() || raw == "[DONE]" || !raw.startsWith("{")) return null
            // Lightweight pure-Kotlin JSON lookup avoids heavy allocations per SSE chunk
            val typeMatch = Regex("\"type\"\\s*:\\s*\"([^\"]+)\"").find(raw)?.groupValues?.getOrNull(1)
            if (typeMatch == "done" || typeMatch == "error") return null
            val dataMatch = Regex("\"data\"\\s*:\\s*\"([A-Za-z0-9+/=\\r\\n]+)\"").find(raw)
            return dataMatch?.groupValues?.getOrNull(1)?.takeIf { it.isNotBlank() }
        }

        fun deduplicateAdjacentChunks(chunks: List<String>): List<String> {
            val out = mutableListOf<String>()
            for (c in chunks) {
                val trimmed = c.trim()
                if (trimmed.isBlank()) continue
                if (out.lastOrNull()?.equals(trimmed, ignoreCase = true) == true) continue
                out.add(trimmed)
            }
            return out
        }

        fun splitIntoSpeechChunks(text: String, maxChunkChars: Int = 260): List<String> {
            val clean = text.trim()
            if (clean.isEmpty()) return emptyList()
            if (clean.length <= maxChunkChars) return listOf(clean)

            val sentenceParts = clean.split(Regex("(?<=[।.!?\\n])\\s+"))
            val result = mutableListOf<String>()
            val current = StringBuilder()

            for (part in sentenceParts) {
                val trimmed = part.trim()
                if (trimmed.isEmpty()) continue
                if (trimmed.length > maxChunkChars) {
                    if (current.isNotEmpty()) {
                        result.add(current.toString().trim())
                        current.clear()
                    }
                    var idx = 0
                    while (idx < trimmed.length) {
                        val end = minOf(idx + maxChunkChars, trimmed.length)
                        val splitEnd = if (end < trimmed.length) {
                            val lastSpace = trimmed.lastIndexOf(' ', end)
                            if (lastSpace > idx + 40) lastSpace else end
                        } else end
                        result.add(trimmed.substring(idx, splitEnd).trim())
                        idx = splitEnd + if (splitEnd < trimmed.length && trimmed[splitEnd] == ' ') 1 else 0
                    }
                } else if (current.length + trimmed.length + 1 > maxChunkChars) {
                    if (current.isNotEmpty()) result.add(current.toString().trim())
                    current.clear()
                    current.append(trimmed)
                } else {
                    if (current.isNotEmpty()) current.append(' ')
                    current.append(trimmed)
                }
            }
            if (current.isNotEmpty()) result.add(current.toString().trim())
            return deduplicateAdjacentChunks(result)
        }

        fun computePcmRmsEnergy(pcmBytes: ByteArray): Float {
            if (pcmBytes.size < 2) return 0.3f
            var sumSq = 0.0
            var count = 0
            var i = 0
            while (i + 1 < pcmBytes.size) {
                val lo = pcmBytes[i].toInt() and 0xFF
                val hi = pcmBytes[i + 1].toInt()
                val sample = ((hi shl 8) or lo).toShort().toDouble() / 32768.0
                sumSq += sample * sample
                count++
                i += 4 // downsample 2x for ultra-low CPU on Nokia C30
            }
            if (count == 0) return 0.35f
            val rms = sqrt(sumSq / count).toFloat()
            return (0.28f + rms * 2.4f).coerceIn(0.28f, 1.0f)
        }

        fun findWavDataOffset(wavBytes: ByteArray): Int {
            if (wavBytes.size < 44) return 0
            if (wavBytes[0].toInt() != 'R'.code || wavBytes[1].toInt() != 'I'.code) return 0
            var pos = 12
            while (pos + 8 <= wavBytes.size) {
                val chunkId = String(wavBytes, pos, 4, Charsets.US_ASCII)
                val chunkSize = ((wavBytes[pos + 4].toInt() and 0xFF)) or
                    ((wavBytes[pos + 5].toInt() and 0xFF) shl 8) or
                    ((wavBytes[pos + 6].toInt() and 0xFF) shl 16) or
                    ((wavBytes[pos + 7].toInt() and 0xFF) shl 24)
                if (chunkId == "data") return pos + 8
                pos += 8 + chunkSize.coerceAtLeast(0)
            }
            return 44
        }

        fun readWavDurationSeconds(file: File): Float? {
            if (!file.name.endsWith(".wav", ignoreCase = true) || file.length() < 44L) return null
            return runCatching {
                RandomAccessFile(file, "r").use { raf ->
                    val header = ByteArray(44)
                    raf.readFully(header)
                    if (String(header, 0, 4, Charsets.US_ASCII) != "RIFF") return null
                    val byteRate = ((header[28].toInt() and 0xFF)) or
                        ((header[29].toInt() and 0xFF) shl 8) or
                        ((header[30].toInt() and 0xFF) shl 16) or
                        ((header[31].toInt() and 0xFF) shl 24)
                    if (byteRate <= 0) return null
                    val audioBytes = (file.length() - 44L).coerceAtLeast(0L)
                    audioBytes.toFloat() / byteRate.toFloat()
                }
            }.getOrNull()
        }

        fun parseVoicesJson(rawJson: String): List<CartesiaVoiceInfo> {
            return runCatching {
                val trimmed = rawJson.trim()
                val arr: JSONArray = when {
                    trimmed.startsWith("[") -> JSONArray(trimmed)
                    else -> {
                        val root = JSONObject(trimmed)
                        root.optJSONArray("data")
                            ?: root.optJSONArray("voices")
                            ?: JSONArray()
                    }
                }
                buildList {
                    for (i in 0 until arr.length()) {
                        val obj = arr.optJSONObject(i) ?: continue
                        parseVoiceObject(obj)?.let { add(it) }
                    }
                }
            }.getOrDefault(emptyList())
        }

        fun parseSingleVoiceJson(rawJson: String): CartesiaVoiceInfo? {
            return runCatching {
                parseVoiceObject(JSONObject(rawJson))
            }.getOrNull()
        }

        fun parseTtsModelsJson(rawJson: String): List<String> {
            return runCatching {
                val trimmed = rawJson.trim()
                val arr: JSONArray = when {
                    trimmed.startsWith("[") -> JSONArray(trimmed)
                    else -> {
                        val root = JSONObject(trimmed)
                        root.optJSONArray("data") ?: root.optJSONArray("models") ?: JSONArray()
                    }
                }
                buildList {
                    for (i in 0 until arr.length()) {
                        val obj = arr.optJSONObject(i)
                        val id = obj?.optString("id")?.ifBlank { obj.optString("name") }?.trim().orEmpty()
                        if (id.isNotBlank() && ("sonic" in id.lowercase() || "tts" in id.lowercase())) {
                            add(id)
                        }
                    }
                }.distinct()
            }.getOrDefault(emptyList())
        }

        private fun parseVoiceObject(obj: JSONObject): CartesiaVoiceInfo? {
            val voiceId = obj.optString("id").ifBlank { obj.optString("voice_id") }.trim()
            val name = obj.optString("name").trim()
            if (voiceId.isBlank() || name.isBlank()) return null
            val gender = obj.optString("gender").trim()
            val language = obj.optString("language").trim()
            val description = obj.optString("description").trim()
            val isOwner = obj.optBoolean("is_owner", false)
            return CartesiaVoiceInfo(
                voiceId = voiceId,
                name = name,
                gender = gender,
                language = language,
                description = description,
                isOwner = isOwner
            )
        }
    }
}
