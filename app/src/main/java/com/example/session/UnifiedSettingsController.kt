package com.example.session

import com.example.data.repository.AiProviderType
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
    private val permissionManager: PermissionManager
) {

    suspend fun handleVoiceOrTextCommand(
        rawCommand: String,
        current: AyraSettings
    ): SelfSettingOutcome {
        val lower = rawCommand.lowercase().trim()

        // 1. Show full settings & permission status overview
        if ("সব setting" in lower || "সব সেটিং" in lower || "অবস্থা দেখাও" in lower ||
            "show settings" in lower || "status" in lower && "setting" in lower
        ) {
            return SelfSettingOutcome.Applied(buildSettingsSummaryBn(current))
        }

        // 2. Determine toggle direction if specified
        val enable = when {
            "বন্ধ" in lower || "অফ" in lower || "disable" in lower || "turn off" in lower || "stop" in lower -> false
            "চালু" in lower || "অন" in lower || "enable" in lower || "turn on" in lower || "start" in lower -> true
            else -> null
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
            "overlay" in lower || "ওভারলে" in lower || "অর্ভ" in lower && "অনুমতি" in lower ->
                return SelfSettingOutcome.OpenPermissionScreen(
                    PermissionKind.OVERLAY_SETTINGS,
                    if (permissionManager.isOverlayGranted()) {
                        "ফ্লোটিং অর্ভ ওভারলে অনুমতি এখন চালু আছে।"
                    } else {
                        "ফ্লোটিং অর্ভ ওভারলে সেটিংস খুলে দিচ্ছি।"
                    }
                )
            "ব্যাটারি" in lower || "battery" in lower && ("অপ্টিমাইজ" in lower || "সেটিং" in lower || "অনুমতি" in lower) ->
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
            "groq" in lower || "grok" in lower || "গ্রক" in lower || "গ্রোক" in lower -> {
                if ("primary" in lower || "প্রাথমিক" in lower || "মূল" in lower) {
                    settingsRepo.setGroqEnabled(true)
                    settingsRepo.setPrimaryAiProvider(AiProviderType.GROQ)
                    settingsRepo.setFallbackAiProvider(AiProviderType.GEMINI)
                    SelfSettingOutcome.Applied("এখন থেকে প্রাথমিক AI প্রোভাইডার Dedicated Groq এবং ব্যাকআপ Dedicated Gemini।")
                } else {
                    val target = enable ?: !current.groqEnabled
                    settingsRepo.setGroqEnabled(target)
                    SelfSettingOutcome.Applied(if (target) "Groq প্রোভাইডার চালু করা হয়েছে।" else "Groq প্রোভাইডার বন্ধ করা হয়েছে।")
                }
            }
            "optional ai" in lower || "অপশনাল" in lower -> {
                if ("primary" in lower || "প্রাথমিক" in lower || "মূল" in lower) {
                    settingsRepo.setOptionalEnabled(true)
                    settingsRepo.setPrimaryAiProvider(AiProviderType.OPTIONAL)
                    SelfSettingOutcome.Applied("এখন থেকে প্রাথমিক AI প্রোভাইডার ${current.effectiveOptionalProviderLabel()}।")
                } else {
                    val target = enable ?: !current.optionalEnabled
                    settingsRepo.setOptionalEnabled(target)
                    SelfSettingOutcome.Applied(if (target) "Optional AI চালু করা হয়েছে।" else "Optional AI বন্ধ করা হয়েছে।")
                }
            }
            "gemini" in lower || "জেমিনি" in lower -> {
                settingsRepo.setPrimaryAiProvider(AiProviderType.GEMINI)
                if (current.groqEnabled) {
                    settingsRepo.setFallbackAiProvider(AiProviderType.GROQ)
                } else if (current.optionalEnabled) {
                    settingsRepo.setFallbackAiProvider(AiProviderType.OPTIONAL)
                }
                SelfSettingOutcome.Applied("এখন থেকে প্রাথমিক AI প্রোভাইডার Dedicated Gemini।")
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

    fun buildSettingsSummaryBn(settings: AyraSettings): String {
        val flag = { on: Boolean -> if (on) "চালু" else "বন্ধ" }
        return buildString {
            appendLine("AYRA AI-এর বর্তমান সেটিংস:")
            appendLine("• প্রাথমিক AI: ${settings.primaryAiProvider.label} (${settings.effectiveGeminiModelLabel()})")
            appendLine("• ব্যাকআপ AI: ${settings.fallbackAiProvider?.label ?: "বন্ধ"} (${settings.effectiveGroqModelLabel()})")
            appendLine("• Optional AI: ${settings.effectiveOptionalProviderLabel()} (${settings.effectiveOptionalModelLabel()})")
            appendLine("• নীরব মোড: ${flag(settings.silentModeEnabled)}")
            appendLine("• Hey AYRA ওয়েক ওয়ার্ড: ${flag(settings.heyAyraWakeWordEnabled)}")
            appendLine("• অ্যাম্বিয়েন্ট লিসেনিং: ${flag(settings.ambientListeningEnabled)}")
            appendLine("• প্রোঅ্যাক্টিভ স্ক্রিন সচেতনতা: ${flag(settings.proactiveScreenAwarenessEnabled)}")
            appendLine("• পারফরম্যান্স মোড: ${settings.lowEndModeOption.label}")
            append("• ফ্লোটিং অর্ভ: ${flag(settings.floatingOrbEnabled)}")
        }
    }
}
