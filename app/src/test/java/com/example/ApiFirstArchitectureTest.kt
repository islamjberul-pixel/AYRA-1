package com.example

import com.example.ai.AIEngine
import com.example.ai.AiTurnOutcome
import com.example.ai.GeminiClient
import com.example.ai.GeminiModelInfo
import com.example.ai.GroqClient
import com.example.ai.OptionalAiProtocol
import com.example.ai.OptionalModelInfo
import com.example.ai.OptionalProviderPreset
import com.example.ai.UniversalOptionalAiClient
import com.example.data.repository.AiProviderType
import com.example.data.repository.AyraSettings
import com.example.network.NetworkResilience
import com.example.security.ApiKeyStore
import com.example.security.SecretRedactor
import com.example.voice.AmbientWakeAudioEngine
import com.example.voice.CartesiaVoiceInfo
import com.example.voice.FemaleVoicePolicy
import com.example.voice.VoiceEngine
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume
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
        Assume.assumeNotNull("app/google-services.json not present in workspace", gsFile)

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
    fun `api key cleaning, masking, HTTPS validation, and secret redactor never expose plaintext keys`() {
        assertEquals("", ApiKeyStore.maskApiKey(""))
        assertEquals("••••••", ApiKeyStore.maskApiKey("short"))
        assertEquals("••••••••ABCD", ApiKeyStore.maskApiKey("AIzaSyTestFakeKey1234567890ABCD"))

        assertEquals(
            "AIzaSyCleanedKey998877",
            NetworkResilience.cleanApiKey("  AIzaSyCleaned\nKey\t998877  ")
        )
        assertTrue(NetworkResilience.validateHttpsBaseUrl("http://insecure.example.com/v1").isFailure)
        assertTrue(NetworkResilience.validateHttpsBaseUrl("https://api.openai.com/v1/").isSuccess)
        assertEquals(
            "https://api.openai.com/v1",
            NetworkResilience.validateHttpsBaseUrl("  https://api.openai.com/v1/  ").getOrNull()
        )

        val secretGemini = "AIzaSyRealLookingSecret9876543210XYZ"
        val secretGroq = "gsk_testgroqsecretkey9988776655"
        val secretOptional = "sk-proj-optionaltestsecret1234567890"
        val secretCartesia = "sk_car_abcdef1234567890"
        val raw = "Failed calling https://api.example.com?key=$secretGemini with Authorization: Bearer $secretGroq, Optional: $secretOptional, Cartesia: $secretCartesia"

        val clean = SecretRedactor.sanitize(raw, secretGemini, secretGroq, secretOptional, secretCartesia)
        assertFalse(clean.contains(secretGemini))
        assertFalse(clean.contains(secretGroq))
        assertFalse(clean.contains(secretOptional))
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
    fun `dedicated official Groq model filter and scoring work separately from xAI`() {
        assertTrue(GroqClient.isModelUsableForChat("llama-3.3-70b-versatile"))
        assertTrue(GroqClient.isModelUsableForChat("llama-3.1-8b-instant"))
        assertFalse(GroqClient.isModelUsableForChat("whisper-large-v3"))
        assertFalse(GroqClient.isModelUsableForChat("playai-tts"))
        assertFalse(GroqClient.isModelUsableForChat("llama-guard-3-8b"))
        assertFalse(GroqClient.isModelUsableForChat("llama-3.3-70b-versatile", active = false))

        val groqChatModels = listOf("llama-3.1-8b-instant", "llama-3.3-70b-versatile", "qwen-qwq-32b")
        assertEquals("llama-3.3-70b-versatile", GroqClient.selectBestGroqModel(groqChatModels, ""))
        assertEquals("llama-3.1-8b-instant", GroqClient.selectBestGroqModel(groqChatModels, "llama-3.1-8b-instant"))

        val voices = listOf(
            CartesiaVoiceInfo("m1", "Adam", "masculine", "bn"),
            CartesiaVoiceInfo("f_en", "Aria", "feminine", "en"),
            CartesiaVoiceInfo("f_bn", "Ananya", "feminine", "bn")
        )
        val picked = FemaleVoicePolicy.selectBestCartesiaFemaleVoice(voices)
        assertEquals("f_bn", picked?.voiceId)
    }

    @Test
    fun `universal optional AI client validates endpoints, selects protocols, and chooses best models cleanly`() {
        assertEquals(
            "https://api.openai.com/v1",
            UniversalOptionalAiClient.resolveAndValidateBaseUrl(OptionalProviderPreset.OPENAI_OFFICIAL, "").getOrNull()
        )
        assertEquals(
            "https://api.x.ai/v1",
            UniversalOptionalAiClient.resolveAndValidateBaseUrl(OptionalProviderPreset.XAI_GROK, "").getOrNull()
        )
        assertEquals(
            "https://api.groq.com/openai/v1",
            UniversalOptionalAiClient.resolveAndValidateBaseUrl(OptionalProviderPreset.GROQ_OFFICIAL, "").getOrNull()
        )
        assertTrue(
            UniversalOptionalAiClient.resolveAndValidateBaseUrl(OptionalProviderPreset.OPENAI_COMPATIBLE, "").isFailure
        )

        assertEquals(
            OptionalAiProtocol.GEMINI_REST,
            UniversalOptionalAiClient.resolveProtocol(
                OptionalProviderPreset.OPENAI_COMPATIBLE,
                "https://generativelanguage.googleapis.com/v1beta"
            )
        )
        assertEquals(
            OptionalAiProtocol.OPENAI_COMPATIBLE,
            UniversalOptionalAiClient.resolveProtocol(
                OptionalProviderPreset.OPENROUTER,
                "https://openrouter.ai/api/v1"
            )
        )

        assertEquals(
            "https://api.openai.com/v1/models",
            UniversalOptionalAiClient.buildModelsEndpoint("https://api.openai.com/v1/chat/completions")
        )
        assertEquals(
            "https://api.openai.com/v1/chat/completions",
            UniversalOptionalAiClient.buildChatCompletionsEndpoint("https://api.openai.com/v1")
        )

        assertTrue(UniversalOptionalAiClient.isOpenAiCompatibleChatModel("gpt-4o-mini"))
        assertFalse(UniversalOptionalAiClient.isOpenAiCompatibleChatModel("text-embedding-3-large"))
        assertFalse(UniversalOptionalAiClient.isOpenAiCompatibleChatModel("dall-e-3"))

        val models = listOf(
            OptionalModelInfo(id = "gpt-3.5-turbo", displayName = "GPT-3.5 Turbo"),
            OptionalModelInfo(id = "gpt-4o-mini", displayName = "GPT-4o Mini"),
            OptionalModelInfo(id = "gpt-4o", displayName = "GPT-4o")
        )
        assertEquals("gpt-4o-mini", UniversalOptionalAiClient.selectBestOptionalModel(models).id)
        assertEquals("gpt-4o", UniversalOptionalAiClient.selectBestOptionalModel(models, "gpt-4o").id)
    }

    @Test
    fun `voice brand pronunciation normalizes AYRA AI to Bengali Ayra without altering other speech`() {
        assertEquals(
            "হ্যালো শাহী! আমি আয়রা। তোমাকে কীভাবে সাহায্য করতে পারি?",
            VoiceEngine.normalizeBrandPronunciation("হ্যালো শাহী! আমি AYRA AI। তোমাকে কীভাবে সাহায্য করতে পারি?")
        )
        assertEquals(
            "আমি আয়রা, তোমার অ্যাসিস্ট্যান্ট।",
            VoiceEngine.normalizeBrandPronunciation("আমি ayra, তোমার অ্যাসিস্ট্যান্ট।")
        )
        assertEquals(
            "আয়রা এখন শুনছে।",
            VoiceEngine.normalizeBrandPronunciation("এ ওয়াই আর এ এখন শুনছে।")
        )
    }

    @Test
    fun `ai engine fails fast without network calls when zero providers are connected`() = runTest {
        val engine = AIEngine(
            geminiClient = GeminiClient(null),
            groqClient = GroqClient(null),
            optionalClient = UniversalOptionalAiClient(null)
        )
        val settings = AyraSettings() // pure unconfigured defaults

        assertEquals(emptyList<AiProviderType>(), AIEngine.resolveProviderOrder(settings))
        assertEquals("সংযুক্ত নয়", settings.effectiveGeminiModelLabel())
        assertEquals("সংযুক্ত নয়", settings.effectiveGroqModelLabel())
        assertEquals("সংযুক্ত নয়", settings.effectiveOptionalModelLabel())

        val outcome = engine.processTurn(
            userText = "হ্যালো আয়রা",
            history = emptyList(),
            memories = emptyList(),
            settings = settings
        )
        assertTrue(outcome is AiTurnOutcome.Error)
        val err = outcome as AiTurnOutcome.Error
        assertTrue(err.isAppCheckOrConfig)
        assertTrue(err.message.contains("API KEY SETTINGS"))

        val streamRes = engine.streamConversationalReply(
            userText = "একটা গল্প বলো",
            history = emptyList(),
            memories = emptyList(),
            settings = settings,
            onPartialDisplay = {},
            onSentenceReady = {}
        )
        assertTrue(streamRes.isFailure)
        assertTrue(streamRes.exceptionOrNull()?.message.orEmpty().contains("API KEY SETTINGS"))
    }

    @Test
    fun `ambient wake audio thresholds and cooldowns are hardened to prevent mic false triggers`() {
        assertTrue(AmbientWakeAudioEngine.SPEECH_ONSET_THRESHOLD >= 0.06f)
        assertTrue(AmbientWakeAudioEngine.REQUIRED_CONSECUTIVE_FRAMES >= 3)
        assertTrue(AmbientWakeAudioEngine.DEFAULT_COOLDOWN_MS >= 4000L)
    }
}
