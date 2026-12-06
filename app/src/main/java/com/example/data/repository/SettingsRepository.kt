package com.example.data.repository

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import org.json.JSONArray

private val Context.ayraDataStore: DataStore<Preferences> by preferencesDataStore(name = "ayra_settings")

enum class ResponseStyle(val label: String) {
    CONCISE("সংক্ষিপ্ত"),
    BALANCED("সুষম"),
    DETAILED("বিস্তারিত")
}

enum class AiProviderType(val label: String) {
    GEMINI("Google Gemini"),
    GROK("xAI Grok")
}

enum class LowEndModeOption(val label: String) {
    AUTO("স্বয়ংক্রিয়"),
    FORCE_LOW("হালকা অ্যানিমেশন (Nokia C30)"),
    STANDARD("পূর্ণ অ্যানিমেশন")
}

enum class LanguagePreference(val label: String, val code: String) {
    BENGALI("বাংলা (স্থায়ী ডিফল্ট)", "bn");

    companion object {
        @Suppress("UNUSED_PARAMETER")
        fun fromStoredCode(code: String?): LanguagePreference = BENGALI
    }
}

/**
 * Pure API-first settings model:
 * - Zero hardcoded AI API keys
 * - Zero hardcoded forced Gemini/Grok/Cartesia model IDs on fresh install
 * - Stores ONLY non-secret preferences & dynamically detected model metadata (never API keys)
 */
data class AyraSettings(
    val geminiModelId: String = "",
    val geminiModelDisplayName: String = "",
    val geminiAvailableModels: List<String> = emptyList(),
    val geminiConnectedMeta: Boolean = false,
    val primaryAiProvider: AiProviderType = AiProviderType.GEMINI,
    val fallbackAiProvider: AiProviderType? = AiProviderType.GROK,
    val grokEnabled: Boolean = false,
    val grokModelId: String = "",
    val grokAvailableModels: List<String> = emptyList(),
    val grokConnectedMeta: Boolean = false,
    val responseStyle: ResponseStyle = ResponseStyle.BALANCED,
    val languagePreference: LanguagePreference = LanguagePreference.BENGALI,
    val autoSpeakResponses: Boolean = true,
    val floatingOrbEnabled: Boolean = false,
    val screenAssistanceEnabled: Boolean = false,
    val notificationAccessEnabled: Boolean = false,
    val cloudSyncEnabled: Boolean = false,
    val realtimeDbUrl: String = "",
    val searchApiEndpoint: String = "",
    val searchApiKey: String = "",
    val searchEngineId: String = "",
    val userPreferredName: String = "",
    val onboardingCompleted: Boolean = false,
    val preferredVoiceName: String = "",
    val cartesiaDefaultVoiceId: String = "",
    val cartesiaDefaultVoiceName: String = "",
    val cartesiaTtsModelId: String = "",
    val cartesiaAvailableTtsModels: List<String> = emptyList(),
    val cartesiaConnectedMeta: Boolean = false,
    val customVoiceId: String = "",
    val customVoiceName: String = "",
    val isCustomVoiceActive: Boolean = false,
    val voiceSpeed: Float = 1.0f,
    val greetingEnabled: Boolean = true,
    val trustedWhatsAppSend: Boolean = false,
    val silentModeEnabled: Boolean = false,
    val proactiveScreenAwarenessEnabled: Boolean = false,
    val ambientListeningEnabled: Boolean = false,
    val heyAyraWakeWordEnabled: Boolean = false,
    val lowEndModeOption: LowEndModeOption = LowEndModeOption.AUTO
) {
    val assistantName: String get() = "AYRA AI"

    fun effectiveGeminiModelLabel(): String =
        geminiModelDisplayName.ifBlank { geminiModelId }.ifBlank { "সংযুক্ত নয়" }

    fun effectiveGrokModelLabel(): String =
        grokModelId.ifBlank { "সংযুক্ত নয়" }

    fun effectiveCartesiaVoiceId(): String =
        if (isCustomVoiceActive && customVoiceId.isNotBlank()) customVoiceId else cartesiaDefaultVoiceId

    fun effectiveCartesiaVoiceName(): String =
        if (isCustomVoiceActive && customVoiceId.isNotBlank()) {
            customVoiceName.ifBlank { customVoiceId }
        } else {
            cartesiaDefaultVoiceName
        }
}

class SettingsRepository(private val context: Context) {

    private object Keys {
        val GEMINI_MODEL_ID = stringPreferencesKey("detected_gemini_model_id")
        val GEMINI_MODEL_NAME = stringPreferencesKey("detected_gemini_model_name")
        val GEMINI_MODELS_JSON = stringPreferencesKey("detected_gemini_models_json")
        val GEMINI_CONNECTED = booleanPreferencesKey("gemini_connected_meta")

        val PRIMARY_PROVIDER = stringPreferencesKey("primary_ai_provider")
        val FALLBACK_PROVIDER = stringPreferencesKey("fallback_ai_provider")

        val GROK_ENABLED = booleanPreferencesKey("grok_enabled")
        val GROK_MODEL_ID = stringPreferencesKey("detected_grok_model_id")
        val GROK_MODELS_JSON = stringPreferencesKey("detected_grok_models_json")
        val GROK_CONNECTED = booleanPreferencesKey("grok_connected_meta")

        val RESPONSE_STYLE = stringPreferencesKey("response_style")
        val LANGUAGE_PREF = stringPreferencesKey("language_preference")
        val AUTO_SPEAK = booleanPreferencesKey("auto_speak_responses")
        val FLOATING_ORB = booleanPreferencesKey("floating_orb_enabled")
        val SCREEN_ASSIST = booleanPreferencesKey("screen_assistance_enabled")
        val NOTIF_ACCESS = booleanPreferencesKey("notification_access_enabled")
        val CLOUD_SYNC = booleanPreferencesKey("cloud_sync_enabled")
        val RTDB_URL = stringPreferencesKey("realtime_db_url")
        val SEARCH_ENDPOINT = stringPreferencesKey("search_api_endpoint")
        val SEARCH_API_KEY = stringPreferencesKey("search_api_key")
        val SEARCH_ENGINE_ID = stringPreferencesKey("search_api_engine_id")
        val USER_NAME = stringPreferencesKey("user_preferred_name")
        val ONBOARDING_DONE = booleanPreferencesKey("onboarding_completed")
        val PREFERRED_VOICE = stringPreferencesKey("preferred_voice_name")

        val CARTESIA_DEFAULT_VOICE_ID = stringPreferencesKey("cartesia_default_voice_id")
        val CARTESIA_DEFAULT_VOICE_NAME = stringPreferencesKey("cartesia_default_voice_name")
        val CARTESIA_TTS_MODEL_ID = stringPreferencesKey("cartesia_tts_model_id")
        val CARTESIA_MODELS_JSON = stringPreferencesKey("cartesia_tts_models_json")
        val CARTESIA_CONNECTED = booleanPreferencesKey("cartesia_connected_meta")

        val CUSTOM_VOICE_ID = stringPreferencesKey("custom_voice_id")
        val CUSTOM_VOICE_NAME = stringPreferencesKey("custom_voice_name")
        val IS_CUSTOM_VOICE_ACTIVE = booleanPreferencesKey("is_custom_voice_active")
        val VOICE_SPEED = floatPreferencesKey("voice_speed")
        val GREETING_ENABLED = booleanPreferencesKey("greeting_enabled")
        val TRUSTED_WHATSAPP_SEND = booleanPreferencesKey("trusted_whatsapp_send")
        val SILENT_MODE = booleanPreferencesKey("silent_mode_enabled")
        val PROACTIVE_SCREEN = booleanPreferencesKey("proactive_screen_awareness_enabled")
        val AMBIENT_LISTENING = booleanPreferencesKey("ambient_listening_enabled")
        val HEY_AYRA_WAKE = booleanPreferencesKey("hey_ayra_wake_word_enabled")
        val LOW_END_MODE = stringPreferencesKey("low_end_mode_option")
    }

    val settingsFlow: Flow<AyraSettings> = context.ayraDataStore.data.map { prefs ->
        val primaryProv = runCatching {
            AiProviderType.valueOf(prefs[Keys.PRIMARY_PROVIDER] ?: AiProviderType.GEMINI.name)
        }.getOrDefault(AiProviderType.GEMINI)

        val rawFallback = prefs[Keys.FALLBACK_PROVIDER]
        val fallbackProv = when (rawFallback) {
            "NONE" -> null
            null -> if (primaryProv == AiProviderType.GEMINI) AiProviderType.GROK else AiProviderType.GEMINI
            else -> runCatching { AiProviderType.valueOf(rawFallback) }.getOrNull()
        }

        val styleName = prefs[Keys.RESPONSE_STYLE] ?: ResponseStyle.BALANCED.name
        val style = runCatching { ResponseStyle.valueOf(styleName) }.getOrDefault(ResponseStyle.BALANCED)
        val lowEndName = prefs[Keys.LOW_END_MODE] ?: LowEndModeOption.AUTO.name
        val lowEndOpt = runCatching { LowEndModeOption.valueOf(lowEndName) }.getOrDefault(LowEndModeOption.AUTO)
        val savedName = prefs[Keys.USER_NAME].orEmpty().trim()
        val onboardingDone = prefs[Keys.ONBOARDING_DONE] ?: savedName.isNotBlank()

        AyraSettings(
            geminiModelId = prefs[Keys.GEMINI_MODEL_ID].orEmpty().trim(),
            geminiModelDisplayName = prefs[Keys.GEMINI_MODEL_NAME].orEmpty().trim(),
            geminiAvailableModels = decodeStringList(prefs[Keys.GEMINI_MODELS_JSON]),
            geminiConnectedMeta = prefs[Keys.GEMINI_CONNECTED] ?: false,
            primaryAiProvider = primaryProv,
            fallbackAiProvider = fallbackProv,
            grokEnabled = prefs[Keys.GROK_ENABLED] ?: false,
            grokModelId = prefs[Keys.GROK_MODEL_ID].orEmpty().trim(),
            grokAvailableModels = decodeStringList(prefs[Keys.GROK_MODELS_JSON]),
            grokConnectedMeta = prefs[Keys.GROK_CONNECTED] ?: false,
            responseStyle = style,
            languagePreference = LanguagePreference.BENGALI,
            autoSpeakResponses = prefs[Keys.AUTO_SPEAK] ?: true,
            floatingOrbEnabled = prefs[Keys.FLOATING_ORB] ?: false,
            screenAssistanceEnabled = prefs[Keys.SCREEN_ASSIST] ?: false,
            notificationAccessEnabled = prefs[Keys.NOTIF_ACCESS] ?: false,
            cloudSyncEnabled = prefs[Keys.CLOUD_SYNC] ?: false,
            realtimeDbUrl = prefs[Keys.RTDB_URL].orEmpty(),
            searchApiEndpoint = prefs[Keys.SEARCH_ENDPOINT].orEmpty(),
            searchApiKey = prefs[Keys.SEARCH_API_KEY].orEmpty(),
            searchEngineId = prefs[Keys.SEARCH_ENGINE_ID].orEmpty(),
            userPreferredName = savedName,
            onboardingCompleted = onboardingDone,
            preferredVoiceName = prefs[Keys.PREFERRED_VOICE].orEmpty(),
            cartesiaDefaultVoiceId = prefs[Keys.CARTESIA_DEFAULT_VOICE_ID].orEmpty(),
            cartesiaDefaultVoiceName = prefs[Keys.CARTESIA_DEFAULT_VOICE_NAME].orEmpty(),
            cartesiaTtsModelId = prefs[Keys.CARTESIA_TTS_MODEL_ID].orEmpty(),
            cartesiaAvailableTtsModels = decodeStringList(prefs[Keys.CARTESIA_MODELS_JSON]),
            cartesiaConnectedMeta = prefs[Keys.CARTESIA_CONNECTED] ?: false,
            customVoiceId = prefs[Keys.CUSTOM_VOICE_ID].orEmpty(),
            customVoiceName = prefs[Keys.CUSTOM_VOICE_NAME].orEmpty(),
            isCustomVoiceActive = prefs[Keys.IS_CUSTOM_VOICE_ACTIVE] ?: false,
            voiceSpeed = (prefs[Keys.VOICE_SPEED] ?: 1.0f).coerceIn(0.75f, 1.25f),
            greetingEnabled = prefs[Keys.GREETING_ENABLED] ?: true,
            trustedWhatsAppSend = prefs[Keys.TRUSTED_WHATSAPP_SEND] ?: false,
            silentModeEnabled = prefs[Keys.SILENT_MODE] ?: false,
            proactiveScreenAwarenessEnabled = prefs[Keys.PROACTIVE_SCREEN] ?: false,
            ambientListeningEnabled = prefs[Keys.AMBIENT_LISTENING] ?: false,
            heyAyraWakeWordEnabled = prefs[Keys.HEY_AYRA_WAKE] ?: false,
            lowEndModeOption = lowEndOpt
        )
    }

    suspend fun saveGeminiConnectionMetadata(
        selectedModelId: String,
        displayName: String,
        availableModels: List<String>,
        connected: Boolean
    ) {
        context.ayraDataStore.edit {
            it[Keys.GEMINI_MODEL_ID] = selectedModelId.trim()
            it[Keys.GEMINI_MODEL_NAME] = displayName.trim()
            it[Keys.GEMINI_MODELS_JSON] = encodeStringList(availableModels)
            it[Keys.GEMINI_CONNECTED] = connected
        }
    }

    suspend fun setSelectedGeminiModel(modelId: String, displayName: String = modelId) {
        context.ayraDataStore.edit {
            it[Keys.GEMINI_MODEL_ID] = modelId.trim()
            it[Keys.GEMINI_MODEL_NAME] = displayName.trim()
        }
    }

    suspend fun clearGeminiConnectionMetadata() {
        context.ayraDataStore.edit {
            it[Keys.GEMINI_MODEL_ID] = ""
            it[Keys.GEMINI_MODEL_NAME] = ""
            it[Keys.GEMINI_MODELS_JSON] = "[]"
            it[Keys.GEMINI_CONNECTED] = false
        }
    }

    suspend fun setPrimaryAiProvider(provider: AiProviderType) {
        context.ayraDataStore.edit { it[Keys.PRIMARY_PROVIDER] = provider.name }
    }

    suspend fun setFallbackAiProvider(provider: AiProviderType?) {
        context.ayraDataStore.edit { it[Keys.FALLBACK_PROVIDER] = provider?.name ?: "NONE" }
    }

    suspend fun setGrokEnabled(enabled: Boolean) {
        context.ayraDataStore.edit { it[Keys.GROK_ENABLED] = enabled }
    }

    suspend fun saveGrokConnectionMetadata(
        selectedModelId: String,
        availableModels: List<String>,
        connected: Boolean
    ) {
        context.ayraDataStore.edit {
            it[Keys.GROK_ENABLED] = connected
            it[Keys.GROK_MODEL_ID] = selectedModelId.trim()
            it[Keys.GROK_MODELS_JSON] = encodeStringList(availableModels)
            it[Keys.GROK_CONNECTED] = connected
        }
    }

    suspend fun setGrokModelId(modelId: String) {
        context.ayraDataStore.edit { it[Keys.GROK_MODEL_ID] = modelId.trim() }
    }

    suspend fun clearGrokConnectionMetadata() {
        context.ayraDataStore.edit {
            it[Keys.GROK_ENABLED] = false
            it[Keys.GROK_MODEL_ID] = ""
            it[Keys.GROK_MODELS_JSON] = "[]"
            it[Keys.GROK_CONNECTED] = false
        }
    }

    suspend fun saveCartesiaConnectionMetadata(
        voiceId: String,
        voiceName: String,
        ttsModelId: String,
        availableTtsModels: List<String>,
        connected: Boolean
    ) {
        context.ayraDataStore.edit {
            it[Keys.CARTESIA_DEFAULT_VOICE_ID] = voiceId.trim()
            it[Keys.CARTESIA_DEFAULT_VOICE_NAME] = voiceName.trim()
            it[Keys.CARTESIA_TTS_MODEL_ID] = ttsModelId.trim()
            it[Keys.CARTESIA_MODELS_JSON] = encodeStringList(availableTtsModels)
            it[Keys.CARTESIA_CONNECTED] = connected
        }
    }

    suspend fun clearCartesiaConnectionMetadata() {
        context.ayraDataStore.edit {
            it[Keys.CARTESIA_DEFAULT_VOICE_ID] = ""
            it[Keys.CARTESIA_DEFAULT_VOICE_NAME] = ""
            it[Keys.CARTESIA_TTS_MODEL_ID] = ""
            it[Keys.CARTESIA_MODELS_JSON] = "[]"
            it[Keys.CARTESIA_CONNECTED] = false
            it[Keys.IS_CUSTOM_VOICE_ACTIVE] = false
        }
    }

    suspend fun setResponseStyle(style: ResponseStyle) {
        context.ayraDataStore.edit { it[Keys.RESPONSE_STYLE] = style.name }
    }

    @Suppress("UNUSED_PARAMETER")
    suspend fun setLanguagePreference(pref: LanguagePreference) {
        context.ayraDataStore.edit { it[Keys.LANGUAGE_PREF] = LanguagePreference.BENGALI.code }
    }

    suspend fun setAutoSpeak(enabled: Boolean) {
        context.ayraDataStore.edit { it[Keys.AUTO_SPEAK] = enabled }
    }

    suspend fun setFloatingOrbEnabled(enabled: Boolean) {
        context.ayraDataStore.edit { it[Keys.FLOATING_ORB] = enabled }
    }

    suspend fun setScreenAssistanceEnabled(enabled: Boolean) {
        context.ayraDataStore.edit { it[Keys.SCREEN_ASSIST] = enabled }
    }

    suspend fun setNotificationAccessEnabled(enabled: Boolean) {
        context.ayraDataStore.edit { it[Keys.NOTIF_ACCESS] = enabled }
    }

    suspend fun setCloudSyncEnabled(enabled: Boolean) {
        context.ayraDataStore.edit { it[Keys.CLOUD_SYNC] = enabled }
    }

    suspend fun setRealtimeDbUrl(url: String) {
        context.ayraDataStore.edit { it[Keys.RTDB_URL] = url.trim() }
    }

    suspend fun setSearchConfig(endpoint: String, apiKey: String, engineId: String) {
        context.ayraDataStore.edit {
            it[Keys.SEARCH_ENDPOINT] = endpoint.trim()
            it[Keys.SEARCH_API_KEY] = apiKey.trim()
            it[Keys.SEARCH_ENGINE_ID] = engineId.trim()
        }
    }

    suspend fun setUserPreferredName(name: String) {
        val clean = name.trim()
        context.ayraDataStore.edit {
            it[Keys.USER_NAME] = clean
            if (clean.isNotBlank()) {
                it[Keys.ONBOARDING_DONE] = true
            }
        }
    }

    suspend fun completeOnboarding(name: String) {
        context.ayraDataStore.edit {
            it[Keys.USER_NAME] = name.trim()
            it[Keys.ONBOARDING_DONE] = true
        }
    }

    suspend fun setPreferredVoiceName(voiceName: String) {
        context.ayraDataStore.edit { it[Keys.PREFERRED_VOICE] = voiceName.trim() }
    }

    suspend fun setCartesiaDefaultVoice(voiceId: String, voiceName: String) {
        context.ayraDataStore.edit {
            it[Keys.CARTESIA_DEFAULT_VOICE_ID] = voiceId.trim()
            it[Keys.CARTESIA_DEFAULT_VOICE_NAME] = voiceName.trim()
        }
    }

    suspend fun setCartesiaTtsModelId(modelId: String) {
        context.ayraDataStore.edit { it[Keys.CARTESIA_TTS_MODEL_ID] = modelId.trim() }
    }

    suspend fun saveCustomVoice(voiceId: String, voiceName: String, activateImmediately: Boolean = true) {
        context.ayraDataStore.edit {
            it[Keys.CUSTOM_VOICE_ID] = voiceId.trim()
            it[Keys.CUSTOM_VOICE_NAME] = voiceName.trim()
            if (activateImmediately) {
                it[Keys.IS_CUSTOM_VOICE_ACTIVE] = true
            }
        }
    }

    suspend fun setUseCustomVoice(enabled: Boolean) {
        context.ayraDataStore.edit { it[Keys.IS_CUSTOM_VOICE_ACTIVE] = enabled }
    }

    suspend fun resetToDefaultVoice() {
        context.ayraDataStore.edit { it[Keys.IS_CUSTOM_VOICE_ACTIVE] = false }
    }

    suspend fun setVoiceSpeed(speed: Float) {
        context.ayraDataStore.edit { it[Keys.VOICE_SPEED] = speed.coerceIn(0.75f, 1.25f) }
    }

    suspend fun setGreetingEnabled(enabled: Boolean) {
        context.ayraDataStore.edit { it[Keys.GREETING_ENABLED] = enabled }
    }

    suspend fun setTrustedWhatsAppSend(enabled: Boolean) {
        context.ayraDataStore.edit { it[Keys.TRUSTED_WHATSAPP_SEND] = enabled }
    }

    suspend fun setSilentModeEnabled(enabled: Boolean) {
        context.ayraDataStore.edit { it[Keys.SILENT_MODE] = enabled }
    }

    suspend fun setProactiveScreenAwarenessEnabled(enabled: Boolean) {
        context.ayraDataStore.edit { it[Keys.PROACTIVE_SCREEN] = enabled }
    }

    suspend fun setAmbientListeningEnabled(enabled: Boolean) {
        context.ayraDataStore.edit { it[Keys.AMBIENT_LISTENING] = enabled }
    }

    suspend fun setHeyAyraWakeWordEnabled(enabled: Boolean) {
        context.ayraDataStore.edit { it[Keys.HEY_AYRA_WAKE] = enabled }
    }

    suspend fun setLowEndModeOption(option: LowEndModeOption) {
        context.ayraDataStore.edit { it[Keys.LOW_END_MODE] = option.name }
    }

    private fun encodeStringList(items: List<String>): String {
        val arr = JSONArray()
        items.distinct().forEach { if (it.isNotBlank()) arr.put(it) }
        return arr.toString()
    }

    private fun decodeStringList(raw: String?): List<String> {
        if (raw.isNullOrBlank()) return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val v = arr.optString(i).trim()
                    if (v.isNotBlank()) add(v)
                }
            }
        }.getOrDefault(emptyList())
    }

    companion object {
        fun buildPersonalizedGreeting(settings: AyraSettings): String {
            val name = settings.userPreferredName.trim()
            return if (name.isNotBlank()) {
                "হ্যালো $name, কেমন আছো? আমি তোমাকে কীভাবে সাহায্য করতে পারি বলো?"
            } else {
                "হ্যালো, কেমন আছো? আমি তোমাকে কীভাবে সাহায্য করতে পারি বলো?"
            }
        }
    }
}
