package com.example.engine

import android.graphics.Bitmap
import com.example.ai.AiDepartment
import com.example.ai.AiDepartmentOrchestrator
import com.example.ai.AyraIntentType
import com.example.ai.DepartmentRoutingDecision
import com.example.ai.LiveInfoService
import com.example.ai.LiveWeatherResult
import com.example.ai.MultiAiProviderManager
import com.example.ai.WebSearchResult
import com.example.ai.WebSearchService
import com.example.data.repository.AiProviderType
import com.example.data.repository.AyraSettings

/**
 * 1. WebResearchEngine — online research, weather/news & structured query lookup.
 */
class WebResearchEngine(
    private val webSearchService: WebSearchService,
    private val liveInfoService: LiveInfoService? = null
) {
    suspend fun searchWeb(query: String, settings: AyraSettings): List<String> {
        val trimmed = query.trim()
        if (trimmed.isBlank()) return emptyList()
        val resp = webSearchService.search(query = trimmed, settings = settings)
        return (resp as? WebSearchResult.Success)?.hits.orEmpty().map { "${it.title}: ${it.snippet}" }
    }

    suspend fun fetchWeatherSummary(query: String): String? {
        return (liveInfoService?.fetchLiveWeather(query) as? LiveWeatherResult.Success)?.bengaliSummary
    }
}

/**
 * 2. KnowledgeEngine — deterministic core facts, AYRA capability info & identity answers.
 */
class KnowledgeEngine {
    fun lookupOfflineFact(query: String): String? {
        val q = query.lowercase().trim()
        return when {
            "তুমি কে" in q || "তোমার নাম" in q || "who are you" in q ->
                "আমি AYRA AI — শাহী ডেভেলপড একটি বাংলা পার্সোনাল ভয়েস ও অ্যান্ড্রয়েড অ্যাসিস্ট্যান্ট।"
            "কী কী করতে পারো" in q || "what can you do" in q ->
                "আমি বাংলা ও ইংরেজি ভয়েস কথোপকথন, স্ক্রিন পড়া ও নিয়ন্ত্রণ, কল/SMS/হোয়াটসঅ্যাপ প্রস্তুত, রিমাইন্ডার, নোট, ওয়েব সার্চ এবং ডিভাইস হেলথ পরীক্ষা করতে পারি।"
            else -> null
        }
    }
}

/**
 * 3. MultiAgentEngine — routes requests across the 6 AI Departments inside each API Group.
 */
class MultiAgentEngine(
    private val orchestrator: AiDepartmentOrchestrator = AiDepartmentOrchestrator(),
    private val providerManager: MultiAiProviderManager = MultiAiProviderManager()
) {
    fun selectDepartmentAndProviders(
        userText: String,
        settings: AyraSettings,
        hasVisualInput: Boolean = false,
        intentHint: AyraIntentType? = null,
        readyPool: Set<AiProviderType> = emptySet(),
        requiresImageVision: Boolean = hasVisualInput
    ): DepartmentRoutingDecision {
        val department = orchestrator.classifyDepartment(
            userText = userText,
            hasVisualInput = hasVisualInput,
            intentHint = intentHint
        )
        val effectivePool = if (readyPool.isNotEmpty()) {
            readyPool
        } else {
            val activeGroup = settings.activeGroupConfig()
            buildSet {
                if (activeGroup.openRouter.enabled) add(AiProviderType.OPENROUTER)
                if (activeGroup.gemini.enabled) add(AiProviderType.GEMINI)
                if (activeGroup.groq.enabled) add(AiProviderType.GROQ)
            }
        }
        return orchestrator.resolveRouting(
            department = department,
            settings = settings,
            readyPool = effectivePool,
            providerManager = providerManager,
            requiresImageVision = requiresImageVision
        )
    }

    fun formatDepartmentName(dept: AiDepartment): String = dept.titleBn
}

/**
 * 4. HybridLocalCloudBrain — arbitrates instant offline local execution vs Cloud AI reasoning.
 */
enum class BrainExecutionPath {
    LOCAL_INSTANT,
    CLOUD_DEPARTMENT,
    HYBRID_LOCAL_THEN_CLOUD
}

class HybridLocalCloudBrain {
    fun choosePath(
        localRouteHit: Boolean,
        isOnline: Boolean,
        hasCloudKeys: Boolean,
        requiresDeepReasoning: Boolean
    ): BrainExecutionPath {
        return when {
            localRouteHit && !requiresDeepReasoning -> BrainExecutionPath.LOCAL_INSTANT
            isOnline && hasCloudKeys -> if (localRouteHit) BrainExecutionPath.HYBRID_LOCAL_THEN_CLOUD else BrainExecutionPath.CLOUD_DEPARTMENT
            else -> BrainExecutionPath.LOCAL_INSTANT
        }
    }
}

/**
 * 5. MultimodalUnderstandingEngine — combines text prompt, attached image, and screen context.
 */
data class MultimodalTurnInput(
    val userPrompt: String,
    val hasAttachedImage: Boolean,
    val imageBitmap: Bitmap? = null,
    val screenContextText: String = "",
    val documentSnippet: String = ""
) {
    val requiresVisionModel: Boolean
        get() = hasAttachedImage || imageBitmap != null
}

class MultimodalUnderstandingEngine {
    fun buildUnifiedPrompt(input: MultimodalTurnInput): String {
        return buildString {
            appendLine(input.userPrompt.trim())
            if (input.documentSnippet.isNotBlank()) {
                appendLine()
                appendLine("[সংযুক্ত ডকুমেন্ট]")
                appendLine(input.documentSnippet.take(1500))
            }
            if (input.screenContextText.isNotBlank()) {
                appendLine()
                appendLine("[বর্তমান স্ক্রিনের তথ্য]")
                appendLine(input.screenContextText.take(1500))
            }
        }.trim()
    }
}

/**
 * 6. PredictivePlanningEngine — checks if a multi-step command needs follow-up steps or pre-warming.
 */
data class PredictedPlanAdvice(
    val predictedNextStep: String?,
    val requiresForegroundCheck: Boolean,
    val requiresUserConfirmation: Boolean
)

class PredictivePlanningEngine {
    fun adviseForIntent(intent: AyraIntentType, query: String): PredictedPlanAdvice {
        return when (intent) {
            AyraIntentType.OPEN_YOUTUBE -> PredictedPlanAdvice(
                predictedNextStep = if (query.isNotBlank()) "ইউটিউবে '$query' সার্চ ও ফলাফল প্রস্তুত করা" else null,
                requiresForegroundCheck = true,
                requiresUserConfirmation = false
            )
            AyraIntentType.CALL_CONTACT,
            AyraIntentType.SEND_SMS,
            AyraIntentType.WHATSAPP_MESSAGE,
            AyraIntentType.WHATSAPP_CALL,
            AyraIntentType.DELETE_MEDIA -> PredictedPlanAdvice(
                predictedNextStep = "নিরাপত্তার জন্য ব্যবহারকারীর চূড়ান্ত নিশ্চিতকরণ নেওয়া",
                requiresForegroundCheck = false,
                requiresUserConfirmation = true
            )
            AyraIntentType.READ_SCREEN -> PredictedPlanAdvice(
                predictedNextStep = "Layer-1 Accessibility -> Layer-2 OCR -> Layer-3 Consented Vision",
                requiresForegroundCheck = false,
                requiresUserConfirmation = false
            )
            else -> PredictedPlanAdvice(null, requiresForegroundCheck = false, requiresUserConfirmation = false)
        }
    }
}
