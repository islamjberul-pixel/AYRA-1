package com.example.data.repository

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.ai.OptionalAiProtocol
import com.example.ai.OptionalProviderPreset
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import org.json.JSONArray

private val Context.ayraDataStore: DataStore<Preferences> by preferencesDataStore(name = "ayra_settings")

enum class ResponseStyle(val label: String) {
    CONCISE("সংক্ষিপ্ত"),
    BALANCED("সুষম"),
    DETAILED("বিস্তারিত")
}

enum class AiProviderType(
    val label: String,
    val officialBaseUrl: String = "",
    val apiKeyDocsUrl: String = ""
) {
    GEMINI(
        label = "Gemini",
        officialBaseUrl = "https://generativelanguage.googleapis.com/v1beta",
        apiKeyDocsUrl = "https://aistudio.google.com/app/apikey"
    ),
    GROQ(
        label = "Groq",
        officialBaseUrl = "https://api.groq.com/openai/v1",
        apiKeyDocsUrl = "https://console.groq.com/keys"
    ),
    OPENROUTER(
        label = "OpenRouter",
        officialBaseUrl = "https://openrouter.ai/api/v1",
        apiKeyDocsUrl = "https://openrouter.ai/keys"
    ),
    AIMLAPI(
        label = "AIMLAPI",
        officialBaseUrl = "https://api.aimlapi.com/v1",
        apiKeyDocsUrl = "https://aimlapi.com/"
    ),
    OPENAI(
        label = "OpenAI",
        officialBaseUrl = "https://api.openai.com/v1",
        apiKeyDocsUrl = "https://platform.openai.com/api-keys"
    ),
    ZAI(
        label = "Z.AI (GLM)",
        officialBaseUrl = "https://api.z.ai/api/paas/v4",
        apiKeyDocsUrl = "https://z.ai/manage-apikey/apikey"
    ),
    OPTIONAL(
        label = "Custom / Optional AI",
        officialBaseUrl = "",
        apiKeyDocsUrl = ""
    );

    companion object {
        val DEDICATED_SIX: List<AiProviderType> = listOf(GEMINI, GROQ, OPENROUTER, AIMLAPI, OPENAI, ZAI)
    }
}

enum class AiRoutingMode(val label: String) {
    AUTOMATIC("স্বয়ংক্রিয় (Quality + Reliability)"),
    MANUAL("ম্যানুয়াল Priority")
}

enum class LowEndModeOption(val label: String) {
    AUTO("স্বয়ংক্রিয়"),
    FORCE_LOW("হালকা অ্যানিমেশন (Nokia C30)"),
    STANDARD("পূর্ণ অ্যানিমেশন")
}

enum class InterruptPolicy(val label: String) {
    EXPLICIT_STOP_ONLY("শুধু 'থামো/Stop' বললে থামবে (প্রস্তাবিত)"),
    ANY_SPEECH_INTERRUPTS("যেকোনো কথা বললেই ব্রেক করবে")
}

enum class TtsProviderType(val label: String) {
    CARTESIA("Cartesia AI"),
    ELEVENLABS("ElevenLabs")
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
 * - Zero hardcoded forced model IDs on fresh install
 * - Stores ONLY non-secret preferences & dynamically detected model metadata (never API keys)
 * - Supports 6 dedicated AI providers (Gemini, Groq, OpenRouter, AIMLAPI, OpenAI, Z.AI) + Custom Optional AI
 * - Preserves Cartesia Voice settings untouched
 */
data class AyraSettings(
    val geminiEnabled: Boolean = true,
    val geminiModelId: String = "",
    val geminiModelDisplayName: String = "",
    val geminiAvailableModels: List<String> = emptyList(),
    val geminiConnectedMeta: Boolean = false,
    val primaryAiProvider: AiProviderType = AiProviderType.GEMINI,
    val fallbackAiProvider: AiProviderType? = AiProviderType.GROQ,
    val aiRoutingMode: AiRoutingMode = AiRoutingMode.AUTOMATIC,
    val manualPriorityOrder: List<AiProviderType> = AiProviderType.DEDICATED_SIX,
    val groqEnabled: Boolean = false,
    val groqModelId: String = "",
    val groqAvailableModels: List<String> = emptyList(),
    val groqConnectedMeta: Boolean = false,
    val openRouterEnabled: Boolean = false,
    val openRouterModelId: String = "",
    val openRouterSecondaryModelId: String = "",
    val openRouterBackupModelId: String = "",
    val openRouterAvailableModels: List<String> = emptyList(),
    val openRouterFreeModels: List<String> = emptyList(),
    val openRouterPaidSwitchApproved: Boolean = false,
    val openRouterConnectedMeta: Boolean = false,
    val openRouterBackupKeyEnabled: Boolean = false,
    val openRouterBackupKeyModelId: String = "",
    val openRouterBackupKeyAvailableModels: List<String> = emptyList(),
    val openRouterBackupKeyFreeModels: List<String> = emptyList(),
    val openRouterBackupKeyPaidSwitchApproved: Boolean = false,
    val openRouterBackupKeyConnectedMeta: Boolean = false,
    val aimlApiEnabled: Boolean = false,
    val aimlApiModelId: String = "",
    val aimlApiAvailableModels: List<String> = emptyList(),
    val aimlApiConnectedMeta: Boolean = false,
    val openAiEnabled: Boolean = false,
    val openAiModelId: String = "",
    val openAiAvailableModels: List<String> = emptyList(),
    val openAiConnectedMeta: Boolean = false,
    val zAiEnabled: Boolean = false,
    val zAiModelId: String = "",
    val zAiAvailableModels: List<String> = emptyList(),
    val zAiConnectedMeta: Boolean = false,
    val optionalEnabled: Boolean = false,
    val optionalProviderPreset: OptionalProviderPreset = OptionalProviderPreset.OPENAI_OFFICIAL,
    val optionalProviderName: String = "",
    val optionalBaseUrl: String = "",
    val optionalProtocol: OptionalAiProtocol = OptionalAiProtocol.OPENAI_COMPATIBLE,
    val optionalModelId: String = "",
    val optionalAvailableModels: List<String> = emptyList(),
    val optionalModelsApiSupported: Boolean = true,
    val optionalConnectedMeta: Boolean = false,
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
    val ttsProviderType: TtsProviderType = TtsProviderType.CARTESIA,
    val elevenLabsEnabled: Boolean = false,
    val elevenLabsVoiceId: String = "",
    val elevenLabsVoiceName: String = "",
    val elevenLabsModelId: String = "eleven_multilingual_v2",
    val elevenLabsConnectedMeta: Boolean = false,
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
    val lowEndModeOption: LowEndModeOption = LowEndModeOption.AUTO,
    val interruptPolicy: InterruptPolicy = InterruptPolicy.ANY_SPEECH_INTERRUPTS
) {
    val assistantName: String get() = "AYRA AI"

    fun effectiveGeminiModelLabel(): String =
        geminiModelDisplayName.ifBlank { geminiModelId }.ifBlank { "সংযুক্ত নয়" }

    fun effectiveGroqModelLabel(): String =
        groqModelId.ifBlank { "সংযুক্ত নয়" }

    fun effectiveOpenRouterModelLabel(): String =
        openRouterModelId.ifBlank { "সংযুক্ত নয়" }

    fun effectiveBackupOpenRouterModelLabel(): String =
        openRouterBackupKeyModelId.ifBlank { "সংযুক্ত নয়" }

    fun effectiveAimlApiModelLabel(): String =
        aimlApiModelId.ifBlank { "সংযুক্ত নয়" }

    fun effectiveOpenAiModelLabel(): String =
        openAiModelId.ifBlank { "সংযুক্ত নয়" }

    fun effectiveZAiModelLabel(): String =
        zAiModelId.ifBlank { "সংযুক্ত নয়" }

    fun effectiveOptionalProviderLabel(): String =
        optionalProviderName.ifBlank { optionalProviderPreset.label }

    fun effectiveOptionalModelLabel(): String =
        optionalModelId.ifBlank { "সংযুক্ত নয়" }

    fun effectiveOptionalBaseUrl(): String =
        optionalBaseUrl.ifBlank { optionalProviderPreset.defaultBaseUrl }

    fun isProviderEnabled(type: AiProviderType): Boolean = when (type) {
        AiProviderType.GEMINI -> geminiEnabled
        AiProviderType.GROQ -> groqEnabled
        AiProviderType.OPENROUTER -> openRouterEnabled
        AiProviderType.AIMLAPI -> aimlApiEnabled
        AiProviderType.OPENAI -> openAiEnabled
        AiProviderType.ZAI -> zAiEnabled
        AiProviderType.OPTIONAL -> optionalEnabled
    }

    fun isProviderConnectedMeta(type: AiProviderType): Boolean = when (type) {
        AiProviderType.GEMINI -> geminiConnectedMeta
        AiProviderType.GROQ -> groqConnectedMeta
        AiProviderType.OPENROUTER -> openRouterConnectedMeta
        AiProviderType.AIMLAPI -> aimlApiConnectedMeta
        AiProviderType.OPENAI -> openAiConnectedMeta
        AiProviderType.ZAI -> zAiConnectedMeta
        AiProviderType.OPTIONAL -> optionalConnectedMeta
    }

    fun effectiveModelIdFor(type: AiProviderType): String = when (type) {
        AiProviderType.GEMINI -> geminiModelId
        AiProviderType.GROQ -> groqModelId
        AiProviderType.OPENROUTER -> openRouterModelId
        AiProviderType.AIMLAPI -> aimlApiModelId
        AiProviderType.OPENAI -> openAiModelId
        AiProviderType.ZAI -> zAiModelId
        AiProviderType.OPTIONAL -> optionalModelId
    }

    fun effectiveModelLabelFor(type: AiProviderType): String = when (type) {
        AiProviderType.GEMINI -> effectiveGeminiModelLabel()
        AiProviderType.GROQ -> effectiveGroqModelLabel()
        AiProviderType.OPENROUTER -> effectiveOpenRouterModelLabel()
        AiProviderType.AIMLAPI -> effectiveAimlApiModelLabel()
        AiProviderType.OPENAI -> effectiveOpenAiModelLabel()
        AiProviderType.ZAI -> effectiveZAiModelLabel()
        AiProviderType.OPTIONAL -> effectiveOptionalModelLabel()
    }

    fun availableModelsFor(type: AiProviderType): List<String> = when (type) {
        AiProviderType.GEMINI -> geminiAvailableModels
        AiProviderType.GROQ -> groqAvailableModels
        AiProviderType.OPENROUTER -> openRouterAvailableModels
        AiProviderType.AIMLAPI -> aimlApiAvailableModels
        AiProviderType.OPENAI -> openAiAvailableModels
        AiProviderType.ZAI -> zAiAvailableModels
        AiProviderType.OPTIONAL -> optionalAvailableModels
    }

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
        val GEMINI_ENABLED = booleanPreferencesKey("gemini_enabled")
        val GEMINI_MODEL_ID = stringPreferencesKey("detected_gemini_model_id")
        val GEMINI_MODEL_NAME = stringPreferencesKey("detected_gemini_model_name")
        val GEMINI_MODELS_JSON = stringPreferencesKey("detected_gemini_models_json")
        val GEMINI_CONNECTED = booleanPreferencesKey("gemini_connected_meta")

        val PRIMARY_PROVIDER = stringPreferencesKey("primary_ai_provider")
        val FALLBACK_PROVIDER = stringPreferencesKey("fallback_ai_provider")
        val AI_ROUTING_MODE = stringPreferencesKey("ai_routing_mode")
        val MANUAL_PRIORITY_JSON = stringPreferencesKey("ai_manual_priority_json")

        val GROQ_ENABLED = booleanPreferencesKey("groq_enabled")
        val GROQ_MODEL_ID = stringPreferencesKey("detected_groq_model_id")
        val GROQ_MODELS_JSON = stringPreferencesKey("detected_groq_models_json")
        val GROQ_CONNECTED = booleanPreferencesKey("groq_connected_meta")

        val OPENROUTER_ENABLED = booleanPreferencesKey("openrouter_enabled")
        val OPENROUTER_MODEL_ID = stringPreferencesKey("openrouter_model_id")
        val OPENROUTER_SECONDARY_MODEL_ID = stringPreferencesKey("openrouter_secondary_model_id")
        val OPENROUTER_BACKUP_MODEL_ID = stringPreferencesKey("openrouter_backup_model_id")
        val OPENROUTER_MODELS_JSON = stringPreferencesKey("openrouter_models_json")
        val OPENROUTER_FREE_MODELS_JSON = stringPreferencesKey("openrouter_free_models_json")
        val OPENROUTER_PAID_SWITCH_APPROVED = booleanPreferencesKey("openrouter_paid_switch_approved")
        val OPENROUTER_CONNECTED = booleanPreferencesKey("openrouter_connected_meta")
        val OPENROUTER_BACKUP_KEY_ENABLED = booleanPreferencesKey("openrouter_backup_key_enabled")
        val OPENROUTER_BACKUP_KEY_MODEL_ID = stringPreferencesKey("openrouter_backup_key_model_id")
        val OPENROUTER_BACKUP_KEY_MODELS_JSON = stringPreferencesKey("openrouter_backup_key_models_json")
        val OPENROUTER_BACKUP_KEY_FREE_MODELS_JSON = stringPreferencesKey("openrouter_backup_key_free_models_json")
        val OPENROUTER_BACKUP_KEY_PAID_SWITCH_APPROVED = booleanPreferencesKey("openrouter_backup_key_paid_switch_approved")
        val OPENROUTER_BACKUP_KEY_CONNECTED = booleanPreferencesKey("openrouter_backup_key_connected_meta")

        val AIMLAPI_ENABLED = booleanPreferencesKey("aimlapi_enabled")
        val AIMLAPI_MODEL_ID = stringPreferencesKey("aimlapi_model_id")
        val AIMLAPI_MODELS_JSON = stringPreferencesKey("aimlapi_models_json")
        val AIMLAPI_CONNECTED = booleanPreferencesKey("aimlapi_connected_meta")

        val OPENAI_ENABLED = booleanPreferencesKey("openai_enabled")
        val OPENAI_MODEL_ID = stringPreferencesKey("openai_model_id")
        val OPENAI_MODELS_JSON = stringPreferencesKey("openai_models_json")
        val OPENAI_CONNECTED = booleanPreferencesKey("openai_connected_meta")

        val ZAI_ENABLED = booleanPreferencesKey("zai_enabled")
        val ZAI_MODEL_ID = stringPreferencesKey("zai_model_id")
        val ZAI_MODELS_JSON = stringPreferencesKey("zai_models_json")
        val ZAI_CONNECTED = booleanPreferencesKey("zai_connected_meta")

        val OPTIONAL_ENABLED = booleanPreferencesKey("optional_ai_enabled")
        val OPTIONAL_PRESET = stringPreferencesKey("optional_ai_preset")
        val OPTIONAL_PROVIDER_NAME = stringPreferencesKey("optional_ai_provider_name")
        val OPTIONAL_BASE_URL = stringPreferencesKey("optional_ai_base_url")
        val OPTIONAL_PROTOCOL = stringPreferencesKey("optional_ai_protocol")
        val OPTIONAL_MODEL_ID = stringPreferencesKey("optional_ai_model_id")
        val OPTIONAL_MODELS_JSON = stringPreferencesKey("optional_ai_models_json")
        val OPTIONAL_MODELS_API_SUPPORTED = booleanPreferencesKey("optional_ai_models_api_supported")
        val OPTIONAL_CONNECTED = booleanPreferencesKey("optional_ai_connected_meta")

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
        val TTS_PROVIDER_TYPE = stringPreferencesKey("tts_provider_type")
        val ELEVENLABS_ENABLED = booleanPreferencesKey("elevenlabs_enabled")
        val ELEVENLABS_VOICE_ID = stringPreferencesKey("elevenlabs_voice_id")
        val ELEVENLABS_VOICE_NAME = stringPreferencesKey("elevenlabs_voice_name")
        val ELEVENLABS_MODEL_ID = stringPreferencesKey("elevenlabs_model_id")
        val ELEVENLABS_CONNECTED = booleanPreferencesKey("elevenlabs_connected_meta")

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
        val INTERRUPT_POLICY = stringPreferencesKey("interrupt_policy")
    }

    val settingsFlow: Flow<AyraSettings> = context.ayraDataStore.data.map { prefs ->
        val rawPrimary = prefs[Keys.PRIMARY_PROVIDER]
        val primaryProv = when (rawPrimary) {
            "GROK" -> AiProviderType.GROQ
            null -> AiProviderType.GEMINI
            else -> runCatching { AiProviderType.valueOf(rawPrimary) }.getOrDefault(AiProviderType.GEMINI)
        }

        val rawFallback = prefs[Keys.FALLBACK_PROVIDER]
        val fallbackProv = when (rawFallback) {
            "NONE" -> null
            "GROK" -> AiProviderType.GROQ
            null -> if (primaryProv == AiProviderType.GEMINI) AiProviderType.GROQ else AiProviderType.GEMINI
            else -> runCatching { AiProviderType.valueOf(rawFallback) }.getOrNull()
        }

        val routingMode = runCatching {
            AiRoutingMode.valueOf(prefs[Keys.AI_ROUTING_MODE] ?: AiRoutingMode.AUTOMATIC.name)
        }.getOrDefault(AiRoutingMode.AUTOMATIC)

        val storedPriority = decodeStringList(prefs[Keys.MANUAL_PRIORITY_JSON])
            .mapNotNull { runCatching { AiProviderType.valueOf(it) }.getOrNull() }
            .distinct()
        val manualOrder = (storedPriority + AiProviderType.DEDICATED_SIX).distinct()

        val optionalPreset = runCatching {
            OptionalProviderPreset.valueOf(
                prefs[Keys.OPTIONAL_PRESET] ?: OptionalProviderPreset.OPENAI_OFFICIAL.name
            )
        }.getOrDefault(OptionalProviderPreset.OPENAI_OFFICIAL)

        val optionalProtocol = runCatching {
            OptionalAiProtocol.valueOf(
                prefs[Keys.OPTIONAL_PROTOCOL] ?: optionalPreset.defaultProtocol.name
            )
        }.getOrDefault(optionalPreset.defaultProtocol)

        val styleName = prefs[Keys.RESPONSE_STYLE] ?: ResponseStyle.BALANCED.name
        val style = runCatching { ResponseStyle.valueOf(styleName) }.getOrDefault(ResponseStyle.BALANCED)
        val lowEndName = prefs[Keys.LOW_END_MODE] ?: LowEndModeOption.AUTO.name
        val lowEndOpt = runCatching { LowEndModeOption.valueOf(lowEndName) }.getOrDefault(LowEndModeOption.AUTO)
        val interruptName = prefs[Keys.INTERRUPT_POLICY] ?: InterruptPolicy.ANY_SPEECH_INTERRUPTS.name
        val interruptPolicy = runCatching { InterruptPolicy.valueOf(interruptName) }
            .getOrDefault(InterruptPolicy.ANY_SPEECH_INTERRUPTS)
        val savedName = prefs[Keys.USER_NAME].orEmpty().trim()
        val onboardingDone = prefs[Keys.ONBOARDING_DONE] ?: savedName.isNotBlank()

        AyraSettings(
            geminiEnabled = prefs[Keys.GEMINI_ENABLED] ?: true,
            geminiModelId = prefs[Keys.GEMINI_MODEL_ID].orEmpty().trim(),
            geminiModelDisplayName = prefs[Keys.GEMINI_MODEL_NAME].orEmpty().trim(),
            geminiAvailableModels = decodeStringList(prefs[Keys.GEMINI_MODELS_JSON]),
            geminiConnectedMeta = prefs[Keys.GEMINI_CONNECTED] ?: false,
            primaryAiProvider = primaryProv,
            fallbackAiProvider = fallbackProv,
            aiRoutingMode = routingMode,
            manualPriorityOrder = manualOrder,
            groqEnabled = prefs[Keys.GROQ_ENABLED] ?: false,
            groqModelId = prefs[Keys.GROQ_MODEL_ID].orEmpty().trim(),
            groqAvailableModels = decodeStringList(prefs[Keys.GROQ_MODELS_JSON]),
            groqConnectedMeta = prefs[Keys.GROQ_CONNECTED] ?: false,
            openRouterEnabled = prefs[Keys.OPENROUTER_ENABLED] ?: false,
            openRouterModelId = prefs[Keys.OPENROUTER_MODEL_ID].orEmpty().trim(),
            openRouterSecondaryModelId = prefs[Keys.OPENROUTER_SECONDARY_MODEL_ID].orEmpty().trim(),
            openRouterBackupModelId = prefs[Keys.OPENROUTER_BACKUP_MODEL_ID].orEmpty().trim(),
            openRouterAvailableModels = decodeStringList(prefs[Keys.OPENROUTER_MODELS_JSON]),
            openRouterFreeModels = decodeStringList(prefs[Keys.OPENROUTER_FREE_MODELS_JSON]),
            openRouterPaidSwitchApproved = prefs[Keys.OPENROUTER_PAID_SWITCH_APPROVED] ?: false,
            openRouterConnectedMeta = prefs[Keys.OPENROUTER_CONNECTED] ?: false,
            openRouterBackupKeyEnabled = prefs[Keys.OPENROUTER_BACKUP_KEY_ENABLED] ?: false,
            openRouterBackupKeyModelId = prefs[Keys.OPENROUTER_BACKUP_KEY_MODEL_ID].orEmpty().trim(),
            openRouterBackupKeyAvailableModels = decodeStringList(prefs[Keys.OPENROUTER_BACKUP_KEY_MODELS_JSON]),
            openRouterBackupKeyFreeModels = decodeStringList(prefs[Keys.OPENROUTER_BACKUP_KEY_FREE_MODELS_JSON]),
            openRouterBackupKeyPaidSwitchApproved = prefs[Keys.OPENROUTER_BACKUP_KEY_PAID_SWITCH_APPROVED] ?: false,
            openRouterBackupKeyConnectedMeta = prefs[Keys.OPENROUTER_BACKUP_KEY_CONNECTED] ?: false,
            aimlApiEnabled = prefs[Keys.AIMLAPI_ENABLED] ?: false,
            aimlApiModelId = prefs[Keys.AIMLAPI_MODEL_ID].orEmpty().trim(),
            aimlApiAvailableModels = decodeStringList(prefs[Keys.AIMLAPI_MODELS_JSON]),
            aimlApiConnectedMeta = prefs[Keys.AIMLAPI_CONNECTED] ?: false,
            openAiEnabled = prefs[Keys.OPENAI_ENABLED] ?: false,
            openAiModelId = prefs[Keys.OPENAI_MODEL_ID].orEmpty().trim(),
            openAiAvailableModels = decodeStringList(prefs[Keys.OPENAI_MODELS_JSON]),
            openAiConnectedMeta = prefs[Keys.OPENAI_CONNECTED] ?: false,
            zAiEnabled = prefs[Keys.ZAI_ENABLED] ?: false,
            zAiModelId = prefs[Keys.ZAI_MODEL_ID].orEmpty().trim(),
            zAiAvailableModels = decodeStringList(prefs[Keys.ZAI_MODELS_JSON]),
            zAiConnectedMeta = prefs[Keys.ZAI_CONNECTED] ?: false,
            optionalEnabled = prefs[Keys.OPTIONAL_ENABLED] ?: false,
            optionalProviderPreset = optionalPreset,
            optionalProviderName = prefs[Keys.OPTIONAL_PROVIDER_NAME].orEmpty().trim(),
            optionalBaseUrl = prefs[Keys.OPTIONAL_BASE_URL].orEmpty().trim(),
            optionalProtocol = optionalProtocol,
            optionalModelId = prefs[Keys.OPTIONAL_MODEL_ID].orEmpty().trim(),
            optionalAvailableModels = decodeStringList(prefs[Keys.OPTIONAL_MODELS_JSON]),
            optionalModelsApiSupported = prefs[Keys.OPTIONAL_MODELS_API_SUPPORTED] ?: true,
            optionalConnectedMeta = prefs[Keys.OPTIONAL_CONNECTED] ?: false,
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
            ttsProviderType = runCatching {
                TtsProviderType.valueOf(prefs[Keys.TTS_PROVIDER_TYPE] ?: TtsProviderType.CARTESIA.name)
            }.getOrDefault(TtsProviderType.CARTESIA),
            elevenLabsEnabled = prefs[Keys.ELEVENLABS_ENABLED] ?: false,
            elevenLabsVoiceId = prefs[Keys.ELEVENLABS_VOICE_ID].orEmpty().trim(),
            elevenLabsVoiceName = prefs[Keys.ELEVENLABS_VOICE_NAME].orEmpty().trim(),
            elevenLabsModelId = prefs[Keys.ELEVENLABS_MODEL_ID].orEmpty().trim().ifBlank { "eleven_multilingual_v2" },
            elevenLabsConnectedMeta = prefs[Keys.ELEVENLABS_CONNECTED] ?: false,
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
            lowEndModeOption = lowEndOpt,
            interruptPolicy = interruptPolicy
        )
    }

    suspend fun setGeminiEnabled(enabled: Boolean) {
        context.ayraDataStore.edit { it[Keys.GEMINI_ENABLED] = enabled }
    }

    suspend fun saveGeminiConnectionMetadata(
        selectedModelId: String,
        displayName: String,
        availableModels: List<String>,
        connected: Boolean
    ) {
        context.ayraDataStore.edit {
            it[Keys.GEMINI_ENABLED] = connected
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

    suspend fun setAiRoutingMode(mode: AiRoutingMode) {
        context.ayraDataStore.edit { it[Keys.AI_ROUTING_MODE] = mode.name }
    }

    suspend fun setManualPriorityOrder(order: List<AiProviderType>) {
        val normalized = (order + AiProviderType.DEDICATED_SIX).distinct()
        context.ayraDataStore.edit {
            it[Keys.MANUAL_PRIORITY_JSON] = encodeStringList(normalized.map { p -> p.name })
            normalized.firstOrNull()?.let { first -> it[Keys.PRIMARY_PROVIDER] = first.name }
        }
    }

    suspend fun setGroqEnabled(enabled: Boolean) {
        context.ayraDataStore.edit { it[Keys.GROQ_ENABLED] = enabled }
    }

    suspend fun saveGroqConnectionMetadata(
        selectedModelId: String,
        availableModels: List<String>,
        connected: Boolean
    ) {
        context.ayraDataStore.edit {
            it[Keys.GROQ_ENABLED] = connected
            it[Keys.GROQ_MODEL_ID] = selectedModelId.trim()
            it[Keys.GROQ_MODELS_JSON] = encodeStringList(availableModels)
            it[Keys.GROQ_CONNECTED] = connected
        }
    }

    suspend fun setGroqModelId(modelId: String) {
        context.ayraDataStore.edit { it[Keys.GROQ_MODEL_ID] = modelId.trim() }
    }

    suspend fun clearGroqConnectionMetadata() {
        context.ayraDataStore.edit {
            it[Keys.GROQ_ENABLED] = false
            it[Keys.GROQ_MODEL_ID] = ""
            it[Keys.GROQ_MODELS_JSON] = "[]"
            it[Keys.GROQ_CONNECTED] = false
        }
    }

    suspend fun setDedicatedProviderEnabled(provider: AiProviderType, enabled: Boolean) {
        context.ayraDataStore.edit { prefs ->
            when (provider) {
                AiProviderType.GEMINI -> prefs[Keys.GEMINI_ENABLED] = enabled
                AiProviderType.GROQ -> prefs[Keys.GROQ_ENABLED] = enabled
                AiProviderType.OPENROUTER -> prefs[Keys.OPENROUTER_ENABLED] = enabled
                AiProviderType.AIMLAPI -> prefs[Keys.AIMLAPI_ENABLED] = enabled
                AiProviderType.OPENAI -> prefs[Keys.OPENAI_ENABLED] = enabled
                AiProviderType.ZAI -> prefs[Keys.ZAI_ENABLED] = enabled
                AiProviderType.OPTIONAL -> prefs[Keys.OPTIONAL_ENABLED] = enabled
            }
        }
    }

    suspend fun saveDedicatedProviderConnectionMetadata(
        provider: AiProviderType,
        selectedModelId: String,
        availableModels: List<String>,
        connected: Boolean
    ) {
        context.ayraDataStore.edit { prefs ->
            when (provider) {
                AiProviderType.OPENROUTER -> {
                    prefs[Keys.OPENROUTER_ENABLED] = connected
                    prefs[Keys.OPENROUTER_MODEL_ID] = selectedModelId.trim()
                    prefs[Keys.OPENROUTER_MODELS_JSON] = encodeStringList(availableModels)
                    prefs[Keys.OPENROUTER_CONNECTED] = connected
                }
                AiProviderType.AIMLAPI -> {
                    prefs[Keys.AIMLAPI_ENABLED] = connected
                    prefs[Keys.AIMLAPI_MODEL_ID] = selectedModelId.trim()
                    prefs[Keys.AIMLAPI_MODELS_JSON] = encodeStringList(availableModels)
                    prefs[Keys.AIMLAPI_CONNECTED] = connected
                }
                AiProviderType.OPENAI -> {
                    prefs[Keys.OPENAI_ENABLED] = connected
                    prefs[Keys.OPENAI_MODEL_ID] = selectedModelId.trim()
                    prefs[Keys.OPENAI_MODELS_JSON] = encodeStringList(availableModels)
                    prefs[Keys.OPENAI_CONNECTED] = connected
                }
                AiProviderType.ZAI -> {
                    prefs[Keys.ZAI_ENABLED] = connected
                    prefs[Keys.ZAI_MODEL_ID] = selectedModelId.trim()
                    prefs[Keys.ZAI_MODELS_JSON] = encodeStringList(availableModels)
                    prefs[Keys.ZAI_CONNECTED] = connected
                }
                AiProviderType.GROQ -> {
                    prefs[Keys.GROQ_ENABLED] = connected
                    prefs[Keys.GROQ_MODEL_ID] = selectedModelId.trim()
                    prefs[Keys.GROQ_MODELS_JSON] = encodeStringList(availableModels)
                    prefs[Keys.GROQ_CONNECTED] = connected
                }
                AiProviderType.GEMINI -> {
                    prefs[Keys.GEMINI_ENABLED] = connected
                    prefs[Keys.GEMINI_MODEL_ID] = selectedModelId.trim()
                    prefs[Keys.GEMINI_MODEL_NAME] = selectedModelId.trim()
                    prefs[Keys.GEMINI_MODELS_JSON] = encodeStringList(availableModels)
                    prefs[Keys.GEMINI_CONNECTED] = connected
                }
                AiProviderType.OPTIONAL -> {
                    prefs[Keys.OPTIONAL_ENABLED] = connected
                    prefs[Keys.OPTIONAL_MODEL_ID] = selectedModelId.trim()
                    prefs[Keys.OPTIONAL_MODELS_JSON] = encodeStringList(availableModels)
                    prefs[Keys.OPTIONAL_CONNECTED] = connected
                }
            }
        }
    }

    suspend fun setDedicatedProviderModelId(provider: AiProviderType, modelId: String) {
        val clean = modelId.trim()
        context.ayraDataStore.edit { prefs ->
            when (provider) {
                AiProviderType.GEMINI -> {
                    prefs[Keys.GEMINI_MODEL_ID] = clean
                    prefs[Keys.GEMINI_MODEL_NAME] = clean
                }
                AiProviderType.GROQ -> prefs[Keys.GROQ_MODEL_ID] = clean
                AiProviderType.OPENROUTER -> prefs[Keys.OPENROUTER_MODEL_ID] = clean
                AiProviderType.AIMLAPI -> prefs[Keys.AIMLAPI_MODEL_ID] = clean
                AiProviderType.OPENAI -> prefs[Keys.OPENAI_MODEL_ID] = clean
                AiProviderType.ZAI -> prefs[Keys.ZAI_MODEL_ID] = clean
                AiProviderType.OPTIONAL -> prefs[Keys.OPTIONAL_MODEL_ID] = clean
            }
        }
    }

    suspend fun clearDedicatedProviderConnectionMetadata(provider: AiProviderType) {
        context.ayraDataStore.edit { prefs ->
            when (provider) {
                AiProviderType.GEMINI -> {
                    prefs[Keys.GEMINI_MODEL_ID] = ""
                    prefs[Keys.GEMINI_MODEL_NAME] = ""
                    prefs[Keys.GEMINI_MODELS_JSON] = "[]"
                    prefs[Keys.GEMINI_CONNECTED] = false
                }
                AiProviderType.GROQ -> {
                    prefs[Keys.GROQ_ENABLED] = false
                    prefs[Keys.GROQ_MODEL_ID] = ""
                    prefs[Keys.GROQ_MODELS_JSON] = "[]"
                    prefs[Keys.GROQ_CONNECTED] = false
                }
                AiProviderType.OPENROUTER -> {
                    prefs[Keys.OPENROUTER_ENABLED] = false
                    prefs[Keys.OPENROUTER_MODEL_ID] = ""
                    prefs[Keys.OPENROUTER_MODELS_JSON] = "[]"
                    prefs[Keys.OPENROUTER_CONNECTED] = false
                }
                AiProviderType.AIMLAPI -> {
                    prefs[Keys.AIMLAPI_ENABLED] = false
                    prefs[Keys.AIMLAPI_MODEL_ID] = ""
                    prefs[Keys.AIMLAPI_MODELS_JSON] = "[]"
                    prefs[Keys.AIMLAPI_CONNECTED] = false
                }
                AiProviderType.OPENAI -> {
                    prefs[Keys.OPENAI_ENABLED] = false
                    prefs[Keys.OPENAI_MODEL_ID] = ""
                    prefs[Keys.OPENAI_MODELS_JSON] = "[]"
                    prefs[Keys.OPENAI_CONNECTED] = false
                }
                AiProviderType.ZAI -> {
                    prefs[Keys.ZAI_ENABLED] = false
                    prefs[Keys.ZAI_MODEL_ID] = ""
                    prefs[Keys.ZAI_MODELS_JSON] = "[]"
                    prefs[Keys.ZAI_CONNECTED] = false
                }
                AiProviderType.OPTIONAL -> {
                    prefs[Keys.OPTIONAL_ENABLED] = false
                    prefs[Keys.OPTIONAL_MODEL_ID] = ""
                    prefs[Keys.OPTIONAL_MODELS_JSON] = "[]"
                    prefs[Keys.OPTIONAL_CONNECTED] = false
                }
            }
        }
    }

    suspend fun setOptionalEnabled(enabled: Boolean) {
        context.ayraDataStore.edit { it[Keys.OPTIONAL_ENABLED] = enabled }
    }

    suspend fun saveOptionalConnectionMetadata(
        preset: OptionalProviderPreset,
        providerName: String,
        baseUrl: String,
        protocol: OptionalAiProtocol,
        selectedModelId: String,
        availableModels: List<String>,
        modelsApiSupported: Boolean,
        connected: Boolean
    ) {
        context.ayraDataStore.edit {
            it[Keys.OPTIONAL_ENABLED] = connected
            it[Keys.OPTIONAL_PRESET] = preset.name
            it[Keys.OPTIONAL_PROVIDER_NAME] = providerName.trim()
            it[Keys.OPTIONAL_BASE_URL] = baseUrl.trim()
            it[Keys.OPTIONAL_PROTOCOL] = protocol.name
            it[Keys.OPTIONAL_MODEL_ID] = selectedModelId.trim()
            it[Keys.OPTIONAL_MODELS_JSON] = encodeStringList(availableModels)
            it[Keys.OPTIONAL_MODELS_API_SUPPORTED] = modelsApiSupported
            it[Keys.OPTIONAL_CONNECTED] = connected
        }
    }

    suspend fun setOptionalModelId(modelId: String) {
        context.ayraDataStore.edit { it[Keys.OPTIONAL_MODEL_ID] = modelId.trim() }
    }

    suspend fun updateOptionalConfigDraft(
        preset: OptionalProviderPreset,
        providerName: String,
        baseUrl: String,
        protocol: OptionalAiProtocol
    ) {
        context.ayraDataStore.edit {
            it[Keys.OPTIONAL_PRESET] = preset.name
            it[Keys.OPTIONAL_PROVIDER_NAME] = providerName.trim()
            it[Keys.OPTIONAL_BASE_URL] = baseUrl.trim()
            it[Keys.OPTIONAL_PROTOCOL] = protocol.name
        }
    }

    suspend fun clearOptionalConnectionMetadata() {
        context.ayraDataStore.edit {
            it[Keys.OPTIONAL_ENABLED] = false
            it[Keys.OPTIONAL_MODEL_ID] = ""
            it[Keys.OPTIONAL_MODELS_JSON] = "[]"
            it[Keys.OPTIONAL_MODELS_API_SUPPORTED] = true
            it[Keys.OPTIONAL_CONNECTED] = false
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

    suspend fun saveOpenRouterDiscoveryMetadata(
        selectedModelId: String,
        secondaryModelId: String,
        backupModelId: String,
        availableModels: List<String>,
        freeModels: List<String>,
        connected: Boolean
    ) {
        context.ayraDataStore.edit {
            it[Keys.OPENROUTER_ENABLED] = connected
            it[Keys.OPENROUTER_MODEL_ID] = selectedModelId.trim()
            it[Keys.OPENROUTER_SECONDARY_MODEL_ID] = secondaryModelId.trim()
            it[Keys.OPENROUTER_BACKUP_MODEL_ID] = backupModelId.trim()
            it[Keys.OPENROUTER_MODELS_JSON] = encodeStringList(availableModels)
            it[Keys.OPENROUTER_FREE_MODELS_JSON] = encodeStringList(freeModels)
            it[Keys.OPENROUTER_CONNECTED] = connected
        }
    }

    suspend fun setOpenRouterModelSlots(
        primaryModelId: String,
        secondaryModelId: String,
        backupModelId: String
    ) {
        context.ayraDataStore.edit {
            if (primaryModelId.isNotBlank()) it[Keys.OPENROUTER_MODEL_ID] = primaryModelId.trim()
            it[Keys.OPENROUTER_SECONDARY_MODEL_ID] = secondaryModelId.trim()
            it[Keys.OPENROUTER_BACKUP_MODEL_ID] = backupModelId.trim()
        }
    }

    suspend fun setOpenRouterPaidSwitchApproved(approved: Boolean) {
        context.ayraDataStore.edit { it[Keys.OPENROUTER_PAID_SWITCH_APPROVED] = approved }
    }

    suspend fun saveOpenRouterBackupKeyDiscoveryMetadata(
        selectedModelId: String,
        availableModels: List<String>,
        freeModels: List<String>,
        connected: Boolean
    ) {
        context.ayraDataStore.edit {
            it[Keys.OPENROUTER_BACKUP_KEY_ENABLED] = connected
            it[Keys.OPENROUTER_BACKUP_KEY_MODEL_ID] = selectedModelId.trim()
            it[Keys.OPENROUTER_BACKUP_KEY_MODELS_JSON] = encodeStringList(availableModels)
            it[Keys.OPENROUTER_BACKUP_KEY_FREE_MODELS_JSON] = encodeStringList(freeModels)
            it[Keys.OPENROUTER_BACKUP_KEY_CONNECTED] = connected
        }
    }

    suspend fun setOpenRouterBackupKeyModelId(modelId: String) {
        context.ayraDataStore.edit { it[Keys.OPENROUTER_BACKUP_KEY_MODEL_ID] = modelId.trim() }
    }

    suspend fun setOpenRouterBackupKeyEnabled(enabled: Boolean) {
        context.ayraDataStore.edit { it[Keys.OPENROUTER_BACKUP_KEY_ENABLED] = enabled }
    }

    suspend fun setOpenRouterBackupKeyPaidSwitchApproved(approved: Boolean) {
        context.ayraDataStore.edit { it[Keys.OPENROUTER_BACKUP_KEY_PAID_SWITCH_APPROVED] = approved }
    }

    suspend fun clearOpenRouterBackupKeyConnection() {
        context.ayraDataStore.edit {
            it[Keys.OPENROUTER_BACKUP_KEY_ENABLED] = false
            it[Keys.OPENROUTER_BACKUP_KEY_MODEL_ID] = ""
            it[Keys.OPENROUTER_BACKUP_KEY_MODELS_JSON] = "[]"
            it[Keys.OPENROUTER_BACKUP_KEY_FREE_MODELS_JSON] = "[]"
            it[Keys.OPENROUTER_BACKUP_KEY_CONNECTED] = false
        }
    }

    suspend fun setTtsProviderType(provider: TtsProviderType) {
        context.ayraDataStore.edit { it[Keys.TTS_PROVIDER_TYPE] = provider.name }
    }

    suspend fun saveElevenLabsConnectionMetadata(
        voiceId: String,
        voiceName: String,
        modelId: String,
        connected: Boolean
    ) {
        context.ayraDataStore.edit {
            it[Keys.ELEVENLABS_ENABLED] = connected
            it[Keys.ELEVENLABS_VOICE_ID] = voiceId.trim()
            it[Keys.ELEVENLABS_VOICE_NAME] = voiceName.trim()
            it[Keys.ELEVENLABS_MODEL_ID] = modelId.trim().ifBlank { "eleven_multilingual_v2" }
            it[Keys.ELEVENLABS_CONNECTED] = connected
        }
    }

    suspend fun clearElevenLabsConnectionMetadata() {
        context.ayraDataStore.edit {
            it[Keys.ELEVENLABS_ENABLED] = false
            it[Keys.ELEVENLABS_VOICE_ID] = ""
            it[Keys.ELEVENLABS_VOICE_NAME] = ""
            it[Keys.ELEVENLABS_CONNECTED] = false
        }
    }

    suspend fun setElevenLabsVoice(voiceId: String, voiceName: String) {
        context.ayraDataStore.edit {
            it[Keys.ELEVENLABS_VOICE_ID] = voiceId.trim()
            it[Keys.ELEVENLABS_VOICE_NAME] = voiceName.trim()
        }
    }

    suspend fun setElevenLabsModelId(modelId: String) {
        context.ayraDataStore.edit {
            it[Keys.ELEVENLABS_MODEL_ID] = modelId.trim().ifBlank { "eleven_multilingual_v2" }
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

    suspend fun setInterruptPolicy(policy: InterruptPolicy) {
        context.ayraDataStore.edit { it[Keys.INTERRUPT_POLICY] = policy.name }
    }

    suspend fun applyRemoteSettingsPatch(
        userPreferredName: String?,
        responseStyleName: String?,
        autoSpeak: Boolean?,
        primaryProviderName: String?,
        fallbackProviderName: String?,
        geminiModelId: String?,
        groqModelId: String?,
        optionalModelId: String?,
        optionalProviderName: String?,
        openRouterModelId: String? = null,
        openRouterSecondaryModelId: String? = null,
        openRouterBackupModelId: String? = null,
        ttsProviderName: String? = null,
        interruptPolicyName: String? = null,
        lowEndModeName: String? = null
    ) {
        context.ayraDataStore.edit { prefs ->
            if (!userPreferredName.isNullOrBlank()) {
                prefs[Keys.USER_NAME] = userPreferredName.trim()
                prefs[Keys.ONBOARDING_DONE] = true
            }
            if (!responseStyleName.isNullOrBlank()) {
                runCatching { ResponseStyle.valueOf(responseStyleName) }.onSuccess {
                    prefs[Keys.RESPONSE_STYLE] = it.name
                }
            }
            if (autoSpeak != null) {
                prefs[Keys.AUTO_SPEAK] = autoSpeak
            }
            if (!primaryProviderName.isNullOrBlank()) {
                val mapped = if (primaryProviderName == "GROK") AiProviderType.GROQ
                else runCatching { AiProviderType.valueOf(primaryProviderName) }.getOrNull()
                if (mapped != null) prefs[Keys.PRIMARY_PROVIDER] = mapped.name
            }
            if (!fallbackProviderName.isNullOrBlank()) {
                if (fallbackProviderName == "NONE") {
                    prefs[Keys.FALLBACK_PROVIDER] = "NONE"
                } else {
                    val mapped = if (fallbackProviderName == "GROK") AiProviderType.GROQ
                    else runCatching { AiProviderType.valueOf(fallbackProviderName) }.getOrNull()
                    if (mapped != null) prefs[Keys.FALLBACK_PROVIDER] = mapped.name
                }
            }
            if (!geminiModelId.isNullOrBlank() && prefs[Keys.GEMINI_MODEL_ID].isNullOrBlank()) {
                prefs[Keys.GEMINI_MODEL_ID] = geminiModelId.trim()
            }
            if (!groqModelId.isNullOrBlank() && prefs[Keys.GROQ_MODEL_ID].isNullOrBlank()) {
                prefs[Keys.GROQ_MODEL_ID] = groqModelId.trim()
            }
            if (!optionalModelId.isNullOrBlank() && prefs[Keys.OPTIONAL_MODEL_ID].isNullOrBlank()) {
                prefs[Keys.OPTIONAL_MODEL_ID] = optionalModelId.trim()
            }
            if (!optionalProviderName.isNullOrBlank() && prefs[Keys.OPTIONAL_PROVIDER_NAME].isNullOrBlank()) {
                prefs[Keys.OPTIONAL_PROVIDER_NAME] = optionalProviderName.trim()
            }
            if (!openRouterModelId.isNullOrBlank() && prefs[Keys.OPENROUTER_MODEL_ID].isNullOrBlank()) {
                prefs[Keys.OPENROUTER_MODEL_ID] = openRouterModelId.trim()
            }
            if (!openRouterSecondaryModelId.isNullOrBlank() && prefs[Keys.OPENROUTER_SECONDARY_MODEL_ID].isNullOrBlank()) {
                prefs[Keys.OPENROUTER_SECONDARY_MODEL_ID] = openRouterSecondaryModelId.trim()
            }
            if (!openRouterBackupModelId.isNullOrBlank() && prefs[Keys.OPENROUTER_BACKUP_MODEL_ID].isNullOrBlank()) {
                prefs[Keys.OPENROUTER_BACKUP_MODEL_ID] = openRouterBackupModelId.trim()
            }
            if (!ttsProviderName.isNullOrBlank()) {
                runCatching { TtsProviderType.valueOf(ttsProviderName) }.onSuccess {
                    prefs[Keys.TTS_PROVIDER_TYPE] = it.name
                }
            }
            if (!interruptPolicyName.isNullOrBlank()) {
                runCatching { InterruptPolicy.valueOf(interruptPolicyName) }.onSuccess {
                    prefs[Keys.INTERRUPT_POLICY] = it.name
                }
            }
            if (!lowEndModeName.isNullOrBlank()) {
                runCatching { LowEndModeOption.valueOf(lowEndModeName) }.onSuccess {
                    prefs[Keys.LOW_END_MODE] = it.name
                }
            }
        }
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
                "হ্যালো $name! আমি আয়রা। তোমাকে কীভাবে সাহায্য করতে পারি?"
            } else {
                "হ্যালো! আমি আয়রা। তোমাকে কীভাবে সাহায্য করতে পারি?"
            }
        }
    }
}
