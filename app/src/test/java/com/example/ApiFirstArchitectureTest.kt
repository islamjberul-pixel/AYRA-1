package com.example

import com.example.ai.AIEngine
import com.example.ai.AiTurnOutcome
import com.example.ai.GeminiClient
import com.example.ai.GeminiModelInfo
import com.example.ai.GrokClient
import com.example.data.repository.AiProviderType
import com.example.data.repository.AyraSettings
import com.example.security.ApiKeyStore
import com.example.security.SecretRedactor
import com.example.voice.AmbientWakeAudioEngine
import com.example.voice.CartesiaVoiceInfo
import com.example.voice.FemaleVoicePolicy
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class ApiFirstArchitectureTest {

    @Test
    fun `google_services json matches earn-money-e8092 RTDB project and package com_aistudio_ayraai_k7m2px`() {
        val candidates = listOf(
            File("app/google-services.json"),
            File("google-services.json")
        )
        val gsFile = candidates.firstOrNull { it.exists() }
        assertNotNull("app/google-services.json must exist", gsFile)

        val raw = gsFile!!.readText()
        assertTrue(
            "Expected earn-money-e8092 project_id",
            Regex("\"project_id\"\\s*:\\s*\"earn-money-e8092\"").containsMatchIn(raw)
        )
        assertTrue(
            "Expected earn-money-e8092 RTDB URL",
            Regex("\"firebase_url\"\\s*:\\s*\"https://earn-money-e8092-default-rtdb\\.firebaseio\\.com\"").containsMatchIn(raw)
        )
        assertTrue(
            "Expected package_name com.aistudio.ayraai.k7m2px",
            Regex("\"package_name\"\\s*:\\s*\"com\\.aistudio\\.ayraai\\.k7m2px\"").containsMatchIn(raw)
        )
    }

    @Test
    fun `api key masking and secret redactor never expose plaintext keys or authorization headers`() {
        assertEquals("", ApiKeyStore.maskApiKey(""))
        assertEquals("••••••", ApiKeyStore.maskApiKey("short"))
        assertEquals("••••••••ABCD", ApiKeyStore.maskApiKey("AIzaSyTestFakeKey1234567890ABCD"))

        val secretGemini = "AIzaSyRealLookingSecret9876543210XYZ"
        val secretGrok = "xai-testsecretkey9988776655"
        val secretCartesia = "sk_car_abcdef1234567890"
        val raw = "Failed calling https://api.example.com?key=$secretGemini with Authorization: Bearer $secretGrok and x-goog-api-key: $secretGemini or $secretCartesia"

        val clean = SecretRedactor.sanitize(raw, secretGemini, secretGrok, secretCartesia)
        assertFalse(clean.contains(secretGemini))
        assertFalse(clean.contains(secretGrok))
        assertFalse(clean.contains(secretCartesia))
        assertTrue(clean.contains("[REDACTED]"))
    }

    @Test
    fun `gemini capability filter excludes non-chat models and prefers highest-scoring Gemini chat model`() {
        assertFalse(GeminiClient.isModelUsableForChat("text-embedding-004", listOf("embedContent")))
        assertFalse(GeminiClient.isModelUsableForChat("imagen-3.0-generate-002", listOf("generateContent")))
        assertFalse(GeminiClient.isModelUsableForChat("veo-2.0-generate-001", listOf("generateContent")))
        assertFalse(GeminiClient.isModelUsableForChat("gemini-2.0-flash-native-audio-preview", listOf("generateContent")))
        assertFalse(GeminiClient.isModelUsableForChat("gemini-2.5-flash-tts", listOf("generateContent")))
        assertFalse(GeminiClient.isModelUsableForChat("gemini-2.0-flash-live-001", listOf("generateContent")))
        assertTrue(GeminiClient.isModelUsableForChat("gemma-3-27b-it", listOf("generateContent")))
        assertTrue(GeminiClient.isModelUsableForChat("gemini-2.5-flash", listOf("generateContent", "streamGenerateContent")))

        assertTrue(GeminiClient.isGemmaModel("gemma-3-27b-it"))
        assertFalse(GeminiClient.isGemmaModel("gemini-2.5-flash"))

        val gemma = GeminiModelInfo(
            id = "gemma-3-27b-it",
            displayName = "Gemma 3 27B",
            supportsJsonMode = false,
            supportsVision = false
        )
        val gemini25Flash = GeminiModelInfo(
            id = "gemini-2.5-flash",
            displayName = "Gemini 2.5 Flash",
            outputTokenLimit = 65536,
            supportsJsonMode = true,
            supportsVision = true
        )
        val chosen = GeminiClient.selectBestModel(listOf(gemma, gemini25Flash))
        assertEquals("gemini-2.5-flash", chosen.id)
        assertEquals("gemma-3-27b-it", GeminiClient.selectBestModel(listOf(gemma, gemini25Flash), preferredModelId = "gemma-3-27b-it").id)
    }

    @Test
    fun `grok model scoring and cartesia female-only TTS selection work dynamically`() {
        val grokChatModels = listOf("grok-3-mini-fast", "grok-3", "grok-2-1212")
        assertEquals("grok-3-mini-fast", GrokClient.selectBestGrokModel(grokChatModels, ""))
        assertEquals("grok-3", GrokClient.selectBestGrokModel(grokChatModels, "grok-3"))

        val voices = listOf(
            CartesiaVoiceInfo("m1", "Adam", "masculine", "bn"),
            CartesiaVoiceInfo("f_en", "Aria", "feminine", "en"),
            CartesiaVoiceInfo("f_bn", "Ananya", "feminine", "bn")
        )
        val picked = FemaleVoicePolicy.selectBestCartesiaFemaleVoice(voices)
        assertEquals("f_bn", picked?.voiceId)
    }

    @Test
    fun `ai engine fails fast without network calls when zero providers are connected`() = runTest {
        val engine = AIEngine(
            geminiClient = GeminiClient(null),
            grokClient = GrokClient(null)
        )
        val settings = AyraSettings() // pure unconfigured defaults

        assertEquals(emptyList<AiProviderType>(), AIEngine.resolveProviderOrder(settings))
        assertEquals("সংযুক্ত নয়", settings.effectiveGeminiModelLabel())
        assertEquals("সংযুক্ত নয়", settings.effectiveGrokModelLabel())

        val outcome = engine.processTurn(
            userText = "হ্যালো আয়রা",
            history = emptyList(),
            memories = emptyList(),
            settings = settings
        )
        assertTrue(outcome is AiTurnOutcome.Error)
        val err = outcome as AiTurnOutcome.Error
        assertTrue(err.isAppCheckOrConfig)
        assertTrue(err.message.contains("API Connect"))

        val streamRes = engine.streamConversationalReply(
            userText = "একটা গল্প বলো",
            history = emptyList(),
            memories = emptyList(),
            settings = settings,
            onPartialDisplay = {},
            onSentenceReady = {}
        )
        assertTrue(streamRes.isFailure)
        assertTrue(streamRes.exceptionOrNull()?.message.orEmpty().contains("API Connect"))
    }

    @Test
    fun `ambient wake audio thresholds and cooldowns are hardened to prevent mic false triggers`() {
        assertTrue(AmbientWakeAudioEngine.SPEECH_ONSET_THRESHOLD >= 0.06f)
        assertTrue(AmbientWakeAudioEngine.REQUIRED_CONSECUTIVE_FRAMES >= 3)
        assertTrue(AmbientWakeAudioEngine.DEFAULT_COOLDOWN_MS >= 4000L)
    }
}
