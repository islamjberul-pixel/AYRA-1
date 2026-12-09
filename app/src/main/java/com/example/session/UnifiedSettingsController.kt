package com.example.session

import com.example.ai.AIEngine
import com.example.ai.ProviderHealthStatus
import com.example.data.repository.AiProviderType
import com.example.data.repository.AiRoutingMode
import com.example.data.repository.AyraSettings
import com.example.data.repository.LowEndModeOption
import com.example.data.repository.SettingsRepository
import com.example.permissions.PermissionKind
import com.example.permissions.PermissionManager

sealed interface SelfSettingOutcome {
    data class Applied(val bengaliReply: String) : SelfSettingOutcome
    data class OpenPermissionScreen(val kind: PermissionKind, val bengaliReply: String) : SelfSettingOutcome
    data class FloatingOrbAction(val enableOrb: Boolean, val bengaliReply: String) : SelfSettingOutcome
    data class VoiceSessionAction(val enableListening: Boolean, val bengaliReply: String) : SelfSettingOutcome
}

class UnifiedSettingsController(
    private val settingsRepo: SettingsRepository,
    private val permissionManager: PermissionManager,
    private val aiEngine: AIEngine? = null
) {

    suspend fun handleVoiceOrTextCommand(
        rawCommand: String,
        current: AyraSettings
    ): SelfSettingOutcome {
        val lower = rawCommand.lowercase().trim()

        // 0. Query which AI is currently active or show all AI provider statuses
        if (("কোন ai" in lower || "কোন এআই" in lower || "which ai" in lower || "active ai" in lower || "প্রাইমারি ai" in lower) &&
            ("ব্যবহার" in lower || "চলছে" in lower || "এখন" in lower || "active" in lower || "using" in lower)
        ) {
            return SelfSettingOutcome.Applied(buildActiveAiStatusBn(current))
        }

        if (("সব ai" in lower || "ai provider" in lower || "প্রোভাইডার" in lower || "মাল্টি ai" in lower) &&
            ("status" in lower || "স্ট্যাটাস" in lower || "অবস্থা" in lower || "দেখাও" in lower)
        ) {
            return SelfSettingOutcome.Applied(buildAllAiProvidersStatusBn(current))
        }

        // 0b. Routing mode voice controls (Automatic Quality+Reliability vs Manual Priority)
        if (("সবচেয়ে ভালো" in lower || "সবচেয়ে ভালো" in lower || "সেরা" in lower || "অটোমেটিক" in lower || "auto routing" in lower) &&
            ("ai" in lower || "প্রোভাইডার" in lower || "রাউটিং" in lower || "primary" in lower || "প্রাথমিক" in lower)
        ) {
            settingsRepo.setAiRoutingMode(AiRoutingMode.AUTOMATIC)
            val best = aiEngine?.pickBestHealthyProvider(current)
            if (best != null) {
                settingsRepo.setPrimaryAiProvider(best)
                return SelfSettingOutcome.Applied(
                    "স্বয়ংক্রিয় (Quality + Reliability) মোড চালু হয়েছে এবং এখন সবচেয়ে সুস্থ ও ভালো উত্তরদাতা ${best.label}-কে Primary করা হয়েছে।"
                )
            }
            return SelfSettingOutcome.Applied("স্বয়ংক্রিয় (Quality + Reliability) AI রাউটিং চালু করা হয়েছে।")
        }

        if (("ম্যানুয়াল" in lower || "manual" in lower) && ("রাউটিং" in lower || "priority" in lower || "ai" in lower)) {
            settingsRepo.setAiRoutingMode(AiRoutingMode.MANUAL)
            return SelfSettingOutcome.Applied("ম্যানুয়াল Priority AI রাউটিং চালু করা হয়েছে।")
        }

        // 1. Show full settings & permission status overview
        if ("সব setting" in lower || "সব সেটিং" in lower || "অবস্থা দেখাও" in lower ||
            "show settings" in lower || ("status" in lower && "setting" in lower)
        ) {
            return SelfSettingOutcome.Applied(buildSettingsSummaryBn(current))
        }

        // 2. Determine toggle direction if specified
        val enable = when {
            "বন্ধ" in lower || "অফ" in lower || "disable" in lower || "turn off" in lower || "stop" in lower -> false
            "চালু" in lower || "অন" in lower || "enable" in lower || "turn on" in lower || "start" in lower -> true
            else -> null
        }

        // 2b. Dedicated AI Provider test/enable/disable/primary commands across all 6 providers
        val targetProvider = detectTargetAiProvider(lower)
        if (targetProvider != null) {
            val isTest = "test" in lower || "পরীক্ষা" in lower || "চেক" in lower || "connection" in lower || "কানেকশন" in lower
            if (isTest) {
                val engine = aiEngine
                    ?: return SelfSettingOutcome.Applied("${targetProvider.label} পরীক্ষা এই মুহূর্তে উপলব্ধ নয়।")
                val testRes = engine.testDedicatedProviderConnection(targetProvider, current)
                return SelfSettingOutcome.Applied(
                    testRes.fold(
                        onSuccess = { msg -> "পরীক্ষা সফল: $msg" },
                        onFailure = { err -> "${targetProvider.label} পরীক্ষা ব্যর্থ: ${err.localizedMessage ?: "ত্রুটি"}" }
                    )
                )
            }
            val wantsPrimary = "primary" in lower || "প্রাথমিক" in lower || "মূল" in lower || "ডিফল্ট" in lower
            if (wantsPrimary) {
                settingsRepo.setDedicatedProviderEnabled(targetProvider, true)
                settingsRepo.setPrimaryAiProvider(targetProvider)
                return SelfSettingOutcome.Applied("এখন থেকে প্রাথমিক AI প্রোভাইডার ${targetProvider.label}।")
            }
            if (targetProvider == AiProviderType.OPTIONAL) {
                val target = enable ?: !current.optionalEnabled
                settingsRepo.setOptionalEnabled(target)
                return SelfSettingOutcome.Applied(
                    if (target) "Optional AI (${current.effectiveOptionalProviderLabel()}) চালু করা হয়েছে।"
                    else "Optional AI বন্ধ করা হয়েছে।"
                )
            }
            if (enable != null) {
                settingsRepo.setDedicatedProviderEnabled(targetProvider, enable)
                return SelfSettingOutcome.Applied(
                    if (enable) "${targetProvider.label} প্রোভাইডার চালু করা হয়েছে।"
                    else "${targetProvider.label} প্রোভাইডার বন্ধ করা হয়েছে।"
                )
            }
            if (targetProvider == AiProviderType.GEMINI) {
                settingsRepo.setDedicatedProviderEnabled(AiProviderType.GEMINI, true)
                settingsRepo.setPrimaryAiProvider(AiProviderType.GEMINI)
                return SelfSettingOutcome.Applied("এখন থেকে প্রাথমিক AI প্রোভাইডার Gemini।")
            }
            val toggled = !current.isProviderEnabled(targetProvider)
            settingsRepo.setDedicatedProviderEnabled(targetProvider, toggled)
            return SelfSettingOutcome.Applied(
                if (toggled) "${targetProvider.label} প্রোভাইডার চালু করা হয়েছে।"
                else "${targetProvider.label} প্রোভাইডার বন্ধ করা হয়েছে।"
            )
        }

        // 3. System permission redirects if asked
        when {
            "accessibility" in lower || "অ্যাক্সেসিবিলিটি" in lower ->
                return SelfSettingOutcome.OpenPermissionScreen(
                    PermissionKind.ACCESSIBILITY_SETTINGS,
                    if (permissionManager.isAccessibilityEnabled()) {
                        "অ্যাক্সেসিবিলিটি সার্ভিস এখন চালু আছে।"
                    } else {
                        "অ্যাক্সেসিবিলিটি সেটিংস খুলে দিচ্ছি।"
                    }
                )
            "overlay" in lower || "ওভারলে" in lower || ("অর্ভ" in lower && "অনুমতি" in lower) ->
                return SelfSettingOutcome.OpenPermissionScreen(
                    PermissionKind.OVERLAY_SETTINGS,
                    if (permissionManager.isOverlayGranted()) {
                        "ফ্লোটিং অর্ভ ওভারলে অনুমতি এখন চালু আছে।"
                    } else {
                        "ফ্লোটিং অর্ভ ওভারলে সেটিংস খুলে দিচ্ছি।"
                    }
                )
            "ব্যাটারি" in lower || ("battery" in lower && ("অপ্টিমাইজ" in lower || "সেটিং" in lower || "অনুমতি" in lower)) ->
                return SelfSettingOutcome.OpenPermissionScreen(
                    PermissionKind.BATTERY_OPTIMIZATION_SETTINGS,
                    "ব্যাটারি অপ্টিমাইজেশন সেটিংস খুলে দিচ্ছি।"
                )
        }

        // 4. Internal AYRA feature toggles via voice/text
        return when {
            "wake word" in lower || "hey ayra" in lower || "হেই আয়রা" in lower || "হেই আয়রা" in lower || "ওয়েক ওয়ার্ড" in lower -> {
                val target = enable ?: !current.heyAyraWakeWordEnabled
                settingsRepo.setHeyAyraWakeWordEnabled(target)
                SelfSettingOutcome.Applied(
                    if (target) "\"Hey AYRA\" ওয়েক ওয়ার্ড চালু করা হয়েছে।"
                    else "\"Hey AYRA\" ওয়েক ওয়ার্ড বন্ধ করা হয়েছে।"
                )
            }
            "ambient" in lower || "অ্যাম্বিয়েন্ট" in lower || "কন্টিনিউয়াস লিসেনিং" in lower -> {
                val target = enable ?: !current.ambientListeningEnabled
                settingsRepo.setAmbientListeningEnabled(target)
                SelfSettingOutcome.Applied(
                    if (target) "নিরবচ্ছিন্ন অ্যাম্বিয়েন্ট লিসেনিং চালু করা হয়েছে।"
                    else "অ্যাম্বিয়েন্ট লিসেনিং বন্ধ করা হয়েছে।"
                )
            }
            "proactive" in lower || "প্রোঅ্যাক্টিভ" in lower || "সতর্ক" in lower -> {
                val target = enable ?: !current.proactiveScreenAwarenessEnabled
                settingsRepo.setProactiveScreenAwarenessEnabled(target)
                SelfSettingOutcome.Applied(
                    if (target) "প্রোঅ্যাক্টিভ স্ক্রিন ও নোটিফিকেশন সচেতনতা চালু হয়েছে।"
                    else "প্রোঅ্যাক্টিভ স্ক্রিন সচেতনতা বন্ধ করা হয়েছে।"
                )
            }
            "silent" in lower || "নীরব" in lower || "চুপ" in lower -> {
                val target = enable ?: !current.silentModeEnabled
                settingsRepo.setSilentModeEnabled(target)
                SelfSettingOutcome.Applied(
                    if (target) "নীরব মোড চালু করা হয়েছে।"
                    else "নীরব মোড বন্ধ করে স্বাভাবিক মোডে ফিরে এসেছি।"
                )
            }
            "low-end" in lower || "লো-এন্ড" in lower || "হালকা" in lower || "nokia" in lower -> {
                val mode = if (enable == false) LowEndModeOption.STANDARD else LowEndModeOption.FORCE_LOW
                settingsRepo.setLowEndModeOption(mode)
                SelfSettingOutcome.Applied("ডিভাইস পারফরম্যান্স মোড: ${mode.label} নির্ধারণ করা হয়েছে।")
            }
            "ভয়েস" in lower && ("উত্তর" in lower || "অটো" in lower) -> {
                val target = enable ?: !current.autoSpeakResponses
                settingsRepo.setAutoSpeak(target)
                SelfSettingOutcome.Applied(if (target) "অটো ভয়েস উত্তর চালু করা হয়েছে।" else "অটো ভয়েস উত্তর বন্ধ করা হয়েছে।")
            }
            "আমার সঙ্গে কথা" in lower || "আমার সাথে কথা" in lower || "ভয়েস মোড" in lower ||
                "voice mode" in lower || "listening" in lower || "লিসেনিং" in lower ||
                "শোনা শুরু" in lower || "শোনা বন্ধ" in lower -> {
                val target = enable ?: true
                SelfSettingOutcome.VoiceSessionAction(
                    enableListening = target,
                    bengaliReply = if (target) {
                        "ঠিক আছে, আমি এখন মনোযোগ দিয়ে শুনছি। বলো কী সাহায্য করতে পারি?"
                    } else {
                        "ঠিক আছে, সরাসরি ভয়েস লিসেনিং থামাচ্ছি।"
                    }
                )
            }
            "অর্ভ" in lower || "অর্ব" in lower || "orb" in lower -> {
                val target = enable ?: !current.floatingOrbEnabled
                settingsRepo.setFloatingOrbEnabled(target)
                SelfSettingOutcome.FloatingOrbAction(
                    enableOrb = target,
                    bengaliReply = if (target) "ফ্লোটিং অর্ভ চালু করা হয়েছে।" else "ফ্লোটিং অর্ভ বন্ধ করা হয়েছে।"
                )
            }
            else -> SelfSettingOutcome.Applied(buildSettingsSummaryBn(current))
        }
    }

    private fun detectTargetAiProvider(lower: String): AiProviderType? = when {
        "openrouter" in lower || "ওপেনরাউটার" in lower || "ওপেন রাউটার" in lower -> AiProviderType.OPENROUTER
        "aimlapi" in lower || "aiml" in lower -> AiProviderType.AIMLAPI
        "openai" in lower || "ওপেনএআই" in lower || "chatgpt" in lower -> AiProviderType.OPENAI
        "z.ai" in lower || "zai" in lower || "glm" in lower || "জেড এআই" in lower -> AiProviderType.ZAI
        "groq" in lower || "grok" in lower || "গ্রক" in lower || "গ্রোক" in lower -> AiProviderType.GROQ
        "gemini" in lower || "জেমিনি" in lower -> AiProviderType.GEMINI
        "optional ai" in lower || "অপশনাল" in lower -> AiProviderType.OPTIONAL
        else -> null
    }

    fun buildActiveAiStatusBn(settings: AyraSettings): String {
        val diag = aiEngine?.diagnostics?.value
        val active = diag?.lastUsedProvider ?: settings.primaryAiProvider
        val model = settings.effectiveModelLabelFor(active)
        val failover = diag?.failoverNotice?.takeIf { it.isNotBlank() }
        return buildString {
            append("বর্তমানে প্রাথমিক/সক্রিয় AI: ${active.label} (মডেল: $model)। ")
            append("রাউটিং মোড: ${settings.aiRoutingMode.label}।")
            if (failover != null) {
                append(" ($failover)")
            }
        }.trim()
    }

    fun buildAllAiProvidersStatusBn(settings: AyraSettings): String {
        val diag = aiEngine?.diagnostics?.value
        val activeProviders = AiProviderType.DEDICATED_SIX.filter { provider ->
            provider == AiProviderType.OPENROUTER ||
                settings.isProviderEnabled(provider) ||
                settings.isProviderConnectedMeta(provider)
        }
        return buildString {
            appendLine("AI ও ভয়েস ইঞ্জিনের বর্তমান অবস্থা:")
            activeProviders.forEach { provider ->
                val enabled = settings.isProviderEnabled(provider)
                val model = settings.effectiveModelLabelFor(provider)
                val slot = diag?.providerStatuses?.get(provider)
                val statusLabel = when (val h = slot?.health) {
                    is ProviderHealthStatus.Connected -> "সংযুক্ত"
                    is ProviderHealthStatus.Failed -> "ত্রুটি (${h.error.take(40)})"
                    is ProviderHealthStatus.Ready -> "প্রস্তুত"
                    is ProviderHealthStatus.Checking -> "যাচাই চলছে"
                    else -> if (settings.isProviderConnectedMeta(provider)) "সংযুক্ত" else "সংযুক্ত নয়"
                }
                appendLine("• ${provider.label}: ${if (enabled) "চালু" else "বন্ধ"} | $statusLabel | মডেল: $model")
            }
            append("• ভয়েস (TTS): ${settings.ttsProviderType.label}")
        }.trim()
    }

    fun buildSettingsSummaryBn(settings: AyraSettings): String {
        val flag = { on: Boolean -> if (on) "চালু" else "বন্ধ" }
        return buildString {
            appendLine("AYRA AI-এর বর্তমান সেটিংস:")
            appendLine("• AI রাউটিং মোড: ${settings.aiRoutingMode.label}")
            appendLine("• প্রাথমিক AI: ${settings.primaryAiProvider.label} (${settings.effectiveModelLabelFor(settings.primaryAiProvider)})")
            appendLine("• ব্যাকআপ AI: ${settings.fallbackAiProvider?.label ?: "বন্ধ"}")
            AiProviderType.DEDICATED_SIX.forEach { provider ->
                if (settings.isProviderEnabled(provider) || settings.isProviderConnectedMeta(provider)) {
                    appendLine("• ${provider.label}: ${flag(settings.isProviderEnabled(provider))} (${settings.effectiveModelLabelFor(provider)})")
                }
            }
            if (settings.optionalEnabled) {
                appendLine("• Optional AI: ${settings.effectiveOptionalProviderLabel()} (${settings.effectiveOptionalModelLabel()})")
            }
            appendLine("• নীরব মোড: ${flag(settings.silentModeEnabled)}")
            appendLine("• Hey AYRA ওয়েক ওয়ার্ড: ${flag(settings.heyAyraWakeWordEnabled)}")
            appendLine("• অ্যাম্বিয়েন্ট লিসেনিং: ${flag(settings.ambientListeningEnabled)}")
            appendLine("• প্রোঅ্যাক্টিভ স্ক্রিন সচেতনতা: ${flag(settings.proactiveScreenAwarenessEnabled)}")
            appendLine("• পারফরম্যান্স মোড: ${settings.lowEndModeOption.label}")
            append("• ফ্লোটিং অর্ভ: ${flag(settings.floatingOrbEnabled)}")
        }
    }
}

