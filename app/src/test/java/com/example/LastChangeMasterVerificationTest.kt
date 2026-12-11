package com.example

import android.content.Context
import android.graphics.Bitmap
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.test.core.app.ApplicationProvider
import com.example.accessibility.ScreenSnapshot
import com.example.accessibility.ScreenUiElement
import com.example.accessibility.ScreenUiRole
import com.example.action.ActionEngine
import com.example.action.AppInstallAvailability
import com.example.action.NonIdempotentActionGuard
import com.example.action.PendingSensitiveAction
import com.example.ai.AIEngine
import com.example.ai.AiDepartment
import com.example.ai.AiDepartmentOrchestrator
import com.example.ai.AiProviderDiagnostics
import com.example.ai.AyraIntentType
import com.example.ai.GeminiClient
import com.example.ai.GroqClient
import com.example.ai.MultiAiProviderManager
import com.example.ai.OpenAiCompatibleProviderClient
import com.example.ai.RespondingAiRole
import com.example.ai.UniversalOptionalAiClient
import com.example.data.firebase.BackendStatus
import com.example.data.repository.AiProviderType
import com.example.data.repository.AiRoutingMode
import com.example.data.repository.ApiGroupConfig
import com.example.data.repository.ApiGroupProviderSlot
import com.example.data.repository.AyraSettings
import com.example.data.repository.TtsProviderType
import com.example.engine.AdaptiveDeviceCompatibilityEngine
import com.example.engine.BrainExecutionPath
import com.example.engine.ConfidenceDecision
import com.example.engine.ConfidenceDecisionEngine
import com.example.engine.FastIntentRouter
import com.example.engine.FeedbackLearningEngine
import com.example.engine.HybridLocalCloudBrain
import com.example.engine.KnowledgeEngine
import com.example.engine.MultiAgentEngine
import com.example.engine.MultimodalTurnInput
import com.example.engine.MultimodalUnderstandingEngine
import com.example.engine.ParallelContextAnalyzer
import com.example.engine.PredictivePlanningEngine
import com.example.engine.QueuedAssistantTask
import com.example.engine.SafetyEngine
import com.example.engine.SafetyEvaluation
import com.example.engine.SmartContextCache
import com.example.engine.SmartRecoveryEngine
import com.example.engine.TaskQueueEngine
import com.example.health.SystemHealthMonitor
import com.example.overlay.FloatingOrbService
import com.example.screen.ScreenContextEngine
import com.example.screen.ScreenReferenceResolution
import com.example.screen.SecureScreenGuard
import com.example.security.ApiKeyStore
import com.example.security.SecretRedactor
import com.example.security.SharedAiProvider
import com.example.session.AssistantPhase
import com.example.session.AssistantSessionStateHolder
import com.example.session.VoiceCloneUiState
import com.example.system.ShizukuModule
import com.example.system.ShizukuStatus
import com.example.ui.screens.ApiKeyGroupsScreen
import com.example.ui.screens.PermissionsScreen
import com.example.ui.screens.SettingsBackendScreen
import com.example.ui.screens.VoiceHomeScreen
import com.example.ui.theme.AyraTheme
import com.example.voice.AudioSessionDiagnostics
import com.example.voice.CartesiaStatus
import com.example.voice.ElevenLabsStatus
import com.example.voice.ElevenLabsSubscriptionInfo
import com.example.voice.NativeFemaleTtsStatus
import com.example.voice.VoiceCloneClipState
import com.example.voice.VoiceUiState
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowSettings
import java.io.File

/**
 * Verification Suite for AYRA AI Last Change Master Prompt:
 * Covers Section M checks (API key groups 1..6, Department orchestration, separated API vs TTS settings,
 * removed voice cloning UI, unified Voice Home + STARTING phase + Power ON/OFF, single floating orb,
 * 3-layer screen understanding + consent, ScreenContextEngine relative/stale checks, Shizuku safe absence,
 * phonetic Next + multi-match disambiguation + non-idempotent guard, 21 modular engines, SecretRedactor,
 * and 10x repeatability loops).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = AYRAAIApplication::class)
class LastChangeMasterVerificationTest {

    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        AudioSessionDiagnostics.resetForTest()
    }

    @After
    fun tearDown() {
        AudioSessionDiagnostics.resetForTest()
    }

    private fun readSource(relativePath: String): String {
        val f1 = File(relativePath)
        val f2 = File("app/$relativePath")
        return when {
            f1.exists() -> f1.readText()
            f2.exists() -> f2.readText()
            else -> ""
        }
    }

    @Test
    fun `check 1-3 - six API key groups remain isolated and SecretRedactor scrubs keys across all groups`() {
        val store = ApiKeyStore(context)
        repeat(10) { iter ->
            for (g in 1..ApiKeyStore.MAX_API_GROUPS) {
                store.saveGroupKey(g, SharedAiProvider.OPENROUTER, "sk-or-g${g}-secret-${iter}-abcdef")
                store.saveGroupKey(g, SharedAiProvider.GEMINI, "AIzaSyGroup${g}KeySecret${iter}xyz")
                store.saveGroupKey(g, SharedAiProvider.GROQ, "gsk_group_${g}_token_${iter}_mnopqr")
            }

            // Editing or clearing Group 3 must NOT leak into or delete Group 1 or Group 6
            store.clearGroupKey(3, SharedAiProvider.OPENROUTER)
            assertFalse(store.hasGroupKey(3, SharedAiProvider.OPENROUTER))
            assertTrue(store.hasGroupKey(1, SharedAiProvider.OPENROUTER))
            assertTrue(store.hasGroupKey(6, SharedAiProvider.OPENROUTER))
            assertEquals("sk-or-g1-secret-${iter}-abcdef", store.getGroupKey(1, SharedAiProvider.OPENROUTER))
            assertEquals("AIzaSyGroup3KeySecret${iter}xyz", store.getGroupKey(3, SharedAiProvider.GEMINI))

            val allKeys = store.allSavedKeyValues()
            assertTrue(allKeys.size >= 17)
            val leakedSample = "Error with sk-or-g6-secret-${iter}-abcdef and gsk_group_4_token_${iter}_mnopqr"
            val redacted = SecretRedactor.sanitize(leakedSample, *allKeys.toTypedArray())
            assertFalse(redacted.contains("sk-or-g6-secret-${iter}-abcdef"))
            assertFalse(redacted.contains("gsk_group_4_token_${iter}_mnopqr"))
        }
        for (g in 1..ApiKeyStore.MAX_API_GROUPS) {
            store.clearGroupAll(g)
        }
    }

    @Test
    fun `check 4-7 - department orchestrator handles 1 2 or 3 providers vision requirement and paid guard across 10 runs`() {
        val orchestrator = AiDepartmentOrchestrator()
        val multiAgent = MultiAgentEngine(orchestrator)
        repeat(10) {
            // Case A: Single Gemini key in Group 2 -> handles all non-blocked tasks cleanly
            val singleGroupSettings = AyraSettings(
                activeApiGroupId = 2,
                geminiEnabled = true,
                geminiConnectedMeta = true,
                geminiModelId = "gemini-2.5-flash",
                apiGroups = mapOf(
                    2 to ApiGroupConfig(
                        groupId = 2,
                        gemini = ApiGroupProviderSlot(
                            enabled = true,
                            connectedMeta = true,
                            selectedModelId = "gemini-2.5-flash"
                        )
                    )
                )
            )
            val d1 = multiAgent.selectDepartmentAndProviders(
                userText = "গল্প শোনাও",
                settings = singleGroupSettings
            )
            assertEquals(AiDepartment.MAIN_BRAIN, d1.department)
            assertEquals(listOf(AiProviderType.GEMINI), d1.orderedProviders)
            assertTrue(d1.capabilitySupported)

            // Case B: Three providers configured in Group 1 + Vision request -> picks vision-capable provider
            val fullGroupSettings = AyraSettings(
                activeApiGroupId = 1,
                aiRoutingMode = AiRoutingMode.AUTOMATIC,
                openRouterEnabled = true,
                openRouterConnectedMeta = true,
                openRouterModelId = "qwen/qwen-2.5-72b-instruct:free",
                geminiEnabled = true,
                geminiConnectedMeta = true,
                geminiModelId = "gemini-2.5-flash",
                groqEnabled = true,
                groqConnectedMeta = true,
                groqModelId = "llama-3.3-70b-versatile",
                apiGroups = mapOf(
                    1 to ApiGroupConfig(
                        groupId = 1,
                        openRouter = ApiGroupProviderSlot(
                            enabled = true,
                            connectedMeta = true,
                            selectedModelId = "qwen/qwen-2.5-72b-instruct:free"
                        ),
                        gemini = ApiGroupProviderSlot(
                            enabled = true,
                            connectedMeta = true,
                            selectedModelId = "gemini-2.5-flash"
                        ),
                        groq = ApiGroupProviderSlot(
                            enabled = true,
                            connectedMeta = true,
                            selectedModelId = "llama-3.3-70b-versatile"
                        )
                    )
                )
            )
            val dVision = multiAgent.selectDepartmentAndProviders(
                userText = "এই ছবিতে কী লেখা আছে",
                settings = fullGroupSettings,
                hasVisualInput = true,
                requiresImageVision = true
            )
            assertEquals(AiDepartment.VISION, dVision.department)
            assertTrue(dVision.capabilitySupported)
            assertEquals(AiProviderType.GEMINI, dVision.orderedProviders.first())

            // Case C: Action / Research / Coding / Recovery departments classify distinctly
            assertEquals(
                AiDepartment.ACTION,
                orchestrator.classifyDepartment("হোয়াটসঅ্যাপে মেসেজ পাঠাও", false, AyraIntentType.WHATSAPP_MESSAGE)
            )
            assertEquals(
                AiDepartment.RESEARCH,
                orchestrator.classifyDepartment("আজকের খবর ও আবহাওয়া বলো", false, AyraIntentType.NEWS_INFO)
            )
            assertEquals(
                AiDepartment.CREATOR_CODING,
                orchestrator.classifyDepartment("Kotlin code bug fix করো", false, null)
            )
            assertEquals(
                AiDepartment.SYSTEM_RECOVERY,
                orchestrator.classifyDepartment("সিস্টেম হেলথ সমস্যা চেক করো", false, AyraIntentType.SYSTEM_HEALTH_CHECK)
            )
        }

        // Paid-model protection check
        assertTrue(
            OpenAiCompatibleProviderClient.hasFreeTierConstraintConflict(
                provider = AiProviderType.OPENROUTER,
                currentModelId = "qwen/qwen-2.5-72b-instruct:free",
                candidateModelId = "openai/gpt-4o",
                paidSwitchApproved = false,
                hasPositiveBalance = false
            )
        )
    }

    @Test
    fun `check 8-10 - API Key Groups UI separated from SettingsBackendScreen TTS only and Voice Cloning UI removed`() {
        // 1. SettingsBackendScreen must NOT have inline Backup OpenRouter or Voice Cloning controls
        val settingsSrc = readSource("src/main/java/com/example/ui/screens/SettingsBackendScreen.kt")
        assertFalse(settingsSrc.contains("BackupOpenRouterApiCard"))
        assertFalse(settingsSrc.contains("Start Voice Clone"))
        assertFalse(settingsSrc.contains("record_voice_clone_button"))

        var openedApiGroups = 0
        composeRule.setContent {
            AyraTheme {
                SettingsBackendScreen(
                    settings = AyraSettings(),
                    backendStatus = BackendStatus(),
                    cartesiaStatus = CartesiaStatus.Unconfigured,
                    cartesiaFemaleVoices = emptyList(),
                    cartesiaDetectedModels = emptyList(),
                    voiceCloneClipState = VoiceCloneClipState.Idle,
                    voiceCloneUiState = VoiceCloneUiState.Idle,
                    nativeFemaleStatus = NativeFemaleTtsStatus.Checking,
                    availableFemaleBackupVoices = emptyList(),
                    isScreenCaptureActive = false,
                    screenCaptureStatusText = "",
                    aiDiagnostics = AiProviderDiagnostics(),
                    elevenLabsStatus = ElevenLabsStatus.Unconfigured,
                    elevenLabsVoices = emptyList(),
                    elevenLabsSubscription = ElevenLabsSubscriptionInfo(),
                    onUpdatePreferredName = {},
                    onUpdateAutoSpeak = {},
                    onUpdateGreetingEnabled = {},
                    onUpdateFloatingOrb = {},
                    onUpdatePreferredBackupVoice = {},
                    onSelectCartesiaVoice = {},
                    onUpdateVoiceSpeed = {},
                    onVerifyCartesia = {},
                    onPreviewFemaleVoice = {},
                    onPreviewSpecificCartesiaVoice = { _, _ -> },
                    onStartCloneRecording = {},
                    onStopCloneRecording = {},
                    onToggleCloneClipPreview = {},
                    onImportCloneAudioUri = {},
                    onCreateVoiceClone = {},
                    onCancelCloneFlow = {},
                    onVerifyPrivateVoiceId = {},
                    onSaveAndUseCustomVoice = { _, _ -> },
                    onResetToDefaultVoice = {},
                    onStartScreenCapture = {},
                    onStopScreenCapture = {},
                    onUpdateTrustedWhatsAppSend = {},
                    onContactDeveloperWhatsApp = {},
                    onOpenApiKeySettings = { openedApiGroups++ },
                    onClearConversationHistory = {},
                    onClearAllMemories = {},
                    onClearFeedbackLearning = {},
                    onClearActionHistory = {}
                )
            }
        }
        composeRule.waitForIdle()
        val settingsList = composeRule.onNodeWithTag("settings_backend_lazy_list")
        settingsList.performScrollToNode(hasTestTag("open_api_key_settings_button"))
        composeRule.onNodeWithTag("open_api_key_settings_button").performClick()
        settingsList.performScrollToNode(hasTestTag("screen_vision_cloud_consent_switch"))
        composeRule.onNodeWithTag("screen_vision_cloud_consent_switch").assertIsDisplayed()
        settingsList.performScrollToNode(hasTestTag("shizuku_module_switch"))
        composeRule.onNodeWithTag("shizuku_module_switch").assertIsDisplayed()
        settingsList.performScrollToNode(hasTestTag("clear_conversation_button"))
        composeRule.onNodeWithTag("clear_conversation_button").assertIsDisplayed()
        settingsList.performScrollToNode(hasTestTag("clear_memories_button"))
        composeRule.onNodeWithTag("clear_memories_button").assertIsDisplayed()
        settingsList.performScrollToNode(hasTestTag("clear_feedback_learning_button"))
        composeRule.onNodeWithTag("clear_feedback_learning_button").assertIsDisplayed()
        settingsList.performScrollToNode(hasTestTag("clear_action_history_button"))
        composeRule.onNodeWithTag("clear_action_history_button").assertIsDisplayed()
        assertEquals(1, openedApiGroups)
    }

    @Test
    fun `check 8b - ApiKeyGroupsScreen shows Groups and providers cleanly without TTS or Voice Cloning`() {
        var addedGroupCount = 0
        composeRule.setContent {
            AyraTheme {
                ApiKeyGroupsScreen(
                    settings = AyraSettings(visibleApiGroupCount = 2, activeApiGroupId = 1),
                    aiDiagnostics = AiProviderDiagnostics(),
                    groupMaskedKeys = mapOf(
                        1 to mapOf(SharedAiProvider.OPENROUTER to "sk-or-...1234"),
                        2 to emptyMap()
                    ),
                    onClose = {},
                    onAddApiGroup = { addedGroupCount++ },
                    onActivateApiGroup = {},
                    onToggleGroupProviderEnabled = { _, _, _ -> },
                    onSaveGroupProviderKeyOnly = { _, _, _ -> },
                    onConnectGroupProviderApi = { _, _, _ -> },
                    onTestGroupProviderConnection = { _, _ -> },
                    onRefreshGroupProviderModels = { _, _ -> },
                    onSelectGroupProviderModel = { _, _, _, _ -> },
                    onUpdateGroupOpenRouterPaidSwitchApproved = { _, _ -> },
                    onDisconnectGroupProviderApi = { _, _ -> },
                    onUpdateAiRoutingMode = {}
                )
            }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithText("API KEY SETTINGS").assertIsDisplayed()
        composeRule.onNodeWithTag("api_group_card_1").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("api_group_card_2").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("add_api_key_group_button").performScrollTo().performClick()
        assertEquals(1, addedGroupCount)
        // Must contain NO TTS / Cartesia / ElevenLabs labels
        composeRule.onAllNodesWithText("ElevenLabs", substring = true).assertCountEquals(0)
        composeRule.onAllNodesWithText("Cartesia", substring = true).assertCountEquals(0)
    }

    @Test
    fun `check 11-15 - VoiceHomeScreen unified Power ON-OFF STARTING phase and never shows অপেক্ষায় during speaking`() {
        val holder = AssistantSessionStateHolder()
        holder.startSession()
        holder.setStarting("AYRA শুরু হচ্ছে...")
        assertEquals(AssistantPhase.STARTING, holder.snapshot.value.phase)

        // Simulate speaking while session active -> must NOT revert transcript box to "অপেক্ষায়..."
        holder.setSpeaking("আমি কথা বলছি", energy = 0.7f)
        holder.setAiResponse("আজ আবহাওয়া পরিষ্কার", RespondingAiRole.PRIMARY)

        var powerOffClicked = 0
        composeRule.setContent {
            AyraTheme {
                VoiceHomeScreen(
                    settings = AyraSettings(activeApiGroupId = 3),
                    sessionSnapshot = holder.snapshot.value,
                    voiceState = VoiceUiState.Speaking("আজ আবহাওয়া পরিষ্কার"),
                    latestAssistantMessage = null,
                    isOnline = true,
                    hasMicPermission = true,
                    pendingConfirmation = null,
                    pendingDisambiguation = null,
                    missingPermissionPrompt = null,
                    browserSearchUrl = null,
                    onStartVoice = {},
                    onStopVoice = {},
                    onInterruptSpeaking = {},
                    onEndSession = { powerOffClicked++ },
                    onPauseSession = {},
                    onRefreshPermissions = {},
                    onConfirmAction = {},
                    onCancelAction = {},
                    onSelectDisambiguatedContact = {},
                    onDismissDisambiguation = {},
                    onDismissPermissionPrompt = {},
                    onOpenBrowserUrl = {},
                    onDismissBrowserOffer = {},
                    onRequestAccessibilityPermission = {},
                    onRequestScreenCapturePermission = {}
                )
            }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("home_api_group_pill").assertIsDisplayed()
        composeRule.onNodeWithText("গ্রুপ 3", substring = true).assertIsDisplayed()
        composeRule.onNodeWithTag("primary_transcript_box").performScrollTo().assertIsDisplayed()
        composeRule.onAllNodesWithText("অপেক্ষায়...", substring = true).assertCountEquals(0)
        composeRule.onNodeWithTag("power_off_voice_session_button").performScrollTo().performClick()
        assertEquals(1, powerOffClicked)

        // Single FloatingOrbService overlay window check
        ShadowSettings.setCanDrawOverlays(true)
        val app = context.applicationContext as AYRAAIApplication
        app.sessionStateHolder.startSession()
        val controller = Robolectric.buildService(FloatingOrbService::class.java)
        val service = controller.create().startCommand(0, 0).get()
        val orbContainer = FloatingOrbService::class.java.getDeclaredField("orbContainer")
            .apply { isAccessible = true }.get(service) as? LinearLayout
        assertNotNull(orbContainer)
        assertEquals(1, orbContainer!!.childCount)
        fun countTextViews(group: ViewGroup): Int {
            var count = 0
            for (i in 0 until group.childCount) {
                val c = group.getChildAt(i)
                if (c is TextView) count++
                if (c is ViewGroup) count += countTextViews(c)
            }
            return count
        }
        assertEquals(0, countTextViews(orbContainer))
        controller.destroy()
    }

    @Test
    fun `check 16-19 - ScreenContextEngine 3-layer vision consent gate and stale invalidation work across 10 runs`() = runBlocking {
        val ctxEngine = ScreenContextEngine(staleTimeoutMs = 30_000L)
        repeat(10) { i ->
            val now = 1_000_000L
            val snap1 = ScreenSnapshot(
                packageName = "com.example.shop",
                visibleTexts = listOf("Search", "Cart", "Checkout"),
                clickableItems = listOf("Search", "Cart", "Checkout"),
                editableFieldCount = 1,
                capturedAt = now,
                appLabel = "ShopApp",
                orderedElements = listOf(
                    ScreenUiElement("Search", ScreenUiRole.FIELD, topPx = 100, leftPx = 50),
                    ScreenUiElement("Cart", ScreenUiRole.BUTTON, topPx = 120, leftPx = 400),
                    ScreenUiElement("Checkout", ScreenUiRole.BUTTON, topPx = 500, leftPx = 200)
                )
            )
            ctxEngine.recordSnapshot(snap1, snap1.visibleTexts, "Accessibility")

            // Ordinal "দ্বিতীয়টা" -> Cart
            val secondRes = ctxEngine.resolveContextReference("দ্বিতীয়টা কী", snap1, "com.example.shop", now + 500L)
            assertTrue(secondRes is ScreenReferenceResolution.ResolvedTarget)
            assertEquals("Cart", (secondRes as ScreenReferenceResolution.ResolvedTarget).element.text)

            // Relative "তার পাশে" -> Search (same vertical band)
            val besideRes = ctxEngine.resolveContextReference("তার পাশে কী আছে", snap1, "com.example.shop", now + 700L)
            assertTrue(besideRes is ScreenReferenceResolution.ResolvedTarget)

            // Package change invalidates stale snapshot -> NEVER guesses old button on new app!
            val stalePkg = ctxEngine.resolveContextReference("ওইটা চাপো", snap1, "com.other.app", now + 1000L)
            assertTrue(stalePkg is ScreenReferenceResolution.StaleOrUnavailable)

            // Timeout invalidates stale snapshot (> 30s)
            val staleTime = ctxEngine.resolveContextReference("এটা", snap1, "com.example.shop", now + 35_000L)
            assertTrue(staleTime is ScreenReferenceResolution.StaleOrUnavailable)
            ctxEngine.clear()
        }

        // Layer-3 Cloud Vision strictly blocked when screenVisionCloudConsentGranted == false
        val aiEngine = AIEngine(
            GeminiClient(null, context),
            GroqClient(null, context),
            UniversalOptionalAiClient(null, context),
            OpenAiCompatibleProviderClient(null, context)
        )
        val bmp = Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888)
        try {
            val blocked = aiEngine.analyzeScreenWithConsentedVision(
                bitmap = bmp,
                userQuery = "স্ক্রিনে কী আছে",
                structuredFallbackText = "",
                history = emptyList(),
                memories = emptyList(),
                settings = AyraSettings(screenVisionCloudConsentGranted = false)
            )
            assertTrue(blocked.isFailure)
            assertTrue(blocked.exceptionOrNull()?.message.orEmpty().contains("অনুমতি"))
        } finally {
            bmp.recycle()
        }

        // Banking package always blocked by SecureScreenGuard
        assertTrue(SecureScreenGuard.isSensitivePackage("com.bKash.customerapp"))
    }

    @Test
    fun `check 20-25 - Shizuku safe absence phonetic Next multi-match disambiguation Play Store check and non-idempotent guard`() = runBlocking {
        // 1. Shizuku absent -> safe UNAVAILABLE or DISABLED_BY_USER, never crashes, rendered cleanly in PermissionsScreen
        val shizuku = ShizukuModule(context)
        val offState = shizuku.probeStatus(shizukuEnabledByUser = false)
        assertEquals(ShizukuStatus.DISABLED_BY_USER, offState.status)
        val onWhenAbsent = shizuku.probeStatus(shizukuEnabledByUser = true)
        assertEquals(ShizukuStatus.UNAVAILABLE, onWhenAbsent.status)
        assertFalse(shizuku.canUsePrivilegedFallback(true))

        val healthMonitor = SystemHealthMonitor(
            context = context,
            permissionManager = com.example.permissions.PermissionManager(context),
            voiceEngine = (context.applicationContext as AYRAAIApplication).voiceEngine,
            aiEngine = (context.applicationContext as AYRAAIApplication).aiEngine,
            firebaseManager = (context.applicationContext as AYRAAIApplication).firebaseManager,
            shizukuModule = shizuku
        )
        val report = healthMonitor.runFullDiagnostics(AyraSettings(shizukuModuleEnabled = false), probeDns = false)
        assertNotNull(report.checks.find { it.id == "shizuku_optional" })

        composeRule.setContent {
            AyraTheme {
                PermissionsScreen(
                    permissions = emptyList(),
                    onOpenSettings = {},
                    onRequestScreenCapture = {},
                    onStopScreenCapture = {},
                    onRefreshStatuses = {},
                    shizukuState = onWhenAbsent
                )
            }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("shizuku_status_card").assertIsDisplayed()

        // 2. Phonetic Bangla/English "Next" matching across 10 repetitions
        repeat(10) {
            assertTrue(ActionEngine.phoneticUiTargetsMatch("নেক্সট", "Next"))
            assertTrue(ActionEngine.phoneticUiTargetsMatch("নেক্স্ট বাটন", "Next"))
            assertTrue(ActionEngine.phoneticUiTargetsMatch("nekst", "পরবর্তী"))
            assertTrue(ActionEngine.phoneticUiTargetsMatch("পরবর্তী", "Continue"))
        }

        // 3. Play Store listing vs Installed app separation
        val actionEngine = ActionEngine(context)
        val ytPlayCheck = actionEngine.resolveAppOrPlayStoreState("TikTok প্লে স্টোর")
        assertEquals(AppInstallAvailability.PLAY_STORE_ONLY, ytPlayCheck.availability)
        assertNotNull(ytPlayCheck.playStoreUrl)

        // 4. Non-idempotent duplicate action guard prevents double Call/Send/Delete
        val guard = NonIdempotentActionGuard(dedupWindowMs = 6_000L)
        repeat(10) { idx ->
            val t = idx * 20_000L + 100L
            assertTrue(guard.checkAndMark("wa_msg:rahim:123", nowMs = t))
            assertFalse(guard.checkAndMark("wa_msg:rahim:123", nowMs = t + 500L))
        }
        val deletePending = PendingSensitiveAction.MediaDelete(null, "test.jpg", false)
        assertTrue(actionEngine.nonIdempotentGuard.checkAndMark(actionEngine.buildNonIdempotentFingerprint(deletePending)))
        val secondExec = actionEngine.executeConfirmedAction(deletePending)
        assertTrue(secondExec is com.example.action.ActionOutcome.Failed)
    }

    @Test
    fun `check 26-28 - all 21 modular engines execute cleanly and FeedbackLearning resets on clear`() = runBlocking {
        val app = context.applicationContext as AYRAAIApplication
        val registry = app.assistantCoordinator.modularEngines
        assertEquals(21, registry.engineNames().distinct().size)

        // Exercise each engine contract deterministically
        val knowledgeReply = KnowledgeEngine().lookupOfflineFact("তুমি কে")
        assertNotNull(knowledgeReply)

        val fastRoute = FastIntentRouter().route("YouTube খোলো")
        assertEquals(AyraIntentType.OPEN_YOUTUBE, fastRoute?.intent)

        val brainPath = HybridLocalCloudBrain().choosePath(
            localRouteHit = true,
            isOnline = true,
            hasCloudKeys = true,
            requiresDeepReasoning = false
        )
        assertEquals(BrainExecutionPath.LOCAL_INSTANT, brainPath)

        val mmPrompt = MultimodalUnderstandingEngine().buildUnifiedPrompt(
            MultimodalTurnInput("ব্যাখ্যা করো", hasAttachedImage = false, screenContextText = "Button: Save")
        )
        assertTrue(mmPrompt.contains("Button: Save"))

        val advice = PredictivePlanningEngine().adviseForIntent(AyraIntentType.CALL_CONTACT, "রহিম")
        assertTrue(advice.requiresUserConfirmation)

        val safetyEngine = SafetyEngine()
        assertTrue(safetyEngine.evaluateScreenAccess("com.bKash.app") is SafetyEvaluation.Block)
        assertTrue(safetyEngine.evaluateSensitiveIntent(AyraIntentType.SEND_SMS) is SafetyEvaluation.RequireConfirmation)

        assertEquals(
            ConfidenceDecision.CLARIFY,
            ConfidenceDecisionEngine().decide(0.2f, needsClarificationFlag = false, isSensitiveAction = false)
        )
        assertEquals(
            ConfidenceDecision.EXECUTE,
            ConfidenceDecisionEngine().decide(0.9f, needsClarificationFlag = false, isSensitiveAction = false)
        )

        val queue = TaskQueueEngine()
        queue.enqueue(QueuedAssistantTask("2", "low", priority = 5))
        queue.enqueue(QueuedAssistantTask("1", "high", priority = 1))
        assertEquals("1", queue.dequeueNext()?.id)

        val recovery = SmartRecoveryEngine()
        assertEquals(500L, recovery.nextBackoffMs(0))
        assertEquals(1000L, recovery.nextBackoffMs(1))

        val manager = MultiAiProviderManager()
        val feedback = FeedbackLearningEngine(manager)
        feedback.recordCorrection("খবর বলো", "Open News")
        assertEquals(1, feedback.recentCorrectionCount())
        feedback.clearAll()
        assertEquals(0, feedback.recentCorrectionCount())

        val cache = SmartContextCache(maxEntries = 4, ttlMs = 10_000L)
        cache.put("screen:home", "Weather clear", nowMs = 1_000L)
        assertEquals("Weather clear", cache.get("screen:home", nowMs = 2_000L))
        assertNull(cache.get("screen:home", nowMs = 15_000L))

        val bundle = ParallelContextAnalyzer(ScreenContextEngine(), cache)
            .gather("screen:home", emptyList(), AyraSettings(activeApiGroupId = 4))
        assertEquals(4, bundle.activeGroupId)

        val compat = AdaptiveDeviceCompatibilityEngine(context).inspectProfile()
        assertTrue(compat.recommendedAnimationFps >= 12)
    }
}
