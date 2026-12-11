package com.example.ai

import com.example.data.repository.AiProviderType
import com.example.data.repository.AyraSettings

/**
 * Six Functional AI Departments under ONE unified AYRA personal assistant.
 * These are functional roles/departments, NOT six independent bots or six mandatory models.
 * All departments draw dynamically from the active API Key Group's shared 3-provider pool:
 * OpenRouter, Google Gemini, and Groq.
 */
enum class AiDepartment(
    val titleEn: String,
    val titleBn: String,
    val descriptionBn: String,
    val prefersVision: Boolean = false,
    val prefersToolCalling: Boolean = false,
    val prefersLowLatency: Boolean = false,
    val prefersStrongReasoning: Boolean = false
) {
    MAIN_BRAIN(
        titleEn = "Main Brain AI",
        titleBn = "মূল বুদ্ধি ও কথোপকথন",
        descriptionBn = "স্বাভাবিক বাংলা/সিলেটি/বাংলিশ বোঝা, পরিকল্পনা ও সব বিভাগের সমন্বয়",
        prefersStrongReasoning = true
    ),
    VISION(
        titleEn = "Vision AI",
        titleBn = "দৃষ্টি ও স্ক্রিন বিশ্লেষণ",
        descriptionBn = "স্ক্রিনশট, ছবি, আইকন, লেআউট ও দৃশ্যমান UI বিশ্লেষণ",
        prefersVision = true
    ),
    ACTION(
        titleEn = "Action AI",
        titleBn = "অ্যাকশন ও ফোন নিয়ন্ত্রণ",
        descriptionBn = "অ্যাপ খোলা, ক্লিক, টাইপ, স্ক্রল ও ধাপে ধাপে ফোন টাস্ক সম্পন্ন করা",
        prefersToolCalling = true,
        prefersLowLatency = true
    ),
    RESEARCH(
        titleEn = "Research AI",
        titleBn = "তথ্য অনুসন্ধান ও যাচাই",
        descriptionBn = "ওয়েব সার্চ, তথ্য তুলনা ও নির্ভরযোগ্য সারসংক্ষেপ",
        prefersStrongReasoning = true
    ),
    CREATOR_CODING(
        titleEn = "Creator & Coding AI",
        titleBn = "কোডিং, ক্যাপশন ও কনটেন্ট",
        descriptionBn = "কোড/বাগ সমাধান, স্ক্রিপ্ট, ক্যাপশন, অনুবাদ ও লেখালেখি",
        prefersStrongReasoning = true
    ),
    SYSTEM_RECOVERY(
        titleEn = "System & Recovery AI",
        titleBn = "সিস্টেম ও রিকভারি",
        descriptionBn = "ডায়াগনস্টিক, ত্রুটি পুনরুদ্ধার, অনুমতি ও ডিভাইস উপযোগী সমন্বয়",
        prefersLowLatency = true
    )
}

data class DepartmentRoutingDecision(
    val department: AiDepartment,
    val activeGroupId: Int,
    val orderedProviders: List<AiProviderType>,
    val capabilitySupported: Boolean,
    val limitationMessageBn: String? = null
)

class AiDepartmentOrchestrator {

    fun classifyDepartment(
        userText: String,
        hasVisualInput: Boolean = false,
        intentHint: AyraIntentType? = null
    ): AiDepartment {
        if (hasVisualInput) return AiDepartment.VISION

        when (intentHint) {
            AyraIntentType.READ_SCREEN,
            AyraIntentType.FIND_PHOTO,
            AyraIntentType.FIND_VIDEO -> return AiDepartment.VISION

            AyraIntentType.OPEN_APP,
            AyraIntentType.OPEN_YOUTUBE,
            AyraIntentType.OPEN_SETTINGS,
            AyraIntentType.OPEN_CAMERA,
            AyraIntentType.DIAL_NUMBER,
            AyraIntentType.CALL_CONTACT,
            AyraIntentType.ANSWER_CALL,
            AyraIntentType.CALL_ANSWER_AND_MESSAGE,
            AyraIntentType.SEND_SMS,
            AyraIntentType.WHATSAPP_MESSAGE,
            AyraIntentType.WHATSAPP_CALL,
            AyraIntentType.SCREEN_CLICK,
            AyraIntentType.SCREEN_TYPE,
            AyraIntentType.SCREEN_SCROLL,
            AyraIntentType.SCREEN_BACK,
            AyraIntentType.TIKTOK_AUTO_SCROLL,
            AyraIntentType.OPEN_GALLERY,
            AyraIntentType.DELETE_MEDIA -> return AiDepartment.ACTION

            AyraIntentType.WEB_SEARCH,
            AyraIntentType.WEATHER_INFO,
            AyraIntentType.NEWS_INFO -> return AiDepartment.RESEARCH

            AyraIntentType.SYSTEM_HEALTH_CHECK,
            AyraIntentType.CHECK_CONNECTIVITY,
            AyraIntentType.RESUME_PREVIOUS_TASK,
            AyraIntentType.SELF_SETTING_CONTROL,
            AyraIntentType.STOP_TASK -> return AiDepartment.SYSTEM_RECOVERY

            else -> Unit
        }

        val lower = userText.lowercase()
        return when {
            VISION_HINTS.any { it in lower } -> AiDepartment.VISION
            SYSTEM_HINTS.any { it in lower } -> AiDepartment.SYSTEM_RECOVERY
            CODING_CREATOR_HINTS.any { it in lower } -> AiDepartment.CREATOR_CODING
            RESEARCH_HINTS.any { it in lower } -> AiDepartment.RESEARCH
            ACTION_HINTS.any { it in lower } -> AiDepartment.ACTION
            else -> AiDepartment.MAIN_BRAIN
        }
    }

    /**
     * Routes the given department onto the active API group's 3-provider pool (OpenRouter, Gemini, Groq).
     * Never permanently pins Groq or any single provider to one role.
     * Supports 1, 2, or all 3 configured providers seamlessly.
     */
    fun resolveRouting(
        department: AiDepartment,
        settings: AyraSettings,
        readyPool: Set<AiProviderType>,
        providerManager: MultiAiProviderManager,
        requiresImageVision: Boolean = false
    ): DepartmentRoutingDecision {
        val groupId = settings.activeApiGroupId
        if (readyPool.isEmpty()) {
            return DepartmentRoutingDecision(
                department = department,
                activeGroupId = groupId,
                orderedProviders = emptyList(),
                capabilitySupported = false,
                limitationMessageBn = "API KEY বিভাগ $groupId-এ কোনো সক্রিয় AI প্রোভাইডার যুক্ত নেই। Settings → API KEY SETTINGS থেকে অন্তত একটি প্রোভাইডার সংযুক্ত করুন।"
            )
        }

        val baseRanked = providerManager.rankProviders(
            settings = settings,
            readyProviders = readyPool,
            requiresToolCalling = department.prefersToolCalling
        )

        val capabilityFiltered = if (requiresImageVision) {
            val visionReady = baseRanked.filter { provider ->
                supportsVision(provider, settings.effectiveModelIdFor(provider))
            }
            if (visionReady.isEmpty()) {
                return DepartmentRoutingDecision(
                    department = department,
                    activeGroupId = groupId,
                    orderedProviders = emptyList(),
                    capabilitySupported = false,
                    limitationMessageBn = "API KEY বিভাগ $groupId-এর বর্তমান প্রোভাইডার/মডেলে ছবি বা স্ক্রিন ভিশন সমর্থিত নয়। একটি ভিশন-সমর্থিত মডেল বা প্রোভাইডার যুক্ত করুন।"
                )
            }
            visionReady
        } else {
            baseRanked
        }

        val reweighted = capabilityFiltered.sortedByDescending { provider ->
            val metrics = providerManager.getMetrics(provider, settings.effectiveModelIdFor(provider))
            var score = metrics.qualityScore + metrics.reliabilityScore
            val modelId = settings.effectiveModelIdFor(provider).lowercase()

            if (department.prefersStrongReasoning) {
                if ("70b" in modelId || "pro" in modelId || "sonnet" in modelId || "gpt-4o" in modelId || "qwen" in modelId || "gemini-2.5" in modelId) {
                    score += 12
                }
            }
            if (department.prefersLowLatency) {
                if ("flash" in modelId || "instant" in modelId || "8b" in modelId || "mini" in modelId || provider == AiProviderType.GROQ) {
                    score += 8
                }
            }
            if (provider == settings.primaryAiProvider && !metrics.isInCooldown(System.currentTimeMillis()) && !metrics.configBlocked) {
                score += 6
            }
            score
        }

        return DepartmentRoutingDecision(
            department = department,
            activeGroupId = groupId,
            orderedProviders = reweighted,
            capabilitySupported = true,
            limitationMessageBn = null
        )
    }

    companion object {
        val SHARED_MAIN_PROVIDERS: List<AiProviderType> = listOf(
            AiProviderType.OPENROUTER,
            AiProviderType.GEMINI,
            AiProviderType.GROQ
        )

        private val VISION_HINTS = listOf(
            "স্ক্রিন", "screen", "ছবি", "photo", "image", "দেখো", "দেখে বলো", "screenshot", "আইকন", "বাটন কোথায়"
        )
        private val SYSTEM_HINTS = listOf(
            "diagnostic", "health", "সমস্যা", "রিকভারি", "recovery", "permission", "অনুমতি", "shizuku", "শিজুকু", "api", "নেটওয়ার্ক"
        )
        private val CODING_CREATOR_HINTS = listOf(
            "code", "কোড", "kotlin", "android", "firebase", "bug", "error", "debug", "script", "স্ক্রিপ্ট",
            "caption", "ক্যাপশন", "title", "টাইটেল", "description", "hashtag", "হ্যাশট্যাগ", "অনুবাদ", "translate", "লিখে দাও"
        )
        private val RESEARCH_HINTS = listOf(
            "সার্চ", "search", "খবর", "news", "আবহাওয়া", "weather", "গবেষণা", "research", "তথ্য", "তুলনা", "compare", "সত্যতা", "fact"
        )
        private val ACTION_HINTS = listOf(
            "খোলো", "open", "ক্লিক", "click", "tap", "চাপো", "স্ক্রল", "scroll", "পাঠাও", "send", "কল", "call",
            "টাইপ", "type", "লিখো", "ইনস্টল", "install", "ডিলিট", "delete"
        )

        fun supportsVision(provider: AiProviderType, modelId: String): Boolean {
            val lower = modelId.lowercase().trim()
            if (lower.isBlank()) return false
            return when (provider) {
                AiProviderType.GEMINI -> !GeminiClient.isGemmaModel(lower)
                AiProviderType.GROQ -> "vision" in lower || "scout" in lower || "maverick" in lower
                AiProviderType.OPENROUTER ->
                    "vision" in lower || "vl" in lower || "gemini" in lower || "gpt-4o" in lower ||
                        "gpt-4.1" in lower || "claude-3" in lower || "claude-sonnet-4" in lower ||
                        "qwen2.5-vl" in lower || "qwen-vl" in lower || "llama-4" in lower || "pixtral" in lower
                AiProviderType.OPENAI -> "gpt-4o" in lower || "gpt-4.1" in lower || "vision" in lower
                AiProviderType.AIMLAPI -> "vision" in lower || "gpt-4o" in lower || "gemini" in lower || "claude" in lower
                AiProviderType.ZAI -> "4v" in lower || "vision" in lower
                AiProviderType.OPTIONAL -> "vision" in lower || "gpt-4o" in lower || "gemini" in lower
            }
        }
    }
}
