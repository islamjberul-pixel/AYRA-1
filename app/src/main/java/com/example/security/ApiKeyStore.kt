package com.example.security

import android.content.Context
import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import android.util.Log
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

private const val TAG = "ApiKeyStore"
private const val PREFS_NAME = "ayra_encrypted_api_keys"
private const val ANDROID_KEYSTORE = "AndroidKeyStore"
private const val KEY_ALIAS = "ayra_api_keys_aes_v1"
private const val AES_GCM_TRANSFORMATION = "AES/GCM/NoPadding"
private const val GCM_TAG_BITS = 128

enum class SharedAiProvider(
    val apiProviderKey: ApiProviderKey,
    val label: String,
    val docsUrl: String
) {
    OPENROUTER(ApiProviderKey.OPENROUTER, "OpenRouter AI", "https://openrouter.ai/settings/keys"),
    GEMINI(ApiProviderKey.GEMINI, "Google Gemini", "https://aistudio.google.com/api-keys"),
    GROQ(ApiProviderKey.GROQ, "Groq API", "https://console.groq.com/keys");

    companion object {
        fun fromApiProviderKey(key: ApiProviderKey): SharedAiProvider? =
            entries.firstOrNull { it.apiProviderKey == key }
    }
}

enum class ApiProviderKey(val prefKey: String, val label: String) {
    GEMINI("gemini_api_key_enc", "Gemini API"),
    GROQ("groq_api_key_enc", "Groq API"),
    OPENROUTER("openrouter_api_key_enc", "OpenRouter API"),
    OPENROUTER_BACKUP("openrouter_backup_api_key_enc", "Backup OpenRouter AI"),
    AIMLAPI("aimlapi_api_key_enc", "AIMLAPI"),
    OPENAI("openai_api_key_enc", "OpenAI API"),
    ZAI("zai_api_key_enc", "Z.AI (GLM) API"),
    OPTIONAL_AI("optional_ai_key_enc", "Optional AI API"),
    CARTESIA("cartesia_api_key_enc", "Cartesia API"),
    ELEVENLABS("elevenlabs_api_key_enc", "ElevenLabs API")
}

/**
 * Local-only AES-256-GCM encrypted storage backed by Android Keystore.
 * Supports up to 6 strictly isolated API Key groups (Group 1..6) for the 3 shared AI providers
 * (OpenRouter, Gemini, Groq), plus separate TTS keys (Cartesia, ElevenLabs).
 * API keys are NEVER written to Firebase Realtime Database, Room, BuildConfig, or logs.
 */
class ApiKeyStore(context: Context) {

    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val lock = Any()

    @Volatile
    private var robolectricFallbackKey: SecretKey? = null

    @Volatile
    private var cachedActiveGroupId: Int = prefs.getInt(KEY_ACTIVE_GROUP_ID, DEFAULT_GROUP_ID).coerceIn(1, MAX_API_GROUPS)

    init {
        migrateLegacySharedKeysToGroup1IfNeeded()
    }

    fun getActiveGroupId(): Int = cachedActiveGroupId

    fun setActiveGroupId(groupId: Int) {
        val clamped = groupId.coerceIn(1, MAX_API_GROUPS)
        synchronized(lock) {
            cachedActiveGroupId = clamped
            prefs.edit().putInt(KEY_ACTIVE_GROUP_ID, clamped).commit()
        }
    }

    private fun groupPrefKey(groupId: Int, provider: SharedAiProvider): String {
        val clamped = groupId.coerceIn(1, MAX_API_GROUPS)
        return "group_${clamped}_${provider.name.lowercase()}_api_key_enc"
    }

    /**
     * Non-destructive one-time migration from legacy flat GEMINI/GROQ/OPENROUTER storage
     * into API Group 1 ONLY when Group 1 slots are still empty. Never copies to Groups 2..6.
     */
    private fun migrateLegacySharedKeysToGroup1IfNeeded() {
        synchronized(lock) {
            if (prefs.getBoolean(KEY_LEGACY_GROUP1_MIGRATED, false)) return
            val editor = prefs.edit()
            SharedAiProvider.entries.forEach { shared ->
                val group1Key = groupPrefKey(1, shared)
                val existingGroup1 = prefs.getString(group1Key, null)
                if (existingGroup1.isNullOrBlank()) {
                    val legacyVal = prefs.getString(shared.apiProviderKey.prefKey, null)
                    if (!legacyVal.isNullOrBlank()) {
                        editor.putString(group1Key, legacyVal)
                    }
                }
            }
            editor.putBoolean(KEY_LEGACY_GROUP1_MIGRATED, true)
            editor.commit()
        }
    }

    private fun encryptAndStorePref(prefKey: String, clean: String): Boolean {
        return synchronized(lock) {
            runCatching {
                val secretKey = getOrCreateSecretKey()
                val cipher = Cipher.getInstance(AES_GCM_TRANSFORMATION)
                cipher.init(Cipher.ENCRYPT_MODE, secretKey)
                val iv = cipher.iv
                val encrypted = cipher.doFinal(clean.toByteArray(Charsets.UTF_8))
                val ivB64 = Base64.encodeToString(iv, Base64.NO_WRAP)
                val dataB64 = Base64.encodeToString(encrypted, Base64.NO_WRAP)
                prefs.edit().putString(prefKey, "v1:$ivB64:$dataB64").commit()
            }.onFailure { err ->
                Log.w(TAG, "Failed to encrypt API key ($prefKey): ${err.javaClass.simpleName}")
            }.getOrDefault(false)
        }
    }

    private fun readAndDecryptPref(prefKey: String): String {
        val encoded = synchronized(lock) {
            prefs.getString(prefKey, null)
        } ?: return ""

        return synchronized(lock) {
            runCatching {
                val parts = encoded.split(":")
                if (parts.size != 3 || parts[0] != "v1") return@runCatching ""
                val iv = Base64.decode(parts[1], Base64.NO_WRAP)
                val cipherBytes = Base64.decode(parts[2], Base64.NO_WRAP)
                val secretKey = getOrCreateSecretKey()
                val cipher = Cipher.getInstance(AES_GCM_TRANSFORMATION)
                cipher.init(Cipher.DECRYPT_MODE, secretKey, GCMParameterSpec(GCM_TAG_BITS, iv))
                String(cipher.doFinal(cipherBytes), Charsets.UTF_8).trim()
            }.onFailure { err ->
                Log.w(TAG, "Failed to decrypt API key ($prefKey): ${err.javaClass.simpleName}")
            }.getOrDefault("")
        }
    }

    fun saveGroupKey(groupId: Int, provider: SharedAiProvider, rawApiKey: String): Boolean {
        val clean = rawApiKey.filterNot { it.isWhitespace() || it.isISOControl() }
        if (clean.isBlank()) return false
        return encryptAndStorePref(groupPrefKey(groupId, provider), clean)
    }

    fun getGroupKey(groupId: Int, provider: SharedAiProvider): String =
        readAndDecryptPref(groupPrefKey(groupId, provider))

    fun hasGroupKey(groupId: Int, provider: SharedAiProvider): Boolean =
        getGroupKey(groupId, provider).isNotBlank()

    fun getMaskedGroupKey(groupId: Int, provider: SharedAiProvider): String =
        maskApiKey(getGroupKey(groupId, provider))

    fun clearGroupKey(groupId: Int, provider: SharedAiProvider) {
        synchronized(lock) {
            prefs.edit().remove(groupPrefKey(groupId, provider)).commit()
        }
    }

    fun clearGroupAll(groupId: Int) {
        synchronized(lock) {
            val edit = prefs.edit()
            SharedAiProvider.entries.forEach { provider ->
                edit.remove(groupPrefKey(groupId, provider))
            }
            edit.commit()
        }
    }

    fun saveKey(provider: ApiProviderKey, rawApiKey: String): Boolean {
        val shared = SharedAiProvider.fromApiProviderKey(provider)
        if (shared != null) {
            return saveGroupKey(cachedActiveGroupId, shared, rawApiKey)
        }
        val clean = rawApiKey.filterNot { it.isWhitespace() || it.isISOControl() }
        if (clean.isBlank()) return false
        return encryptAndStorePref(provider.prefKey, clean)
    }

    fun getKey(provider: ApiProviderKey): String {
        val shared = SharedAiProvider.fromApiProviderKey(provider)
        if (shared != null) {
            return getGroupKey(cachedActiveGroupId, shared)
        }
        return readAndDecryptPref(provider.prefKey)
    }

    fun hasKey(provider: ApiProviderKey): Boolean = getKey(provider).isNotBlank()

    fun clearKey(provider: ApiProviderKey) {
        val shared = SharedAiProvider.fromApiProviderKey(provider)
        if (shared != null) {
            clearGroupKey(cachedActiveGroupId, shared)
            return
        }
        synchronized(lock) {
            prefs.edit().remove(provider.prefKey).apply()
        }
    }

    fun clearAll() {
        synchronized(lock) {
            prefs.edit().clear().apply()
            cachedActiveGroupId = DEFAULT_GROUP_ID
        }
    }

    fun allSavedKeyValues(): List<String> {
        val values = linkedSetOf<String>()
        ApiProviderKey.entries.forEach { provider ->
            getKey(provider).takeIf { it.isNotBlank() }?.let { values.add(it) }
        }
        for (groupId in 1..MAX_API_GROUPS) {
            SharedAiProvider.entries.forEach { shared ->
                getGroupKey(groupId, shared).takeIf { it.isNotBlank() }?.let { values.add(it) }
            }
        }
        return values.toList()
    }

    fun getMaskedKey(provider: ApiProviderKey): String {
        val raw = getKey(provider)
        return maskApiKey(raw)
    }

    private fun getOrCreateSecretKey(): SecretKey {
        if (isRobolectricRuntime()) {
            robolectricFallbackKey?.let { return it }
            val gen = KeyGenerator.getInstance("AES").apply { init(256) }
            val created = SecretKeySpec(gen.generateKey().encoded, "AES")
            robolectricFallbackKey = created
            return created
        }

        val ks = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        val existing = ks.getKey(KEY_ALIAS, null) as? SecretKey
        if (existing != null) return existing

        val keyGenerator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        val spec = KeyGenParameterSpec.Builder(
            KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .setRandomizedEncryptionRequired(true)
            .build()
        keyGenerator.init(spec)
        return keyGenerator.generateKey()
    }

    private fun isRobolectricRuntime(): Boolean {
        return Build.FINGERPRINT.equals("robolectric", ignoreCase = true)
    }

    companion object {
        const val MAX_API_GROUPS = 6
        const val DEFAULT_GROUP_ID = 1
        private const val KEY_ACTIVE_GROUP_ID = "active_api_group_id"
        private const val KEY_LEGACY_GROUP1_MIGRATED = "legacy_group1_migrated_v1"

        fun maskApiKey(rawKey: String): String {
            val clean = rawKey.trim()
            if (clean.isBlank()) return ""
            if (clean.length <= 6) return "••••••"
            val suffix = clean.takeLast(4)
            return "••••••••$suffix"
        }
    }
}

object SecretRedactor {
    private val GEMINI_KEY_REGEX = Regex("AIza[0-9A-Za-z_\\-]{20,}")
    private val GROQ_KEY_REGEX = Regex("gsk_[0-9A-Za-z_\\-]{10,}")
    private val XAI_KEY_REGEX = Regex("xai-[0-9A-Za-z_\\-]{10,}")
    private val SK_KEY_REGEX = Regex("sk[_\\-][0-9A-Za-z_\\-]{10,}")
    private val BEARER_REGEX = Regex("(?i)(Authorization\\s*[:=]?\\s*Bearer\\s+|Bearer\\s+)[^\\s\"']+")
    private val QUERY_KEY_REGEX = Regex("(?i)([?&](?:key|api_key|token)=)[^&\\s\"']+")
    private val HEADER_KEY_REGEX = Regex("(?i)((?:x-goog-api-key|xi-api-key)\\s*[:=]\\s*)[^\\s\"']+")

    fun sanitize(rawText: String?, vararg knownSecrets: String): String {
        val base = rawText.orEmpty().trim()
        if (base.isBlank()) return ""
        var out = base
        for (secret in knownSecrets) {
            val s = secret.trim()
            if (s.length >= 6) {
                out = out.replace(s, "[REDACTED]")
            }
        }
        out = GEMINI_KEY_REGEX.replace(out, "[REDACTED_KEY]")
        out = GROQ_KEY_REGEX.replace(out, "[REDACTED_KEY]")
        out = XAI_KEY_REGEX.replace(out, "[REDACTED_KEY]")
        out = SK_KEY_REGEX.replace(out, "[REDACTED_KEY]")
        out = BEARER_REGEX.replace(out, "$1[REDACTED]")
        out = QUERY_KEY_REGEX.replace(out, "$1[REDACTED]")
        out = HEADER_KEY_REGEX.replace(out, "$1[REDACTED]")
        return if (out.length > 320) out.take(320) + "…" else out
    }
}
