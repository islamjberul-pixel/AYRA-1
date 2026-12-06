package com.example.voice

import android.content.Context
import android.content.Intent
import android.media.AudioTrack
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.util.Log
import com.example.security.ApiKeyStore
import com.example.session.AssistantPhase
import com.example.session.AssistantSessionStateHolder
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

private const val TAG = "VoiceEngine"

enum class DetectedLanguage(val localeTag: String, val label: String) {
    BENGALI("bn-BD", "বাংলা"),
    BANGLISH("en-IN", "Banglish"),
    ENGLISH("en-US", "English")
}

data class VoiceOption(
    val name: String,
    val localeTag: String,
    val label: String
)

sealed interface NativeFemaleTtsStatus {
    data object Checking : NativeFemaleTtsStatus
    data class Available(val voiceName: String, val label: String) : NativeFemaleTtsStatus
    data object NoFemaleVoiceFound : NativeFemaleTtsStatus
    data object EngineUnavailable : NativeFemaleTtsStatus
}

sealed interface VoiceUiState {
    data object Idle : VoiceUiState
    data class Listening(val partialText: String = "", val rmsDb: Float = 0f) : VoiceUiState
    data class Speaking(val textPreview: String, val providerLabel: String = "Cartesia Sonic") : VoiceUiState
    data class Error(val message: String) : VoiceUiState
    data class Unavailable(val reason: String) : VoiceUiState
}

class VoiceEngine(
    private val context: Context,
    private val sessionState: AssistantSessionStateHolder? = null,
    apiKeyStore: ApiKeyStore? = null
) {

    private val engineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    val cartesiaClient = CartesiaTtsClient(context.applicationContext, apiKeyStore)
    val voiceRecorderHelper = VoiceRecorderHelper(context.applicationContext)

    private val _state = MutableStateFlow<VoiceUiState>(VoiceUiState.Idle)
    val state: StateFlow<VoiceUiState> = _state.asStateFlow()

    private val _ttsReady = MutableStateFlow(false)
    val ttsReady: StateFlow<Boolean> = _ttsReady.asStateFlow()

    private val _availableVoices = MutableStateFlow<List<VoiceOption>>(emptyList())
    val availableVoices: StateFlow<List<VoiceOption>> = _availableVoices.asStateFlow()

    private val _nativeFemaleStatus = MutableStateFlow<NativeFemaleTtsStatus>(NativeFemaleTtsStatus.Checking)
    val nativeFemaleStatus: StateFlow<NativeFemaleTtsStatus> = _nativeFemaleStatus.asStateFlow()

    val cartesiaStatus: StateFlow<CartesiaStatus> = cartesiaClient.status
    val cartesiaFemaleVoices: StateFlow<List<CartesiaVoiceInfo>> = cartesiaClient.femaleVoices
    val cartesiaDetectedModels: StateFlow<List<String>> = cartesiaClient.detectedModels
    val voiceCloneClipState: StateFlow<VoiceCloneClipState> = voiceRecorderHelper.clipState

    /**
     * Hook invoked right before SpeechRecognizer.startListening() so AmbientWakeAudioEngine
     * can cleanly release AudioRecord hardware without touching system volume settings.
     */
    var onBeforeStartListening: (suspend () -> Unit)? = null
    var onRecognitionEnded: (() -> Unit)? = null

    private var speechRecognizer: SpeechRecognizer? = null
    private var tts: TextToSpeech? = null
    private var onFinalSpeechResult: ((String, DetectedLanguage) -> Unit)? = null
    private val completionCallbacks = ConcurrentHashMap<String, () -> Unit>()
    private val utteranceTextMap = ConcurrentHashMap<String, String>()
    private var speakJob: Job? = null
    private var startListeningJob: Job? = null
    private var streamingQueueChannel: Channel<String>? = null
    private var streamingConsumerJob: Job? = null
    private var streamingAudioTrack: AudioTrack? = null

    @Volatile
    private var isRecognitionActive: Boolean = false
    private var activeLocaleTag: String = "bn-BD"
    private var retriedLocaleFallback: Boolean = false

    private var lastSpokenHash: Int = 0
    private var lastSpokenAtMs: Long = 0L

    val isSpeechRecognitionAvailable: Boolean
        get() = runCatching { SpeechRecognizer.isRecognitionAvailable(context) }.getOrDefault(false)

    val isCurrentlyListening: Boolean
        get() = isRecognitionActive || _state.value is VoiceUiState.Listening

    fun initializeTtsIfNeeded() {
        if (tts != null) return
        try {
            tts = TextToSpeech(context.applicationContext) { status ->
                if (status == TextToSpeech.SUCCESS) {
                    _ttsReady.value = true
                    refreshAvailableFemaleVoices()
                    tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                        override fun onStart(utteranceId: String?) {
                            sessionState?.pulseSpeakingEnergy(0.55f)
                        }

                        override fun onRangeStart(utteranceId: String?, start: Int, end: Int, frame: Int) {
                            val fullText = utteranceId?.let { utteranceTextMap[it] }.orEmpty()
                            if (fullText.isNotBlank()) {
                                val lipFrame = LipSyncEngine.buildFrameFromTtsRange(fullText, start, end)
                                sessionState?.pulseLipSyncFrame(lipFrame)
                            } else {
                                val wordSpan = (end - start).coerceIn(1, 14)
                                val energy = 0.35f + (wordSpan / 14f) * 0.65f
                                sessionState?.pulseSpeakingEnergy(energy)
                            }
                        }

                        override fun onDone(utteranceId: String?) {
                            utteranceId?.let { utteranceTextMap.remove(it) }
                            sessionState?.pulseLipSyncFrame(LipSyncFrame())
                            _state.update { current ->
                                if (current is VoiceUiState.Speaking) VoiceUiState.Idle else current
                            }
                            sessionState?.setIdle()
                            utteranceId?.let { completionCallbacks.remove(it)?.invoke() }
                        }

                        @Deprecated("Deprecated in Java")
                        override fun onError(utteranceId: String?) {
                            utteranceId?.let { utteranceTextMap.remove(it) }
                            sessionState?.pulseLipSyncFrame(LipSyncFrame())
                            _state.update { current ->
                                if (current is VoiceUiState.Speaking) VoiceUiState.Idle else current
                            }
                            sessionState?.setIdle()
                            utteranceId?.let { completionCallbacks.remove(it)?.invoke() }
                        }

                        override fun onError(utteranceId: String?, errorCode: Int) {
                            utteranceId?.let { utteranceTextMap.remove(it) }
                            sessionState?.pulseLipSyncFrame(LipSyncFrame())
                            _state.update { current ->
                                if (current is VoiceUiState.Speaking) VoiceUiState.Idle else current
                            }
                            sessionState?.setIdle()
                            utteranceId?.let { completionCallbacks.remove(it)?.invoke() }
                        }
                    })
                } else {
                    _ttsReady.value = false
                    _nativeFemaleStatus.value = NativeFemaleTtsStatus.EngineUnavailable
                    Log.w(TAG, "TextToSpeech initialization failed with status $status")
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "TTS creation failed", e)
            _ttsReady.value = false
            _nativeFemaleStatus.value = NativeFemaleTtsStatus.EngineUnavailable
        }
    }

    suspend fun connectCartesia(
        apiKeyOverride: String? = null,
        preferredVoiceId: String = "",
        preferredModelId: String = ""
    ): Result<CartesiaDetectionResult> {
        return cartesiaClient.connectAndAutoDetect(
            apiKeyOverride = apiKeyOverride,
            preferredVoiceId = preferredVoiceId,
            preferredModelId = preferredModelId
        )
    }

    fun disconnectCartesia() {
        cartesiaClient.disconnect()
    }

    suspend fun verifyCartesiaConnection(
        preferredVoiceId: String = "",
        preferredModelId: String = "",
        onVoiceSelected: ((CartesiaVoiceInfo) -> Unit)? = null
    ): Result<CartesiaVoiceInfo> {
        val result = cartesiaClient.verifyConnectionAndFetchFemaleVoices(
            preferredVoiceId = preferredVoiceId,
            preferredModelId = preferredModelId
        )
        result.onSuccess { chosen ->
            onVoiceSelected?.invoke(chosen)
        }
        return result
    }

    suspend fun verifyCustomVoiceId(voiceId: String): Result<CartesiaVoiceInfo> =
        cartesiaClient.verifyVoiceById(voiceId)

    suspend fun cloneVoice(audioFile: File, voiceName: String): Result<CartesiaVoiceInfo> =
        cartesiaClient.cloneVoiceFromFile(
            audioFile = audioFile,
            voiceName = voiceName,
            language = "bn"
        )

    private fun refreshAvailableFemaleVoices() {
        val engine = tts ?: return
        runCatching {
            val allVoices = engine.voices.orEmpty()
            val femaleOnly = allVoices
                .asSequence()
                .filter { voice ->
                    val lang = voice.locale.language.lowercase()
                    (lang == "bn" || lang == "en") &&
                        FemaleVoicePolicy.isAndroidTtsVoiceConfirmedFemale(voice.name, lang)
                }
                .distinctBy { it.name }
                .take(10)
                .mapIndexed { index, voice ->
                    val tag = voice.locale.toLanguageTag()
                    val langLabel = if (voice.locale.language == "bn") "বাংলা ফিমেল" else "মাল্টিলিঙ্গুয়াল ফিমেল"
                    VoiceOption(
                        name = voice.name,
                        localeTag = tag,
                        label = "$langLabel #${index + 1}"
                    )
                }
                .toList()
            _availableVoices.value = femaleOnly

            val best = FemaleVoicePolicy.selectBestNativeFemaleVoice(allVoices, "")
            _nativeFemaleStatus.value = if (best != null) {
                val label = if (best.locale.language == "bn") "বাংলা ফিমেল TTS প্রস্তুত" else "ইংরেজি/মাল্টিলিঙ্গুয়াল ফিমেল TTS প্রস্তুত"
                NativeFemaleTtsStatus.Available(best.name, label)
            } else {
                NativeFemaleTtsStatus.NoFemaleVoiceFound
            }
        }.onFailure {
            _nativeFemaleStatus.value = NativeFemaleTtsStatus.EngineUnavailable
        }
    }

    fun startListening(
        preferredLocaleTag: String = "bn-BD",
        onResult: (String, DetectedLanguage) -> Unit
    ) {
        if (isCurrentlyListening) {
            onFinalSpeechResult = onResult
            return
        }

        // Prevent mic & speaker feedback loop
        stopSpeaking()

        if (!isSpeechRecognitionAvailable) {
            val reason = "এই ডিভাইসে ভয়েস রেকগনিশন পাওয়া যায়নি। তবে 'লিখে বলুন' ট্যাব থেকে কথা বলতে পারবেন।"
            _state.value = VoiceUiState.Unavailable(reason)
            sessionState?.setError(reason)
            return
        }

        onFinalSpeechResult = onResult
        retriedLocaleFallback = false
        activeLocaleTag = preferredLocaleTag

        startListeningJob?.cancel()
        startListeningJob = engineScope.launch {
            runCatching { onBeforeStartListening?.invoke() }
            launchRecognizerInternal(preferredLocaleTag)
        }
    }

    private fun launchRecognizerInternal(localeTag: String) {
        try {
            activeLocaleTag = localeTag
            if (speechRecognizer == null) {
                speechRecognizer = SpeechRecognizer.createSpeechRecognizer(context).apply {
                    setRecognitionListener(createRecognitionListener())
                }
            }

            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, localeTag)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, localeTag)
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 3)
            }
            isRecognitionActive = true
            _state.value = VoiceUiState.Listening()
            sessionState?.setListening("", 0f)
            speechRecognizer?.startListening(intent)
        } catch (e: SecurityException) {
            isRecognitionActive = false
            destroyBrokenRecognizer()
            Log.e(TAG, "Missing microphone permission", e)
            val msg = "ভয়েস কমান্ড শুনতে মাইক্রোফোন অনুমতি প্রয়োজন।"
            _state.value = VoiceUiState.Error(msg)
            sessionState?.setError(msg)
            onRecognitionEnded?.invoke()
        } catch (e: Exception) {
            isRecognitionActive = false
            destroyBrokenRecognizer()
            Log.e(TAG, "Failed to start speech recognizer", e)
            val msg = "ভয়েস শোনা শুরু করা যায়নি।"
            _state.value = VoiceUiState.Error(msg)
            sessionState?.setError(msg)
            onRecognitionEnded?.invoke()
        }
    }

    private fun destroyBrokenRecognizer() {
        runCatching { speechRecognizer?.destroy() }
        speechRecognizer = null
    }

    fun stopListening() {
        startListeningJob?.cancel()
        startListeningJob = null

        // Guard: NEVER call SpeechRecognizer.stopListening() while idle (prevents repeated mic beep/chime!)
        val wasListening = isRecognitionActive || _state.value is VoiceUiState.Listening
        if (!wasListening) {
            return
        }

        isRecognitionActive = false
        runCatching {
            speechRecognizer?.stopListening()
        }
        _state.update { current ->
            if (current is VoiceUiState.Listening) VoiceUiState.Idle else current
        }
        if (sessionState?.snapshot?.value?.phase == AssistantPhase.LISTENING) {
            sessionState.setIdle()
        }
        onRecognitionEnded?.invoke()
    }

    fun speak(
        text: String,
        languageTag: String = "bn",
        preferredVoiceName: String = "",
        preferredCartesiaVoiceId: String = "",
        ttsModelId: String = "",
        isCustomVoiceActive: Boolean = false,
        speechSpeed: Float = 1.0f,
        allowRepeat: Boolean = false,
        onCartesiaDefaultResolved: ((CartesiaVoiceInfo) -> Unit)? = null,
        onComplete: (() -> Unit)? = null
    ) {
        val cleanText = sanitizeSpeechText(text)
        if (cleanText.isBlank()) {
            onComplete?.invoke()
            return
        }

        val now = System.currentTimeMillis()
        val hash = cleanText.hashCode()
        if (!allowRepeat && hash == lastSpokenHash && (now - lastSpokenAtMs) < 1500L) {
            onComplete?.invoke()
            return
        }
        lastSpokenHash = hash
        lastSpokenAtMs = now

        // Never listen while speaking, and never overlap two speech outputs
        if (isCurrentlyListening) {
            stopListening()
        }
        stopSpeaking()
        initializeTtsIfNeeded()

        val preview = cleanText.take(80)

        speakJob = engineScope.launch {
            try {
                // 1. Try Cartesia Sonic AI Voice first (only if user configured Cartesia API Key)
                if (cartesiaClient.isConfigured()) {
                    var targetVoiceId = preferredCartesiaVoiceId.trim()
                    var usingCustom = isCustomVoiceActive && targetVoiceId.isNotBlank()

                    if (targetVoiceId.isBlank()) {
                        val fetched = cartesiaClient.verifyConnectionAndFetchFemaleVoices(
                            preferredModelId = ttsModelId
                        )
                        fetched.onSuccess { info ->
                            targetVoiceId = info.voiceId
                            usingCustom = false
                            onCartesiaDefaultResolved?.invoke(info)
                        }
                    }

                    if (targetVoiceId.isNotBlank()) {
                        val label = if (usingCustom) "Cartesia ক্লোন ভয়েস" else "Cartesia Sonic ফিমেল"
                        _state.value = VoiceUiState.Speaking(preview, providerLabel = label)
                        sessionState?.setSpeaking(cleanText, 0.55f)

                        val streamRes = cartesiaClient.streamSpeak(
                            text = cleanText,
                            voiceId = targetVoiceId,
                            ttsModelId = ttsModelId,
                            speed = speechSpeed,
                            languageCode = languageTag,
                            isCustomVoice = usingCustom,
                            onEnergyPulse = { energy -> sessionState?.pulseSpeakingEnergy(energy) },
                            onLipSyncFrame = { frame -> sessionState?.pulseLipSyncFrame(frame) }
                        )
                        if (streamRes.isSuccess) {
                            sessionState?.pulseLipSyncFrame(LipSyncFrame())
                            _state.update { if (it is VoiceUiState.Speaking) VoiceUiState.Idle else it }
                            sessionState?.setIdle()
                            onComplete?.invoke()
                            return@launch
                        }
                    }
                }

                // 2. Offline / fallback strictly to Native Android Female TTS (NEVER Male voice!)
                speakWithNativeFemaleFallback(
                    cleanText = cleanText,
                    preview = preview,
                    preferredVoiceName = preferredVoiceName,
                    speechSpeed = speechSpeed,
                    onComplete = onComplete
                )
            } catch (_: CancellationException) {
                sessionState?.pulseLipSyncFrame(LipSyncFrame())
                _state.update { if (it is VoiceUiState.Speaking) VoiceUiState.Idle else it }
                if (sessionState?.snapshot?.value?.phase == AssistantPhase.SPEAKING) {
                    sessionState.setIdle()
                }
            } catch (e: Exception) {
                Log.w(TAG, "Unexpected speak error", e)
                sessionState?.pulseLipSyncFrame(LipSyncFrame())
                _state.update { if (it is VoiceUiState.Speaking) VoiceUiState.Idle else it }
                sessionState?.setIdle()
                onComplete?.invoke()
            }
        }
    }

    private fun speakWithNativeFemaleFallback(
        cleanText: String,
        preview: String,
        preferredVoiceName: String,
        speechSpeed: Float,
        onComplete: (() -> Unit)?
    ) {
        val engine = tts
        if (engine == null || !_ttsReady.value) {
            val msg = "ফিমেল ভয়েস ইঞ্জিন এখনো প্রস্তুত নয়।"
            _state.value = VoiceUiState.Unavailable(msg)
            sessionState?.setIdle()
            onComplete?.invoke()
            return
        }

        val femaleVoice = FemaleVoicePolicy.selectBestNativeFemaleVoice(engine.voices, preferredVoiceName)
        if (femaleVoice == null) {
            val msg = "ফিমেল ভয়েস বর্তমানে পাওয়া যাচ্ছে না (Cartesia AI বা ফিমেল সিস্টেম ভয়েস অনুপস্থিত)।"
            _nativeFemaleStatus.value = NativeFemaleTtsStatus.NoFemaleVoiceFound
            _state.value = VoiceUiState.Unavailable(msg)
            sessionState?.setIdle()
            onComplete?.invoke()
            return
        }

        runCatching {
            engine.voice = femaleVoice
            engine.setSpeechRate(speechSpeed.coerceIn(0.75f, 1.25f))
        }

        _state.value = VoiceUiState.Speaking(preview, providerLabel = "অফলাইন ফিমেল TTS")
        sessionState?.setSpeaking(cleanText, 0.55f)
        val utteranceId = UUID.randomUUID().toString()
        utteranceTextMap[utteranceId] = cleanText
        if (onComplete != null) {
            completionCallbacks[utteranceId] = onComplete
        }
        val result = engine.speak(cleanText, TextToSpeech.QUEUE_FLUSH, null, utteranceId)
        if (result == TextToSpeech.ERROR) {
            utteranceTextMap.remove(utteranceId)
            completionCallbacks.remove(utteranceId)
            sessionState?.pulseLipSyncFrame(LipSyncFrame())
            _state.value = VoiceUiState.Idle
            sessionState?.setIdle()
            onComplete?.invoke()
        }
    }

    fun beginStreamingSpeechSession(
        languageTag: String = "bn",
        preferredVoiceName: String = "",
        preferredCartesiaVoiceId: String = "",
        ttsModelId: String = "",
        isCustomVoiceActive: Boolean = false,
        speechSpeed: Float = 1.0f,
        onCartesiaDefaultResolved: ((CartesiaVoiceInfo) -> Unit)? = null
    ) {
        if (isCurrentlyListening) {
            stopListening()
        }
        stopSpeaking()
        initializeTtsIfNeeded()

        val channel = Channel<String>(Channel.UNLIMITED)
        streamingQueueChannel = channel

        streamingConsumerJob = engineScope.launch {
            var resolvedCartesiaId = preferredCartesiaVoiceId.trim()
            var usingCustom = isCustomVoiceActive && resolvedCartesiaId.isNotBlank()
            var cartesiaAvailable = cartesiaClient.isConfigured()
            var openTrack: AudioTrack? = null
            var nativeFirstSentence = true

            try {
                if (cartesiaAvailable && resolvedCartesiaId.isBlank()) {
                    cartesiaClient.verifyConnectionAndFetchFemaleVoices(
                        preferredModelId = ttsModelId
                    ).onSuccess { info ->
                        resolvedCartesiaId = info.voiceId
                        usingCustom = false
                        onCartesiaDefaultResolved?.invoke(info)
                    }.onFailure {
                        cartesiaAvailable = false
                    }
                }

                for (rawSentence in channel) {
                    val clean = sanitizeSpeechText(rawSentence)
                    if (clean.isBlank()) continue
                    val preview = clean.take(80)

                    var spokenViaCartesia = false
                    if (cartesiaAvailable && resolvedCartesiaId.isNotBlank()) {
                        if (openTrack == null) {
                            openTrack = cartesiaClient.beginStreamingAudioSession(
                                onEnergyPulse = { energy -> sessionState?.pulseSpeakingEnergy(energy) },
                                onLipSyncFrame = { frame -> sessionState?.pulseLipSyncFrame(frame) }
                            )
                            streamingAudioTrack = openTrack
                        }
                        val track = openTrack
                        if (track != null) {
                            val label = if (usingCustom) "Cartesia ক্লোন ভয়েস" else "Cartesia Sonic ফিমেল"
                            _state.value = VoiceUiState.Speaking(preview, providerLabel = label)
                            sessionState?.setSpeaking(clean, 0.55f)
                            val chunkRes = cartesiaClient.streamChunkIntoOpenTrack(
                                track = track,
                                text = clean,
                                voiceId = resolvedCartesiaId,
                                ttsModelId = ttsModelId,
                                speed = speechSpeed,
                                languageCode = languageTag,
                                isCustomVoice = usingCustom,
                                onEnergyPulse = { energy -> sessionState?.pulseSpeakingEnergy(energy) },
                                onLipSyncFrame = { frame -> sessionState?.pulseLipSyncFrame(frame) }
                            )
                            if (chunkRes.isSuccess) {
                                spokenViaCartesia = true
                            } else {
                                cartesiaAvailable = false
                                cartesiaClient.finishStreamingAudioSession(openTrack)
                                openTrack = null
                                streamingAudioTrack = null
                            }
                        } else {
                            cartesiaAvailable = false
                        }
                    }

                    if (!spokenViaCartesia) {
                        val queueMode = if (nativeFirstSentence) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD
                        nativeFirstSentence = false
                        speakWithNativeFemaleQueue(
                            cleanText = clean,
                            preview = preview,
                            preferredVoiceName = preferredVoiceName,
                            speechSpeed = speechSpeed,
                            queueMode = queueMode
                        )
                    }
                }
            } catch (_: CancellationException) {
                // Interrupted intentionally
            } finally {
                cartesiaClient.finishStreamingAudioSession(openTrack)
                streamingAudioTrack = null
                sessionState?.pulseLipSyncFrame(LipSyncFrame())
                _state.update { if (it is VoiceUiState.Speaking) VoiceUiState.Idle else it }
                if (sessionState?.snapshot?.value?.phase == AssistantPhase.SPEAKING) {
                    sessionState.setIdle()
                }
            }
        }
    }

    fun enqueueStreamingSentence(sentence: String) {
        val clean = sanitizeSpeechText(sentence)
        if (clean.isNotBlank()) {
            streamingQueueChannel?.trySend(clean)
        }
    }

    suspend fun finishStreamingSpeechSession() {
        streamingQueueChannel?.close()
        streamingConsumerJob?.join()
        streamingQueueChannel = null
        streamingConsumerJob = null
    }

    private fun speakWithNativeFemaleQueue(
        cleanText: String,
        preview: String,
        preferredVoiceName: String,
        speechSpeed: Float,
        queueMode: Int
    ) {
        val engine = tts ?: return
        if (!_ttsReady.value) return
        val femaleVoice = FemaleVoicePolicy.selectBestNativeFemaleVoice(engine.voices, preferredVoiceName)
            ?: return
        runCatching {
            engine.voice = femaleVoice
            engine.setSpeechRate(speechSpeed.coerceIn(0.75f, 1.25f))
        }
        val uid = UUID.randomUUID().toString()
        utteranceTextMap[uid] = cleanText
        _state.value = VoiceUiState.Speaking(preview, providerLabel = "অফলাইন ফিমেল TTS")
        sessionState?.setSpeaking(cleanText, 0.55f)
        engine.speak(cleanText, queueMode, null, uid)
    }

    private fun sanitizeSpeechText(raw: String): String {
        return normalizeBrandPronunciation(raw)
            .replace("```", " ")
            .replace("**", "")
            .replace("##", "")
            .replace(Regex("\\s+"), " ")
            .trim()
    }

    fun stopSpeaking() {
        streamingQueueChannel?.close()
        streamingQueueChannel = null
        streamingConsumerJob?.cancel()
        streamingConsumerJob = null
        streamingAudioTrack = null

        speakJob?.cancel()
        speakJob = null
        completionCallbacks.clear()
        utteranceTextMap.clear()
        cartesiaClient.stopPlayback()
        runCatching {
            tts?.stop()
        }
        sessionState?.pulseLipSyncFrame(LipSyncFrame())
        _state.update { current ->
            if (current is VoiceUiState.Speaking) VoiceUiState.Idle else current
        }
        if (sessionState?.snapshot?.value?.phase == AssistantPhase.SPEAKING) {
            sessionState.setIdle()
        }
    }

    fun clearError() {
        _state.update { current ->
            if (current is VoiceUiState.Error || current is VoiceUiState.Unavailable) VoiceUiState.Idle else current
        }
        if (sessionState?.snapshot?.value?.phase == AssistantPhase.ERROR) {
            sessionState.setIdle()
        }
    }

    private fun createRecognitionListener() = object : RecognitionListener {
        override fun onReadyForSpeech(params: Bundle?) {
            isRecognitionActive = true
            _state.value = VoiceUiState.Listening()
            sessionState?.setListening("", 0f)
        }

        override fun onBeginningOfSpeech() {}

        override fun onRmsChanged(rmsdB: Float) {
            val currentPartial = (_state.value as? VoiceUiState.Listening)?.partialText.orEmpty()
            _state.update { current ->
                if (current is VoiceUiState.Listening) current.copy(rmsDb = rmsdB) else current
            }
            sessionState?.setListening(currentPartial, rmsdB)
        }

        override fun onBufferReceived(buffer: ByteArray?) {}

        override fun onEndOfSpeech() {
            isRecognitionActive = false
        }

        override fun onError(error: Int) {
            isRecognitionActive = false
            val needsRecognizerReset = error == SpeechRecognizer.ERROR_AUDIO ||
                error == SpeechRecognizer.ERROR_CLIENT ||
                error == SpeechRecognizer.ERROR_RECOGNIZER_BUSY ||
                error == SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED ||
                error == SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE

            if (needsRecognizerReset) {
                destroyBrokenRecognizer()
            }

            if (!retriedLocaleFallback &&
                activeLocaleTag == "bn-BD" &&
                (error == SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED ||
                    error == SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE)
            ) {
                retriedLocaleFallback = true
                Log.i(TAG, "bn-BD unavailable on device recognizer; retrying once with bn-IN")
                launchRecognizerInternal("bn-IN")
                return
            }

            val message = when (error) {
                SpeechRecognizer.ERROR_AUDIO -> "অডিও রেকর্ডিং সমস্যা হয়েছে।"
                SpeechRecognizer.ERROR_CLIENT -> "ভয়েস শোনা বন্ধ হয়েছে।"
                SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "মাইক্রোফোন অনুমতি প্রয়োজন।"
                SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT ->
                    "ভয়েস বুঝতে ইন্টারনেট বা অফলাইন ভয়েস প্যাক প্রয়োজন।"
                SpeechRecognizer.ERROR_NO_MATCH -> "ঠিক বুঝতে পারিনি। মাইক ট্যাপ করে আবার বলো।"
                SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> "ভয়েস সিস্টেম ব্যস্ত আছে, একটু পরে চেষ্টা করো।"
                SpeechRecognizer.ERROR_SERVER -> "ভয়েস সার্ভার পাওয়া যাচ্ছে না।"
                SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "কোনো কথা শোনা যায়নি।"
                SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED, SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE ->
                    "এই ডিভাইসে বাংলা ভয়েস প্যাক পাওয়া যায়নি।"
                else -> "ভয়েস ইনপুট ত্রুটি ($error)।"
            }
            Log.w(TAG, "SpeechRecognizer error $error: $message")
            if (error == SpeechRecognizer.ERROR_CLIENT) {
                _state.value = VoiceUiState.Idle
                sessionState?.setIdle()
            } else {
                _state.value = VoiceUiState.Error(message)
                sessionState?.setError(message)
            }
            onRecognitionEnded?.invoke()
        }

        override fun onResults(results: Bundle?) {
            isRecognitionActive = false
            val matches = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
            val best = matches?.firstOrNull()?.trim().orEmpty()
            _state.value = VoiceUiState.Idle
            sessionState?.setIdle()
            onRecognitionEnded?.invoke()
            if (best.isNotBlank()) {
                val lang = detectLanguage(best)
                onFinalSpeechResult?.invoke(best, lang)
            }
        }

        override fun onPartialResults(partialResults: Bundle?) {
            val partial = partialResults
                ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                ?.firstOrNull()
                ?.trim()
                .orEmpty()
            if (partial.isNotBlank()) {
                val lastRms = (_state.value as? VoiceUiState.Listening)?.rmsDb ?: 0f
                _state.value = VoiceUiState.Listening(partialText = partial, rmsDb = lastRms)
                sessionState?.setListening(partial, lastRms)
            }
        }

        override fun onEvent(eventType: Int, params: Bundle?) {}
    }

    fun release() {
        startListeningJob?.cancel()
        startListeningJob = null
        isRecognitionActive = false
        stopSpeaking()
        voiceRecorderHelper.release()
        engineScope.cancel()
        destroyBrokenRecognizer()
        runCatching {
            tts?.stop()
            tts?.shutdown()
        }
        tts = null
        _ttsReady.value = false
        _state.value = VoiceUiState.Idle
        sessionState?.endSession()
    }

    companion object {
        private val BENGALI_SCRIPT_REGEX = Regex("[\\u0980-\\u09FF]")
        private val BANGLISH_WORDS = setOf(
            "amar", "ami", "tumi", "tomar", "apni", "koro", "kore", "korbo", "kemon",
            "ki", "kothay", "kobe", "ache", "acho", "chai", "dew", "dao", "bolo", "bolen",
            "khulo", "kholo", "khule", "dekhao", "pathao", "mone", "rakho", "bhalo", "valo",
            "hobe", "na", "eta", "ota", "kal", "ajke", "ekhon", "sokal", "rat", "ke", "jonno"
        )

        private val AYRA_AI_SPOKEN_REGEX = Regex("\\bAYRA\\s+AI\\b", RegexOption.IGNORE_CASE)
        private val AYRA_SPOKEN_REGEX = Regex("\\bAYRA\\b", RegexOption.IGNORE_CASE)
        private val AYRA_BAD_BENGALI_REGEX = Regex(
            "(এ\\s*[ওযয়][া]?\\s*ই\\s*আর\\s*এ|এ\\s*আই\\s*আ[ই]?রা|এ\\s*ওয়াই\\s*আইরা|এ\\s*ওয়াই\\s*আর\\s*এ)"
        )

        fun normalizeBrandPronunciation(text: String): String {
            return text
                .replace(AYRA_AI_SPOKEN_REGEX, "আয়রা")
                .replace(AYRA_SPOKEN_REGEX, "আয়রা")
                .replace(AYRA_BAD_BENGALI_REGEX, "আয়রা")
                .replace("আয়রা", "আয়রা")
        }

        fun detectLanguage(input: String): DetectedLanguage {
            if (BENGALI_SCRIPT_REGEX.containsMatchIn(input)) {
                return DetectedLanguage.BENGALI
            }
            val tokens = input.lowercase()
                .split(Regex("[^a-zA-Z0-9]+"))
                .filter { it.isNotBlank() }
            val banglishHits = tokens.count { it in BANGLISH_WORDS }
            return if (banglishHits >= 1) DetectedLanguage.BANGLISH else DetectedLanguage.ENGLISH
        }
    }
}
