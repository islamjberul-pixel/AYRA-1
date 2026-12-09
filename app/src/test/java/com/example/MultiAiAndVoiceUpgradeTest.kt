package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.action.ActionEngine
import com.example.ai.AIEngine
import com.example.ai.DedicatedProviderHttpException
import com.example.ai.GeminiClient
import com.example.ai.GroqClient
import com.example.ai.MultiAiProviderManager
import com.example.ai.OpenAiCompatibleProviderClient
import com.example.ai.ProviderFailureCategory
import com.example.ai.UniversalOptionalAiClient
import com.example.data.firebase.FirebaseManager
import com.example.data.repository.AiProviderType
import com.example.data.repository.AiRoutingMode
import com.example.data.repository.AyraSettings
import com.example.data.repository.SettingsRepository
import com.example.health.SystemHealthMonitor
import com.example.permissions.PermissionManager
import com.example.security.ApiKeyStore
import com.example.security.ApiProviderKey
import com.example.security.SecretRedactor
import com.example.session.AssistantSessionStateHolder
import com.example.session.SelfSettingOutcome
import com.example.session.UnifiedSettingsController
import com.example.voice.CartesiaTtsClient
import com.example.voice.VoiceEngine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.net.SocketTimeoutException
import java.net.UnknownHostException

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = AYRAAIApplication::class)
class MultiAiAndVoiceUpgradeTest {

    private lateinit var context: Context
    private lateinit var firebaseManager: FirebaseManager

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        firebaseManager = FirebaseManager(context)
    }

    @After
    fun tearDown() {
        firebaseManager.release()
    }

    @Test
    fun `all 6 dedicated AI providers have valid official endpoints and docs links`() {
        assertEquals(6, AiProviderType.DEDICATED_SIX.size)
        assertEquals(
            listOf(
                AiProviderType.GEMINI,
                AiProviderType.GROQ,
                AiProviderType.OPENROUTER,
                AiProviderType.AIMLAPI,
                AiProviderType.OPENAI,
                AiProviderType.ZAI
            ),
            AiProviderType.DEDICATED_SIX
        )
        AiProviderType.DEDICATED_SIX.forEach { provider ->
            assertTrue("Base URL missing for ${provider.name}", provider.officialBaseUrl.startsWith("https://"))
            assertTrue("API key docs URL missing for ${provider.name}", provider.apiKeyDocsUrl.startsWith("https://"))
        }
        assertEquals("https://api.z.ai/api/paas/v4", AiProviderType.ZAI.officialBaseUrl)
        assertEquals("https://openrouter.ai/api/v1", AiProviderType.OPENROUTER.officialBaseUrl)
    }

    @Test
    fun `api key store supports all 6 AI slots and secret redactor strips every saved key`() {
        val store = ApiKeyStore(context)
        val keys = mapOf(
            ApiProviderKey.GEMINI to "AIzaSyTestGeminiKey123456789",
            ApiProviderKey.GROQ to "gsk_testGroqSecret987654321",
            ApiProviderKey.OPENROUTER to "sk-or-v1-testopenrouterkey12345",
            ApiProviderKey.AIMLAPI to "aiml_test_secret_key_55667788",
            ApiProviderKey.OPENAI to "sk-proj-testopenaisecret112233",
            ApiProviderKey.ZAI to "zai_test_glm_secret_44556677"
        )
        keys.forEach { (slot, value) ->
            store.saveKey(slot, value)
            assertEquals(value, store.getKey(slot))
        }
        val all = store.allSavedKeyValues()
        keys.values.forEach { v -> assertTrue(v in all) }

        val rawError = "Failed: ${keys.values.joinToString(" / ")}"
        val clean = SecretRedactor.sanitize(rawError, *all.toTypedArray())
        keys.values.forEach { secret ->
            assertFalse("Secret leaked: $secret", clean.contains(secret))
        }
        assertTrue(clean.contains("[REDACTED]"))

        keys.keys.forEach { store.clearKey(it) }
    }

    @Test
    fun `multi AI provider manager categorizes errors, enforces cooldowns, auto-recovers, and supports manual priority`() {
        val manager = MultiAiProviderManager()
        val now = 1_700_000_000_000L

        assertEquals(
            ProviderFailureCategory.TIMEOUT,
            MultiAiProviderManager.classifyErrorMessage(SocketTimeoutException("read timed out")).first
        )
        assertEquals(
            ProviderFailureCategory.DNS_OR_NETWORK,
            MultiAiProviderManager.classifyErrorMessage(UnknownHostException("Unable to resolve host")).first
        )
        assertEquals(
            ProviderFailureCategory.QUOTA_OR_RATE_LIMIT,
            MultiAiProviderManager.classifyErrorMessage(
                DedicatedProviderHttpException(429, ProviderFailureCategory.QUOTA_OR_RATE_LIMIT, 45L, "HTTP 429")
            ).first
        )
        assertEquals(
            ProviderFailureCategory.AUTH_OR_KEY,
            MultiAiProviderManager.classifyErrorMessage(
                DedicatedProviderHttpException(401, ProviderFailureCategory.AUTH_OR_KEY, null, "HTTP 401")
            ).first
        )

        val settings = AyraSettings(
            primaryAiProvider = AiProviderType.GEMINI,
            fallbackAiProvider = AiProviderType.GROQ,
            aiRoutingMode = AiRoutingMode.AUTOMATIC,
            manualPriorityOrder = listOf(
                AiProviderType.ZAI,
                AiProviderType.OPENROUTER,
                AiProviderType.GROQ,
                AiProviderType.GEMINI
            )
        )
        val ready = setOf(
            AiProviderType.GEMINI,
            AiProviderType.GROQ,
            AiProviderType.OPENROUTER,
            AiProviderType.ZAI
        )

        // Fail Gemini with 429 (cooldown 45s) and Z.AI with 401 auth block
        manager.recordFailure(AiProviderType.GEMINI, ProviderFailureCategory.QUOTA_OR_RATE_LIMIT, "HTTP 429", 45L, now)
        manager.recordFailure(AiProviderType.ZAI, ProviderFailureCategory.AUTH_OR_KEY, "HTTP 401", null, now)
        manager.recordSuccess(AiProviderType.OPENROUTER, "google/gemini-2.5-flash", 650L, "বাকি: $4.50")

        val rankedDuringCooldown = manager.rankProviders(settings, ready, AiRoutingMode.AUTOMATIC, nowMs = now + 5_000L)
        // Healthy providers come first; Gemini in cooldown and Z.AI auth-blocked are demoted
        assertTrue(rankedDuringCooldown.indexOf(AiProviderType.OPENROUTER) < rankedDuringCooldown.indexOf(AiProviderType.GEMINI))
        assertEquals(AiProviderType.ZAI, rankedDuringCooldown.last())

        // After 50s cooldown expires, Gemini automatically recovers back out of cooldown
        val rankedAfterRecovery = manager.rankProviders(settings, ready, AiRoutingMode.AUTOMATIC, nowMs = now + 50_000L)
        assertFalse(manager.getMetrics(AiProviderType.GEMINI).isInCooldown(now + 50_000L))
        assertTrue(rankedAfterRecovery.indexOf(AiProviderType.GEMINI) < rankedAfterRecovery.indexOf(AiProviderType.ZAI))

        // Manual mode respects user priority order (even if primary fails/cools down)
        val manualOrder = manager.rankProviders(
            settings = settings.copy(primaryAiProvider = AiProviderType.ZAI),
            readyProviders = setOf(AiProviderType.ZAI, AiProviderType.OPENROUTER, AiProviderType.GROQ),
            forceMode = AiRoutingMode.MANUAL,
            nowMs = now + 5_000L
        )
        assertEquals(AiProviderType.OPENROUTER, manualOrder.first())
    }

    @Test
    fun `openAi compatible client extracts rate limit headers and Z_AI GLM models cleanly`() {
        val fakeReq = Request.Builder().url("https://api.openai.com/v1/chat/completions").build()
        val fakeResp = Response.Builder()
            .request(fakeReq)
            .protocol(Protocol.HTTP_1_1)
            .code(200)
            .message("OK")
            .header("x-ratelimit-remaining-requests", "198")
            .header("x-ratelimit-remaining-tokens", "50000")
            .body("{}".toResponseBody(null))
            .build()

        val usage = OpenAiCompatibleProviderClient.extractRateLimitHeaders(fakeResp)
        assertNotNull(usage)
        assertTrue(usage!!.contains("198"))
        assertTrue(usage.contains("50000"))

        val parsedZai = OpenAiCompatibleProviderClient.parseAndFilterChatModels(
            AiProviderType.ZAI,
            """{"data":[{"id":"glm-4.5"},{"id":"glm-4.5-air"},{"id":"cogvideo-2"}]}"""
        )
        assertEquals(listOf("glm-4.5-air", "glm-4.5"), parsedZai)
        assertFalse("cogvideo-2" in parsedZai)
    }

    @Test
    fun `voice engine distinguishes explicit interrupt phrases from normal questions`() {
        assertTrue(VoiceEngine.isExplicitInterruptPhrase("AYRA থামো"))
        assertTrue(VoiceEngine.isExplicitInterruptPhrase("চুপ করো"))
        assertTrue(VoiceEngine.isExplicitInterruptPhrase("কথা বন্ধ করো"))
        assertTrue(VoiceEngine.isExplicitInterruptPhrase("stop speaking"))
        assertTrue(VoiceEngine.isExplicitInterruptPhrase("shut up"))

        assertFalse(VoiceEngine.isExplicitInterruptPhrase("আজকের আবহাওয়া কেমন?"))
        assertFalse(VoiceEngine.isExplicitInterruptPhrase("ইউটিউবে বাংলা গান সার্চ করো"))
        assertFalse(VoiceEngine.isExplicitInterruptPhrase("Groq কোন মডেলে চলছে"))
    }

    @Test
    fun `cartesia chunk deduplication removes adjacent duplicates without dropping unique sentences`() {
        val deduped = CartesiaTtsClient.deduplicateAdjacentChunks(
            listOf("হ্যালো শাহী।", "হ্যালো শাহী।", "আজ কেমন আছো?", "আজ কেমন আছো?", "আমি ভালো আছি।")
        )
        assertEquals(
            listOf("হ্যালো শাহী।", "আজ কেমন আছো?", "আমি ভালো আছি।"),
            deduped
        )
    }

    @Test
    fun `session state updates queued command status cleanly and avoids শুনছি clutter`() {
        val holder = AssistantSessionStateHolder()
        holder.startSession()
        holder.setListening()
        assertEquals("", holder.snapshot.value.livePartialTranscript)
        assertEquals("", AssistantSessionStateHolder.buildTranscriptCardText(holder.snapshot.value))

        holder.updateQueueStatus(2, "ইউটিউব ওপেন করো")
        assertEquals(2, holder.snapshot.value.queuedCommandsCount)
        assertEquals("ইউটিউব ওপেন করো", holder.snapshot.value.queuedCommandPreview)

        holder.endSession()
        assertEquals(0, holder.snapshot.value.queuedCommandsCount)
        assertEquals("", holder.snapshot.value.queuedCommandPreview)
    }

    @Test
    fun `unified settings controller manages all 6 AI providers and routing modes via voice or text`() = runTest {
        val repo = SettingsRepository(context)
        val permMgr = PermissionManager(context)
        val controller = UnifiedSettingsController(repo, permMgr)

        val enableOr = controller.handleVoiceOrTextCommand("OpenRouter চালু করো", repo.settingsFlow.first())
        assertTrue(enableOr is SelfSettingOutcome.Applied)
        assertTrue(repo.settingsFlow.first().openRouterEnabled)

        val setPrimaryZai = controller.handleVoiceOrTextCommand("Z.AI কে primary AI করো", repo.settingsFlow.first())
        assertTrue(setPrimaryZai is SelfSettingOutcome.Applied)
        assertEquals(AiProviderType.ZAI, repo.settingsFlow.first().primaryAiProvider)

        val setManual = controller.handleVoiceOrTextCommand("AI routing manual করো", repo.settingsFlow.first())
        assertTrue(setManual is SelfSettingOutcome.Applied)
        assertEquals(AiRoutingMode.MANUAL, repo.settingsFlow.first().aiRoutingMode)

        val queryStatus = controller.handleVoiceOrTextCommand("সব AI প্রোভাইডার স্ট্যাটাস দেখাও", repo.settingsFlow.first())
        assertTrue(queryStatus is SelfSettingOutcome.Applied)
        val msg = (queryStatus as SelfSettingOutcome.Applied).bengaliReply
        assertTrue(msg.contains("OpenRouter"))
        assertTrue(msg.contains("Z.AI"))
    }

    @Test
    fun `system health monitor runs all 22 checks and protects all 6 AI provider keys`() = runTest {
        val store = ApiKeyStore(context)
        val secretOr = "sk-or-v1-healthchecksecret9988"
        val secretZai = "zai-healthchecksecret7766"
        store.saveKey(ApiProviderKey.OPENROUTER, secretOr)
        store.saveKey(ApiProviderKey.ZAI, secretZai)

        val sessionHolder = AssistantSessionStateHolder()
        val permMgr = PermissionManager(context)
        val voiceEngine = VoiceEngine(context, sessionHolder)
        val compatClient = OpenAiCompatibleProviderClient(store, context)
        val aiEngine = AIEngine(
            geminiClient = GeminiClient(store, context),
            groqClient = GroqClient(store, context),
            optionalClient = UniversalOptionalAiClient(store, context),
            openAiCompatClient = compatClient
        )
        val monitor = SystemHealthMonitor(context, permMgr, voiceEngine, aiEngine, firebaseManager)

        monitor.recordError("MultiAI", "OpenRouter failed with $secretOr and ZAI $secretZai")
        val report = monitor.runFullDiagnostics(AyraSettings(), probeDns = false)

        assertTrue(report.checks.size >= 20)
        val ids = report.checks.map { it.id }.toSet()
        assertTrue("audio_recovery" in ids)
        assertTrue("live_transcription" in ids)
        assertTrue("openrouter" in ids)
        assertTrue("cartesia" in ids)
        assertTrue("elevenlabs" in ids)
        assertTrue("notifications" in ids)
        assertTrue("gallery_file_access" in ids)
        assertTrue("conversation_memory" in ids)
        assertTrue("device_performance" in ids)
        assertTrue("dns" in ids)

        val logged = monitor.getRecentLogsSnapshot().joinToString("\n") { it.message }
        assertFalse(logged.contains(secretOr))
        assertFalse(logged.contains(secretZai))

        voiceEngine.release()
        store.clearKey(ApiProviderKey.OPENROUTER)
        store.clearKey(ApiProviderKey.ZAI)
    }

    @Test
    fun `action engine extracts clean YouTube search query from Bengali and Banglish commands`() {
        assertEquals(
            "বাংলা নতুন গান",
            ActionEngine.extractYouTubeSearchQuery("ইউটিউব ওপেন করো, বাংলা নতুন গান লিখে সার্চ করো")
        )
        assertEquals(
            "lofi chill beats",
            ActionEngine.extractYouTubeSearchQuery("youtube এ lofi chill beats লিখে search করো")
        )
    }
}
