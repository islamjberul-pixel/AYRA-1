package com.example.screen

import com.example.accessibility.ScreenActionResult
import com.example.accessibility.ScreenEngine
import com.example.accessibility.ScreenReadResult
import com.example.accessibility.ScreenSnapshot
import com.example.ai.AIEngine
import com.example.data.repository.AyraSettings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

enum class ScreenQueryMode {
    READ_ALL,
    EXPLAIN_PAGE,
    IMPORTANT_INFO,
    LIST_BUTTONS,
    CHECK_ERRORS,
    CHECK_SCROLL_BELOW,
    SUMMARIZE_SHORT
}

sealed interface ScreenUnderstandingOutcome {
    data class Success(
        val spokenBengaliReply: String,
        val detailedContextForAi: String,
        val sourceSummary: String
    ) : ScreenUnderstandingOutcome

    data class NeedsPermission(
        val missingPermissionType: MissingScreenPermission,
        val bengaliPrompt: String
    ) : ScreenUnderstandingOutcome

    data class BlockedOrUnavailable(val bengaliMessage: String) : ScreenUnderstandingOutcome
}

enum class MissingScreenPermission {
    ACCESSIBILITY,
    MEDIA_PROJECTION
}

class ScreenUnderstandingEngine(
    private val ocrEngine: OnDeviceOcrEngine,
    private val aiEngine: AIEngine,
    val screenContextEngine: ScreenContextEngine = ScreenContextEngine()
) {

    suspend fun analyzeCurrentScreen(
        userQuery: String,
        settings: AyraSettings
    ): ScreenUnderstandingOutcome = withContext(Dispatchers.Default) {
        val mode = classifyScreenQueryMode(userQuery)

        // Check sensitive foreground package first
        val fgPackage = ScreenEngine.currentForegroundPackage().orEmpty()
        if (SecureScreenGuard.isSensitivePackage(fgPackage)) {
            screenContextEngine.invalidateIfChanged(fgPackage)
            return@withContext ScreenUnderstandingOutcome.BlockedOrUnavailable(
                "নিরাপত্তার কারণে ব্যাংকিং, পেমেন্ট বা পাসওয়ার্ড সংক্রান্ত স্ক্রিন পড়া হয় না।"
            )
        }

        // Handle contextual/relative follow-up references if user asks ("ওইটা", "তার পাশে", "দ্বিতীয়টা", "আগেরটা")
        if (isContextualScreenReferenceQuery(userQuery)) {
            val latestSnap = (ScreenEngine.readCurrentScreen() as? ScreenReadResult.Success)?.snapshot
                ?: screenContextEngine.snapshotPair().first
            val refOutcome = screenContextEngine.resolveContextReference(
                userQuery = userQuery,
                snapshotOverride = latestSnap,
                currentForegroundPkg = fgPackage.ifBlank { null }
            )
            when (refOutcome) {
                is ScreenReferenceResolution.ResolvedTarget -> {
                    val snapSummary = buildDetailedScreenContext(
                        latestSnap,
                        latestSnap?.visibleTexts.orEmpty()
                    )
                    return@withContext ScreenUnderstandingOutcome.Success(
                        spokenBengaliReply = refOutcome.explanationBn,
                        detailedContextForAi = snapSummary,
                        sourceSummary = if (refOutcome.isFromPreviousSnapshot) {
                            "ScreenContextEngine (Previous Snapshot)"
                        } else {
                            "ScreenContextEngine (Active Snapshot)"
                        }
                    )
                }
                is ScreenReferenceResolution.StaleOrUnavailable -> {
                    if (latestSnap == null) {
                        return@withContext ScreenUnderstandingOutcome.BlockedOrUnavailable(refOutcome.reasonBn)
                    }
                }
            }
        }

        // If user explicitly asked to scroll & check below and accessibility is available, scroll first
        var scrolledNotice = ""
        if (mode == ScreenQueryMode.CHECK_SCROLL_BELOW &&
            ("স্ক্রল" in userQuery.lowercase() || "scroll" in userQuery.lowercase() || "নিচে দেখ" in userQuery.lowercase())
        ) {
            when (val scrollRes = ScreenEngine.scrollScreen(forward = true)) {
                is ScreenActionResult.Success -> scrolledNotice = "নিচে স্ক্রল করে দেখা হচ্ছে।"
                is ScreenActionResult.Failed -> scrolledNotice = scrollRes.reason
            }
        }

        // Layer 1: Accessibility UI tree (works natively for Bengali & English UI labels)
        val accessibilityResult = ScreenEngine.readCurrentScreen()
        val snapshot: ScreenSnapshot? = when (accessibilityResult) {
            is ScreenReadResult.Success -> accessibilityResult.snapshot
            is ScreenReadResult.Unavailable -> null
        }

        // Layer 2: MediaProjection + On-device ML Kit OCR when active
        var ocrLines: List<String> = emptyList()
        var ocrRedacted = 0
        var ocrFlagSecure = false
        var retainedVisionBitmap: android.graphics.Bitmap? = null

        if (ScreenCaptureManager.isCaptureActive.value) {
            when (val frameRes = ScreenCaptureManager.captureSingleFrame()) {
                is ScreenFrameCaptureResult.FlagSecureBlocked -> {
                    ocrFlagSecure = true
                }
                is ScreenFrameCaptureResult.Success -> {
                    val bmp = frameRes.bitmap
                    try {
                        when (val ocrRes = ocrEngine.extractOrderedLines(bmp)) {
                            is OcrReadResult.Success -> {
                                ocrLines = ocrRes.orderedLines
                                ocrRedacted = ocrRes.redactedCount
                            }
                            is OcrReadResult.Failed -> Unit
                        }
                    } finally {
                        if (settings.screenVisionCloudConsentGranted && !bmp.isRecycled) {
                            retainedVisionBitmap = bmp
                        } else if (!bmp.isRecycled) {
                            bmp.recycle()
                        }
                    }
                }
                is ScreenFrameCaptureResult.Unavailable -> Unit
            }
        }

        try {
            if (ocrFlagSecure && snapshot == null) {
                return@withContext ScreenUnderstandingOutcome.BlockedOrUnavailable(
                    "এই স্ক্রিনটি গোপনীয়তা সুরক্ষিত (FLAG_SECURE), তাই স্ক্রিন পড়া সম্ভব নয়।"
                )
            }

            val combinedLines = mergeAndDeduplicateLines(
                accessibilityLines = snapshot?.visibleTexts.orEmpty(),
                ocrLines = ocrLines
            )

            // Layer 3: Consented Cloud AI Vision ONLY when screenVisionCloudConsentGranted == true
            // and either Layer 1/2 yielded sparse text or user requested visual explanation.
            val wantsVisualExplanation = mode in setOf(
                ScreenQueryMode.EXPLAIN_PAGE,
                ScreenQueryMode.IMPORTANT_INFO,
                ScreenQueryMode.SUMMARIZE_SHORT
            ) || "ছবি" in userQuery || "ডিজাইন" in userQuery || "describe" in userQuery.lowercase()

            if (retainedVisionBitmap != null &&
                settings.screenVisionCloudConsentGranted &&
                (combinedLines.size < 3 || wantsVisualExplanation)
            ) {
                val contextSummaryForVision = buildDetailedScreenContext(snapshot, combinedLines)
                val visionRes = aiEngine.analyzeScreenWithConsentedVision(
                    bitmap = retainedVisionBitmap,
                    userQuery = userQuery,
                    structuredFallbackText = contextSummaryForVision,
                    history = emptyList(),
                    memories = emptyList(),
                    settings = settings
                )
                val visionReply = visionRes.getOrNull()?.trim().orEmpty()
                if (visionReply.isNotBlank()) {
                    val layerTag = when {
                        snapshot != null && ocrLines.isNotEmpty() -> "Accessibility + On-Device OCR + Consented Cloud Vision"
                        snapshot != null -> "Accessibility + Consented Cloud Vision"
                        ocrLines.isNotEmpty() -> "On-Device OCR + Consented Cloud Vision"
                        else -> "Consented Cloud Vision"
                    }
                    screenContextEngine.recordSnapshot(snapshot, combinedLines, layerTag)
                    return@withContext ScreenUnderstandingOutcome.Success(
                        spokenBengaliReply = visionReply,
                        detailedContextForAi = contextSummaryForVision,
                        sourceSummary = layerTag
                    )
                }
            }

            // Neither Accessibility nor MediaProjection returned usable UI content
            if (snapshot == null && ocrLines.isEmpty()) {
                val accServiceEnabled = ScreenEngine.isServiceEnabledInSystem.value
                val accUserEnabled = ScreenEngine.isUserAssistanceEnabled.value
                val captureActive = ScreenCaptureManager.isCaptureActive.value

                return@withContext when {
                    !accServiceEnabled || !accUserEnabled -> {
                        ScreenUnderstandingOutcome.NeedsPermission(
                            missingPermissionType = MissingScreenPermission.ACCESSIBILITY,
                            bengaliPrompt = "স্ক্রিনের লেখা ও বাটন পড়তে AYRA AI-এর অ্যাক্সেসিবিলিটি অনুমতি চালু করা প্রয়োজন।"
                        )
                    }
                    !captureActive -> {
                        ScreenUnderstandingOutcome.NeedsPermission(
                            missingPermissionType = MissingScreenPermission.MEDIA_PROJECTION,
                            bengaliPrompt = "এই অ্যাপটি অ্যাক্সেসিবিলিটি তথ্য দেয়নি। অন-ডিভাইস OCR দিয়ে পড়তে স্ক্রিন ক্যাপচার অনুমতি দিন।"
                        )
                    }
                    !settings.screenVisionCloudConsentGranted -> {
                        ScreenUnderstandingOutcome.BlockedOrUnavailable(
                            "এই স্ক্রিনে পড়ার মতো লেখা পাওয়া যায়নি। ছবির স্ক্রিন বোঝার জন্য Settings থেকে Cloud Screen Vision Consent চালু করতে পারো।"
                        )
                    }
                    else -> {
                        ScreenUnderstandingOutcome.BlockedOrUnavailable(
                            "এই স্ক্রিনে পড়ার মতো কোনো স্পষ্ট লেখা পাওয়া যায়নি।"
                        )
                    }
                }
            }

            val structuredReply = buildStructuredScreenReply(
                mode = mode,
                snapshot = snapshot,
                combinedLines = combinedLines,
                scrolledNotice = scrolledNotice,
                redactedCount = (snapshot?.redactedSensitiveCount ?: 0) + ocrRedacted
            )

            val contextSummary = buildDetailedScreenContext(snapshot, combinedLines)

            // Optional online text refinement for EXPLAIN_PAGE / IMPORTANT_INFO / SUMMARIZE_SHORT
            val finalReply = if (mode in setOf(
                    ScreenQueryMode.EXPLAIN_PAGE,
                    ScreenQueryMode.IMPORTANT_INFO,
                    ScreenQueryMode.SUMMARIZE_SHORT
                ) && combinedLines.size >= 4
            ) {
                aiEngine.summarizeScreenContext(
                    structuredContext = contextSummary,
                    userPrompt = userQuery,
                    settings = settings
                ).getOrNull()?.takeIf { it.isNotBlank() } ?: structuredReply
            } else {
                structuredReply
            }

            val sourceLabel = when {
                snapshot != null && ocrLines.isNotEmpty() -> "Accessibility + On-Device OCR"
                snapshot != null -> "Accessibility"
                else -> "On-Device OCR"
            }
            screenContextEngine.recordSnapshot(snapshot, combinedLines, sourceLabel)

            ScreenUnderstandingOutcome.Success(
                spokenBengaliReply = finalReply,
                detailedContextForAi = contextSummary,
                sourceSummary = sourceLabel
            )
        } finally {
            retainedVisionBitmap?.let { bmp ->
                if (!bmp.isRecycled) bmp.recycle()
            }
        }
    }

    private fun isContextualScreenReferenceQuery(query: String): Boolean {
        val q = query.lowercase()
        return "ওইটা" in q || "ওটা" in q || "এটা" in q || "তার পাশে" in q ||
            "পাশের" in q || "দ্বিতীয়টা" in q || "২য়টা" in q || "তৃতীয়টা" in q ||
            "প্রথমটা" in q || "আগেরটা" in q || "নিচেরটা" in q || "উপরেরটা" in q ||
            "next to it" in q || "this one" in q || "that one" in q
    }

    suspend fun hasReadableVisibleContentNow(): Boolean = withContext(Dispatchers.Default) {
        val accServiceEnabled = ScreenEngine.isServiceEnabledInSystem.value && ScreenEngine.isUserAssistanceEnabled.value
        val captureActive = ScreenCaptureManager.isCaptureActive.value
        if (!accServiceEnabled && !captureActive) return@withContext true

        val snapshot = if (accServiceEnabled) {
            (ScreenEngine.readCurrentScreen() as? ScreenReadResult.Success)?.snapshot
        } else {
            null
        }
        val hasAccText = snapshot?.visibleTexts?.any { it.isNotBlank() } == true ||
            snapshot?.clickableItems?.any { it.isNotBlank() } == true
        if (hasAccText) return@withContext true

        if (captureActive) {
            when (val frameRes = ScreenCaptureManager.captureSingleFrame()) {
                is ScreenFrameCaptureResult.FlagSecureBlocked -> return@withContext true // Protected screen counts as occupied, never claim empty
                is ScreenFrameCaptureResult.Success -> {
                    val bmp = frameRes.bitmap
                    try {
                        val ocr = ocrEngine.extractOrderedLines(bmp)
                        if (ocr is OcrReadResult.Success && ocr.orderedLines.any { it.isNotBlank() }) {
                            return@withContext true
                        }
                    } finally {
                        if (!bmp.isRecycled) bmp.recycle()
                    }
                }
                is ScreenFrameCaptureResult.Unavailable -> Unit
            }
        }
        false
    }

    fun evaluateProactiveScreenOpportunity(
        foregroundPackage: String,
        selfPackage: String,
        settings: AyraSettings
    ): String? {
        if (!settings.proactiveScreenAwarenessEnabled || settings.silentModeEnabled) return null
        if (!ScreenEngine.isUserAssistanceEnabled.value || !ScreenEngine.isServiceEnabledInSystem.value) return null
        val pkg = foregroundPackage.trim()
        if (pkg.isBlank() || pkg == selfPackage) return null
        if (SecureScreenGuard.isSensitivePackage(pkg)) return null

        return when {
            "whatsapp" in pkg -> "তুমি এখন হোয়াটসঅ্যাপে আছো — কোনো মেসেজ পড়তে বা উত্তর পাঠাতে সাহায্য লাগবে?"
            "youtube" in pkg -> "ইউটিউবে কোনো ভিডিও খুঁজতে বা স্ক্রল করতে সাহায্য লাগবে কি?"
            "tiktok" in pkg || "musically" in pkg || "trill" in pkg ->
                "টিকটকে আছো — চাইলে ভিডিও শেষ হলে বা নির্দিষ্ট বিরতিতে পরের ভিডিওতে যাওয়ার অটো স্ক্রল চালু করতে বলো।"
            else -> "স্ক্রিনের এই পেজটি পড়ে বা বুঝিয়ে দিতে সাহায্য লাগবে কি?"
        }
    }

    class EmptyScreenAwarenessTracker {
        var alreadyAnnouncedForCurrentEmptyState: Boolean = false
            private set

        fun evaluateEmptyScreenAlert(
            canInspectScreen: Boolean,
            isSilentOrSleeping: Boolean,
            screenHasVisibleContent: Boolean,
            elapsedNoSpeechMs: Long
        ): String? {
            if (!canInspectScreen || isSilentOrSleeping) return null
            if (screenHasVisibleContent) {
                alreadyAnnouncedForCurrentEmptyState = false
                return null
            }
            if (elapsedNoSpeechMs < NO_VISIBLE_CONTENT_DELAY_MS || alreadyAnnouncedForCurrentEmptyState) {
                return null
            }
            alreadyAnnouncedForCurrentEmptyState = true
            return NO_VISIBLE_CONTENT_BENGALI_MESSAGE
        }

        fun reset() {
            alreadyAnnouncedForCurrentEmptyState = false
        }

        companion object {
            const val NO_VISIBLE_CONTENT_DELAY_MS = 10_000L
            const val NO_VISIBLE_CONTENT_BENGALI_MESSAGE = "শাহী, আমি এখন স্ক্রিনে কিছু দেখতে পাচ্ছি না।"
        }
    }

    companion object {
        fun classifyScreenQueryMode(userQuery: String): ScreenQueryMode {
            val q = userQuery.lowercase()
            return when {
                "button" in q || "বাটন" in q || "মেনু" in q || "menu" in q || "অপশন" in q || "কোন বাটনে" in q ->
                    ScreenQueryMode.LIST_BUTTONS
                "error" in q || "এরর" in q || "ভুল" in q || "ত্রুটি" in q || "সমস্যা" in q ->
                    ScreenQueryMode.CHECK_ERRORS
                "scroll" in q || "স্ক্রল" in q || "নিচে আর" in q || "নিচে কী" in q || "নিচে দেখাও" in q ->
                    ScreenQueryMode.CHECK_SCROLL_BELOW
                "important" in q || "গুরুত্বপূর্ণ" in q || "মূল তথ্য" in q || "মেইন" in q ->
                    ScreenQueryMode.IMPORTANT_INFO
                "সংক্ষেপে" in q || "short" in q || "summary" in q || "সারসংক্ষেপ" in q ->
                    ScreenQueryMode.SUMMARIZE_SHORT
                "বুঝাও" in q || "বোঝাও" in q || "কী পেজ" in q || "explain" in q || "কোন পেজ" in q ||
                    "কী করতে হবে" in q || "কি করতে হবে" in q || "কী করবো" in q || "কি করবো" in q ||
                    "next step" in q || "what to do" in q ->
                    ScreenQueryMode.EXPLAIN_PAGE
                else -> ScreenQueryMode.READ_ALL
            }
        }

        fun mergeAndDeduplicateLines(
            accessibilityLines: List<String>,
            ocrLines: List<String>
        ): List<String> {
            val result = mutableListOf<String>()
            val normalizedSeen = HashSet<String>()

            fun tryAdd(raw: String) {
                val clean = raw.replace(Regex("\\s+"), " ").trim()
                if (clean.length < 2) return
                val norm = clean.lowercase()
                if (norm in normalizedSeen) return
                // Avoid minor substring duplicates already covered cleanly by a nearby longer line
                if (normalizedSeen.any { existing -> existing == norm || (norm.length > 6 && existing.contains(norm)) }) {
                    return
                }
                normalizedSeen.add(norm)
                result.add(clean)
            }

            accessibilityLines.forEach { tryAdd(it) }
            ocrLines.forEach { tryAdd(it) }
            return result
        }

        fun buildDetailedScreenContext(
            snapshot: ScreenSnapshot?,
            combinedLines: List<String>
        ): String {
            return buildString {
                val app = snapshot?.appLabel?.ifBlank { snapshot.packageName } ?: "সক্রিয় স্ক্রিন"
                appendLine("App: $app")
                if (snapshot != null && snapshot.detectedErrors.isNotEmpty()) {
                    appendLine("Detected Errors: ${snapshot.detectedErrors.joinToString("; ")}")
                }
                if (snapshot != null && snapshot.clickableItems.isNotEmpty()) {
                    appendLine("Buttons: ${snapshot.clickableItems.take(12).joinToString(", ")}")
                }
                if (snapshot != null && snapshot.menuOrNavItems.isNotEmpty()) {
                    appendLine("Navigation/Menu: ${snapshot.menuOrNavItems.take(8).joinToString(", ")}")
                }
                if (snapshot != null && snapshot.editableFieldLabels.isNotEmpty()) {
                    appendLine("Editable Fields: ${snapshot.editableFieldLabels.take(6).joinToString(", ")}")
                }
                appendLine("Scrollable Below: ${if (snapshot?.hasScrollableContent == true) "Yes" else "Unknown/No"}")
                appendLine("Visible Lines (top to bottom):")
                combinedLines.take(30).forEach { appendLine("- $it") }
            }.trim()
        }

        fun buildStructuredScreenReply(
            mode: ScreenQueryMode,
            snapshot: ScreenSnapshot?,
            combinedLines: List<String>,
            scrolledNotice: String = "",
            redactedCount: Int = 0
        ): String {
            val appName = snapshot?.appLabel?.ifBlank { snapshot.packageName } ?: "বর্তমান স্ক্রিনে"
            val buttons = snapshot?.clickableItems.orEmpty()
            val menus = snapshot?.menuOrNavItems.orEmpty()
            val errors = snapshot?.detectedErrors.orEmpty()
            val fields = snapshot?.editableFieldLabels.orEmpty()

            val body = when (mode) {
                ScreenQueryMode.LIST_BUTTONS -> {
                    val mergedActions = (buttons + menus).distinct()
                    if (mergedActions.isEmpty()) {
                        "$appName কোনো স্পষ্ট বাটন বা মেনু লেবেল পাওয়া যায়নি।"
                    } else {
                        "এখানে থাকা প্রধান বাটন ও অপশনগুলো হলো: ${mergedActions.take(10).joinToString(", ")}।"
                    }
                }

                ScreenQueryMode.CHECK_ERRORS -> {
                    if (errors.isEmpty()) {
                        "$appName কোনো error বা সতর্কবার্তা দেখতে পাচ্ছি না।"
                    } else {
                        "এই পেজে নিচের সতর্কতা বা error দেখা যাচ্ছে: ${errors.take(5).joinToString("; ")}।"
                    }
                }

                ScreenQueryMode.CHECK_SCROLL_BELOW -> {
                    val snippet = combinedLines.take(6).joinToString("। ")
                    val scrollHint = if (snapshot?.hasScrollableContent == true) {
                        "এই পেজে নিচে আরও স্ক্রল করার অংশ আছে। চাইলে 'নিচে স্ক্রল করে দেখাও' বলতে পারো।"
                    } else {
                        "এই পেজে অতিরিক্ত স্ক্রলযোগ্য অংশ পাওয়া যায়নি।"
                    }
                    listOf(scrolledNotice, scrollHint, if (snippet.isNotBlank()) "দৃশ্যমান অংশ: $snippet" else "")
                        .filter { it.isNotBlank() }
                        .joinToString(" ")
                }

                ScreenQueryMode.IMPORTANT_INFO -> {
                    val highlights = (errors + combinedLines.filter { line ->
                        line.any { it.isDigit() } || line.length in 6..70
                    }).distinct().take(6)
                    if (highlights.isEmpty()) {
                        "এই স্ক্রিনে বিশেষ কোনো তথ্য পাওয়া যায়নি।"
                    } else {
                        "মূল তথ্যগুলো হলো: ${highlights.joinToString("। ")}।"
                    }
                }

                ScreenQueryMode.SUMMARIZE_SHORT -> {
                    val topLines = combinedLines.take(4).joinToString("। ")
                    val btnCount = buttons.size
                    if (topLines.isBlank()) {
                        "$appName কোনো লেখা পড়া যায়নি।"
                    } else {
                        "$appName খোলা আছে। এখানে $topLines${if (btnCount > 0) " এবং ${btnCount}টি বাটন রয়েছে।" else "।"}"
                    }
                }

                ScreenQueryMode.EXPLAIN_PAGE -> {
                    val title = combinedLines.firstOrNull().orEmpty()
                    val actions = (buttons + menus).distinct().take(5).joinToString(", ")
                    val fieldsText = if (fields.isNotEmpty()) " এবং লেখার ঘর (${fields.take(3).joinToString(", ")})" else ""
                    buildString {
                        append("এটি $appName পেজ")
                        if (title.isNotBlank()) append(", শিরোনাম বা প্রথম লেখা \"$title\"")
                        append("। ")
                        if (actions.isNotBlank()) append("এখান থেকে $actions অপশনগুলো ব্যবহার করতে পারবে")
                        append(fieldsText)
                        append("।")
                    }
                }

                ScreenQueryMode.READ_ALL -> {
                    if (combinedLines.isEmpty()) {
                        "এই স্ক্রিনে কোনো স্পষ্ট লেখা পাওয়া যায়নি।"
                    } else {
                        val content = combinedLines.take(12).joinToString("। ")
                        val btnPart = if (buttons.isNotEmpty()) {
                            " প্রধান বাটন: ${buttons.take(5).joinToString(", ")}।"
                        } else ""
                        "$appName-এ লেখা আছে: $content।$btnPart"
                    }
                }
            }

            return if (redactedCount > 0) {
                "$body (নিরাপত্তার জন্য সংবেদনশীল তথ্য বাদ দেওয়া হয়েছে।)"
            } else {
                body
            }
        }
    }
}
