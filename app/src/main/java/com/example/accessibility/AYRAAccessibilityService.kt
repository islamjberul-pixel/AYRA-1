package com.example.accessibility

import android.accessibilityservice.AccessibilityService
import android.os.Build
import android.os.Bundle
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo

class AYRAAccessibilityService : AccessibilityService() {

    @Volatile
    private var lastSignalAtMs: Long = 0L

    override fun onServiceConnected() {
        super.onServiceConnected()
        ScreenEngine.attachService(this)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // Privacy-by-design: NEVER harvest, record, or store screen contents passively.
        // Only emit lightweight throttled window-change metadata for opt-in proactive awareness.
        if (event == null) return
        val type = event.eventType
        if (type != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED &&
            type != AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED
        ) {
            return
        }
        val pkg = event.packageName?.toString()?.trim().orEmpty()
        if (pkg.isBlank() || pkg == packageName) return
        if (com.example.screen.SecureScreenGuard.isSensitivePackage(pkg)) return

        val now = System.currentTimeMillis()
        val minInterval = if (type == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) 900L else 1800L
        if (now - lastSignalAtMs >= minInterval) {
            lastSignalAtMs = now
            ScreenEngine.emitScreenChangeSignal(pkg, type)
        }
    }

    override fun onInterrupt() {
        // No continuous stream to interrupt
    }

    override fun onDestroy() {
        ScreenEngine.detachService()
        super.onDestroy()
    }

    fun currentForegroundPackageName(): String? {
        return rootInActiveWindow?.packageName?.toString()?.takeIf { it.isNotBlank() }
    }

    fun captureAccessibleScreenSnapshot(): ScreenReadResult {
        val root = rootInActiveWindow
            ?: return ScreenReadResult.Unavailable(
                "এই মুহূর্তে কোনো অ্যাক্সেসিবল স্ক্রিন পাওয়া যায়নি। কিছু সুরক্ষিত অ্যাপ স্ক্রিন পড়া সীমিত রাখে।"
            )

        val pkg = root.packageName?.toString().orEmpty().ifBlank { "অজানা অ্যাপ" }
        val appLabel = runCatching {
            val info = packageManager.getApplicationInfo(pkg, 0)
            packageManager.getApplicationLabel(info).toString()
        }.getOrDefault(pkg)

        val visibleTexts = LinkedHashSet<String>()
        val clickableItems = LinkedHashSet<String>()
        val menuOrNavItems = LinkedHashSet<String>()
        val editableFieldLabels = LinkedHashSet<String>()
        val detectedErrors = LinkedHashSet<String>()
        val orderedElements = mutableListOf<ScreenUiElement>()
        var editableCount = 0
        var hasScrollable = false
        var redactedCount = 0

        val errorKeywords = listOf(
            "error", "failed", "unable to", "couldn't", "no internet", "retry", "try again",
            "ব্যর্থ", "সমস্যা", "ত্রুটি", "অনুমতি প্রয়োজন", "সংযোগ নেই", "বন্ধ আছে"
        )
        val navHints = listOf("tab", "nav", "menu", "bottom", "toolbar", "drawer", "bar")

        fun traverse(node: AccessibilityNodeInfo?, depth: Int) {
            if (node == null || depth > 20 || visibleTexts.size > 90) return

            if (node.isScrollable) {
                hasScrollable = true
            }

            if (node.isPassword) {
                redactedCount++
            } else {
                val label = listOfNotNull(
                    node.text?.toString()?.trim()?.takeIf { it.isNotBlank() },
                    node.contentDescription?.toString()?.trim()?.takeIf { it.isNotBlank() },
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                        node.hintText?.toString()?.trim()?.takeIf { it.isNotBlank() }
                    } else null
                ).firstOrNull()

                if (node.isEditable) {
                    editableCount++
                    if (!label.isNullOrBlank()) {
                        editableFieldLabels.add(label)
                    }
                }

                if (!label.isNullOrBlank()) {
                    if (com.example.screen.SecureScreenGuard.isSensitiveText(label)) {
                        redactedCount++
                    } else {
                        val lower = label.lowercase()
                        val viewId = node.viewIdResourceName.orEmpty().lowercase()
                        val className = node.className?.toString().orEmpty().lowercase()
                        val isError = errorKeywords.any { it in lower } || "error" in viewId
                        val isMenu = navHints.any { it in viewId || it in className }
                        val role = when {
                            isError -> ScreenUiRole.ERROR
                            node.isEditable -> ScreenUiRole.FIELD
                            isMenu && node.isClickable -> ScreenUiRole.MENU
                            node.isClickable -> ScreenUiRole.BUTTON
                            else -> ScreenUiRole.TEXT
                        }

                        visibleTexts.add(label)
                        if (isError) detectedErrors.add(label)
                        if (node.isClickable) {
                            if (isMenu) menuOrNavItems.add(label) else clickableItems.add(label)
                        }
                        if (orderedElements.size < 60) {
                            val rect = android.graphics.Rect()
                            node.getBoundsInScreen(rect)
                            orderedElements.add(
                                ScreenUiElement(
                                    text = label,
                                    role = role,
                                    topPx = rect.top,
                                    leftPx = rect.left
                                )
                            )
                        }
                    }
                }
            }

            for (i in 0 until node.childCount) {
                traverse(node.getChild(i), depth + 1)
            }
        }

        traverse(root, 0)

        return if (visibleTexts.isEmpty() && clickableItems.isEmpty() && editableCount == 0) {
            ScreenReadResult.Unavailable(
                "এই স্ক্রিন ($appLabel) অ্যাক্সেসিবিলিটি তথ্য দেয়নি।"
            )
        } else {
            ScreenReadResult.Success(
                ScreenSnapshot(
                    packageName = pkg,
                    visibleTexts = visibleTexts.toList(),
                    clickableItems = clickableItems.toList(),
                    editableFieldCount = editableCount,
                    appLabel = appLabel,
                    menuOrNavItems = menuOrNavItems.toList(),
                    editableFieldLabels = editableFieldLabels.toList(),
                    detectedErrors = detectedErrors.toList(),
                    hasScrollableContent = hasScrollable,
                    redactedSensitiveCount = redactedCount,
                    orderedElements = orderedElements
                )
            )
        }
    }

    fun clickNodeMatching(targetText: String): ScreenActionResult {
        val query = targetText.trim()
        if (query.isBlank()) {
            return ScreenActionResult.Failed("স্ক্রিনের কোন বাটনে ট্যাপ করতে হবে তা বলো।")
        }
        val root = rootInActiveWindow
            ?: return ScreenActionResult.Failed("বর্তমান স্ক্রিন অ্যাক্সেস করা যাচ্ছে না।")

        val searchTerms = com.example.action.ActionEngine.findPhoneticUiAliases(query)
        val matchedPairs = LinkedHashMap<String, Pair<AccessibilityNodeInfo, String>>()

        for (term in searchTerms) {
            val found = root.findAccessibilityNodeInfosByText(term).orEmpty()
            for (node in found) {
                if (node.isPassword) continue
                val clickable = if (node.isClickable) node else findClickableParent(node)
                if (clickable != null) {
                    val label = listOfNotNull(
                        node.text?.toString()?.trim()?.takeIf { it.isNotBlank() },
                        node.contentDescription?.toString()?.trim()?.takeIf { it.isNotBlank() },
                        clickable.text?.toString()?.trim()?.takeIf { it.isNotBlank() },
                        clickable.contentDescription?.toString()?.trim()?.takeIf { it.isNotBlank() }
                    ).firstOrNull().orEmpty().ifBlank { term }

                    val bounds = android.graphics.Rect()
                    clickable.getBoundsInScreen(bounds)
                    val uniqueKey = "${bounds.left}:${bounds.top}:${label.lowercase()}"
                    if (!matchedPairs.containsKey(uniqueKey)) {
                        matchedPairs[uniqueKey] = clickable to label
                    }
                }
            }
        }

        val candidates = matchedPairs.values.toList()
        if (candidates.isEmpty()) {
            return ScreenActionResult.Failed("এই স্ক্রিনে \"$query\" বাটনটি খুঁজে পাওয়া যায়নি।")
        }

        if (candidates.size > 1) {
            val labels = candidates.map { it.second }.take(5)
            return ScreenActionResult.Failed(
                reason = "স্ক্রিনে \"$query\"-এর সাথে মিলে এমন ${candidates.size}টি বাটন পাওয়া গেছে (${labels.joinToString(", ")})। কোনটিতে ট্যাপ করতে হবে স্পষ্ট করে বলো।",
                ambiguousCandidates = labels
            )
        }

        val (targetToClick, chosenLabel) = candidates.first()
        return if (targetToClick.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
            ScreenActionResult.Success("\"$chosenLabel\" বাটনে ট্যাপ করা হয়েছে।")
        } else {
            ScreenActionResult.Failed("এই স্ক্রিনে \"$query\" বাটনটি ট্যাপ করা যায়নি।")
        }
    }

    private fun findClickableParent(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        var current = node.parent
        var hops = 0
        while (current != null && hops < 5) {
            if (current.isClickable) return current
            current = current.parent
            hops++
        }
        return null
    }

    fun scrollActiveWindow(forward: Boolean): ScreenActionResult {
        val root = rootInActiveWindow
            ?: return ScreenActionResult.Failed("বর্তমান স্ক্রিন অ্যাক্সেস করা যাচ্ছে না।")
        val action = if (forward) {
            AccessibilityNodeInfo.ACTION_SCROLL_FORWARD
        } else {
            AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
        }
        val scrollable = findScrollableNode(root)
            ?: return ScreenActionResult.Failed("এই স্ক্রিনে স্ক্রল করার মতো অংশ পাওয়া যায়নি।")
        return if (scrollable.performAction(action)) {
            ScreenActionResult.Success(if (forward) "নিচে স্ক্রল করা হয়েছে।" else "উপরে স্ক্রল করা হয়েছে।")
        } else {
            ScreenActionResult.Failed("এই স্ক্রিনে আর স্ক্রল করা যাচ্ছে না।")
        }
    }

    private fun findScrollableNode(node: AccessibilityNodeInfo?, depth: Int = 0): AccessibilityNodeInfo? {
        if (node == null || depth > 16) return null
        if (node.isScrollable) return node
        for (i in 0 until node.childCount) {
            val found = findScrollableNode(node.getChild(i), depth + 1)
            if (found != null) return found
        }
        return null
    }

    fun typeIntoEditableNode(text: String): ScreenActionResult {
        val root = rootInActiveWindow
            ?: return ScreenActionResult.Failed("বর্তমান স্ক্রিন অ্যাক্সেস করা যাচ্ছে না।")
        val target = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
            ?.takeIf { it.isEditable && !it.isPassword }
            ?: findFirstEditableNode(root)
            ?: return ScreenActionResult.Failed("বর্তমান স্ক্রিনে কোনো লেখার ঘর পাওয়া যায়নি।")

        val args = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
        }
        return if (target.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)) {
            ScreenActionResult.Success("সক্রিয় লেখার ঘরে টেক্সট লেখা হয়েছে।")
        } else {
            ScreenActionResult.Failed("বর্তমান অ্যাপ স্বয়ংক্রিয় লেখা আটকে দিয়েছে।")
        }
    }

    private fun findFirstEditableNode(node: AccessibilityNodeInfo?, depth: Int = 0): AccessibilityNodeInfo? {
        if (node == null || depth > 16) return null
        if (node.isEditable && !node.isPassword) return node
        for (i in 0 until node.childCount) {
            val found = findFirstEditableNode(node.getChild(i), depth + 1)
            if (found != null) return found
        }
        return null
    }

    fun performBackNavigation(): Boolean {
        return performGlobalAction(GLOBAL_ACTION_BACK)
    }

    fun inspectWhatsAppChatWindow(expectedRecipient: String): WhatsAppUiCheck {
        val root = rootInActiveWindow
            ?: return WhatsAppUiCheck(false, false, "", "", false, "সক্রিয় স্ক্রিন অ্যাক্সেসযোগ্য নয়।")
        val pkg = root.packageName?.toString().orEmpty()
        if (pkg != "com.whatsapp" && pkg != "com.whatsapp.w4b") {
            return WhatsAppUiCheck(false, false, "", "", false, "হোয়াটসঅ্যাপ এখন সামনে খোলা নেই ($pkg)।")
        }

        val texts = collectShallowTexts(root, maxNodes = 40)
        val headerMatch = if (expectedRecipient.isNotBlank()) {
            texts.firstOrNull { it.contains(expectedRecipient, ignoreCase = true) }.orEmpty()
        } else {
            texts.firstOrNull().orEmpty()
        }
        val editNode = findFirstEditableNode(root)
        val composerText = editNode?.text?.toString().orEmpty()
        val sendNode = findWhatsAppSendButton(root)

        return WhatsAppUiCheck(
            isWhatsAppForeground = true,
            headerMatched = expectedRecipient.isBlank() || headerMatch.isNotBlank(),
            detectedHeader = headerMatch.ifBlank { texts.firstOrNull().orEmpty() },
            composerText = composerText,
            hasSendButton = sendNode != null,
            detail = "হোয়াটসঅ্যাপ স্ক্রিন যাচাই হয়েছে।"
        )
    }

    fun automateWhatsAppSearchAndOpen(targetName: String): ScreenActionResult {
        val query = targetName.trim()
        if (query.isBlank()) {
            return ScreenActionResult.Failed("হোয়াটসঅ্যাপে কার চ্যাট বা গ্রুপ খুলতে হবে তা বলো।")
        }
        val root = rootInActiveWindow
            ?: return ScreenActionResult.Failed("হোয়াটসঅ্যাপ স্ক্রিন অ্যাক্সেস করা যাচ্ছে না।")
        val pkg = root.packageName?.toString().orEmpty()
        if (pkg != "com.whatsapp" && pkg != "com.whatsapp.w4b") {
            return ScreenActionResult.Failed("হোয়াটসঅ্যাপ এখনো স্ক্রিনে খোলেনি।")
        }

        val ordinal = com.example.action.ActionEngine.parseBengaliOrEnglishOrdinal(query)
        if (ordinal != null) {
            val rows = collectClickableContentCards(root)
            if (ordinal in 1..rows.size) {
                val (rowNode, label) = rows[ordinal - 1]
                if (rowNode.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
                    return ScreenActionResult.Success("${ordinal} নম্বর চ্যাট (\"${label.take(40)}\") খোলা হয়েছে।")
                }
            }
        }

        val directMatches = root.findAccessibilityNodeInfosByText(query)
            ?.filter { node ->
                !node.isPassword && (node.isClickable || findClickableParent(node) != null)
            }.orEmpty()

        val distinctTitles = directMatches
            .mapNotNull { it.text?.toString()?.trim()?.takeIf { t -> t.isNotBlank() } }
            .distinctBy { it.lowercase() }

        if (distinctTitles.size > 1 && distinctTitles.none { it.equals(query, ignoreCase = true) }) {
            return ScreenActionResult.Failed(
                "\"$query\" নামে একাধিক চ্যাট পাওয়া গেছে (${distinctTitles.take(3).joinToString(", ")})। অনুগ্রহ করে পূর্ণ নাম বলো।"
            )
        }

        val exactOrSingle = directMatches.firstOrNull {
            it.text?.toString()?.trim()?.equals(query, ignoreCase = true) == true
        } ?: directMatches.firstOrNull()

        if (exactOrSingle != null) {
            val clickable = if (exactOrSingle.isClickable) exactOrSingle else findClickableParent(exactOrSingle)
            if (clickable != null && clickable.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
                return ScreenActionResult.Success("\"$query\"-এর হোয়াটসঅ্যাপ চ্যাট খোলা হয়েছে।")
            }
        }

        val variants = com.example.action.ActionEngine.buildContactSearchVariants(query)
        val fuzzyRow = collectClickableContentCards(root).firstOrNull { (_, label) ->
            val lower = label.lowercase()
            variants.any { v -> v.length >= 2 && v in lower }
        }
        if (fuzzyRow != null && fuzzyRow.first.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
            return ScreenActionResult.Success("\"${fuzzyRow.second.take(40)}\"-এর হোয়াটসঅ্যাপ চ্যাট খোলা হয়েছে।")
        }

        val searchNode = findNodeByDescriptionOrId(root, listOf("search"), "menuitem_search")
        if (searchNode != null) {
            val clickableSearch = if (searchNode.isClickable) searchNode else findClickableParent(searchNode)
            clickableSearch?.performAction(AccessibilityNodeInfo.ACTION_CLICK)
            val refreshed = rootInActiveWindow ?: root
            val editable = findFirstEditableNode(refreshed)
            if (editable != null) {
                val args = Bundle().apply {
                    putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, query)
                }
                editable.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
                return ScreenActionResult.Success("হোয়াটসঅ্যাপ সার্চে \"$query\" লেখা হয়েছে। তালিকা থেকে সঠিক চ্যাটটি বাছাই করো।")
            }
        }

        return ScreenActionResult.Failed("হোয়াটসঅ্যাপের ভেতর \"$query\" স্বয়ংক্রিয়ভাবে খুঁজে পাওয়া যায়নি।")
    }

    fun verifyAndSendWhatsAppMessage(expectedRecipient: String, messageBody: String): ScreenActionResult {
        val root = rootInActiveWindow
            ?: return ScreenActionResult.Failed("হোয়াটসঅ্যাপ স্ক্রিন অ্যাক্সেস করা যাচ্ছে না।")
        val pkg = root.packageName?.toString().orEmpty()
        if (pkg != "com.whatsapp" && pkg != "com.whatsapp.w4b") {
            return ScreenActionResult.Failed("হোয়াটসঅ্যাপ এখন স্ক্রিনে খোলা নেই।")
        }

        val check = inspectWhatsAppChatWindow(expectedRecipient)
        if (!check.headerMatched) {
            return ScreenActionResult.Failed(
                "সক্রিয় চ্যাটের নাম (${check.detectedHeader.ifBlank { "অজানা" }}) \"$expectedRecipient\"-এর সাথে মেলেনি। নিরাপত্তার জন্য পাঠানো বাতিল করা হয়েছে।"
            )
        }

        val editNode = findFirstEditableNode(root)
            ?: return ScreenActionResult.Failed("হোয়াটসঅ্যাপে মেসেজ লেখার ঘর পাওয়া যায়নি।")

        val currentInput = editNode.text?.toString().orEmpty().trim()
        if (currentInput != messageBody.trim()) {
            val args = Bundle().apply {
                putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, messageBody)
            }
            if (!editNode.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)) {
                return ScreenActionResult.Failed("হোয়াটসঅ্যাপে মেসেজ টাইপ করা যায়নি।")
            }
        }

        val updatedRoot = rootInActiveWindow ?: root
        val sendBtn = findWhatsAppSendButton(updatedRoot)
            ?: return ScreenActionResult.Failed("${check.detectedHeader.ifBlank { expectedRecipient }}-এর জন্য মেসেজ লেখা হয়েছে, তবে Send বাটন যাচাই করা যায়নি।")

        val clickableSend = if (sendBtn.isClickable) sendBtn else findClickableParent(sendBtn)
        return if (clickableSend != null && clickableSend.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
            ScreenActionResult.Success("${check.detectedHeader.ifBlank { expectedRecipient }}-কে হোয়াটসঅ্যাপ মেসেজ পাঠানো হয়েছে।")
        } else {
            ScreenActionResult.Failed("মেসেজ প্রস্তুত হয়েছে, তবে Send বাটনে ক্লিক করা যায়নি। অনুগ্রহ করে নিজে Send ট্যাপ করো।")
        }
    }

    fun triggerWhatsAppVoiceCallButton(): ScreenActionResult {
        val root = rootInActiveWindow
            ?: return ScreenActionResult.Failed("হোয়াটসঅ্যাপ স্ক্রিন অ্যাক্সেস করা যাচ্ছে না।")
        val pkg = root.packageName?.toString().orEmpty()
        if (pkg != "com.whatsapp" && pkg != "com.whatsapp.w4b") {
            return ScreenActionResult.Failed("হোয়াটসঅ্যাপ এখন সামনে খোলা নেই।")
        }
        val callNode = findNodeByDescriptionOrId(root, listOf("voice call", "call"), "voice_call_btn")
            ?: return ScreenActionResult.Failed("এই স্ক্রিনে হোয়াটসঅ্যাপ ভয়েস কল বাটন পাওয়া যায়নি।")
        val clickable = if (callNode.isClickable) callNode else findClickableParent(callNode)
        return if (clickable != null && clickable.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
            ScreenActionResult.Success("হোয়াটসঅ্যাপ ভয়েস কল শুরু করা হয়েছে।")
        } else {
            ScreenActionResult.Failed("হোয়াটসঅ্যাপ ভয়েস কল বাটনে ট্যাপ করা যায়নি।")
        }
    }

    fun automateYouTubeSearch(query: String): ScreenActionResult {
        val trimmed = query.trim()
        if (trimmed.isBlank()) {
            return ScreenActionResult.Failed("ইউটিউবে কী খুঁজতে হবে তা বলো।")
        }
        val root = rootInActiveWindow
            ?: return ScreenActionResult.Failed("ইউটিউব স্ক্রিন অ্যাক্সেস করা যাচ্ছে না।")
        val pkg = root.packageName?.toString().orEmpty()
        if (pkg != "com.google.android.youtube") {
            return ScreenActionResult.Failed("ইউটিউব এখন সামনে খোলা নেই ($pkg)।")
        }

        // 1. If search bar is not yet editable, tap YouTube Search icon
        var editable = findFirstEditableNode(root)
        if (editable == null) {
            val searchBtn = findNodeByDescriptionOrId(root, listOf("search", "সার্চ"), "menu_search")
                ?: findNodeByDescriptionOrId(root, listOf("search youtube"), "search_button")
            val clickable = searchBtn?.let { if (it.isClickable) it else findClickableParent(it) }
            clickable?.performAction(AccessibilityNodeInfo.ACTION_CLICK)
            val refreshed = rootInActiveWindow ?: root
            editable = findFirstEditableNode(refreshed)
        }

        if (editable == null) {
            return ScreenActionResult.Failed("ইউটিউবের সার্চ বক্স পাওয়া যায়নি।")
        }

        val args = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, trimmed)
        }
        if (!editable.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)) {
            return ScreenActionResult.Failed("ইউটিউব সার্চ বক্সে লেখা সম্ভব হয়নি।")
        }

        // Submit via IME action if supported on Android 11+, or tap search suggestion matching query
        val imeSent = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R) {
            editable.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id)
        } else {
            false
        }
        if (!imeSent) {
            val latestRoot = rootInActiveWindow ?: root
            val submitBtn = findNodeByDescriptionOrId(latestRoot, listOf("search", "submit"), "search_type_icon")
            val clickableSubmit = submitBtn?.let { if (it.isClickable) it else findClickableParent(it) }
            clickableSubmit?.performAction(AccessibilityNodeInfo.ACTION_CLICK)
        }
        return ScreenActionResult.Success("ইউটিউবে \"$trimmed\" সার্চ করা হয়েছে।")
    }

    private fun collectShallowTexts(node: AccessibilityNodeInfo?, maxNodes: Int, depth: Int = 0): List<String> {
        val out = mutableListOf<String>()
        fun walk(n: AccessibilityNodeInfo?, d: Int) {
            if (n == null || d > 12 || out.size >= maxNodes) return
            if (!n.isPassword) {
                val txt = n.text?.toString()?.trim()?.takeIf { it.isNotBlank() }
                    ?: n.contentDescription?.toString()?.trim()?.takeIf { it.isNotBlank() }
                if (!txt.isNullOrBlank()) out.add(txt)
            }
            for (i in 0 until n.childCount) {
                walk(n.getChild(i), d + 1)
            }
        }
        walk(node, depth)
        return out
    }

    private fun findWhatsAppSendButton(root: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        return findNodeByDescriptionOrId(root, listOf("send"), "send")
    }

    private fun findNodeByDescriptionOrId(
        node: AccessibilityNodeInfo?,
        descKeywords: List<String>,
        viewIdSuffix: String,
        depth: Int = 0
    ): AccessibilityNodeInfo? {
        if (node == null || depth > 18) return null
        val viewId = node.viewIdResourceName.orEmpty().lowercase()
        val desc = node.contentDescription?.toString()?.trim()?.lowercase().orEmpty()
        if (viewId.endsWith(":id/$viewIdSuffix") || descKeywords.any { desc == it || desc.startsWith("$it ") }) {
            return node
        }
        for (i in 0 until node.childCount) {
            val found = findNodeByDescriptionOrId(node.getChild(i), descKeywords, viewIdSuffix, depth + 1)
            if (found != null) return found
        }
        return null
    }

    fun clickResultByOrdinal(ordinalIndex: Int, fallbackKeywords: List<String> = emptyList()): ScreenActionResult {
        if (ordinalIndex < 1) {
            return ScreenActionResult.Failed("সঠিক ক্রমিক নম্বর (যেমন ১, ২, ৩...) বলো।")
        }
        val root = rootInActiveWindow
            ?: return ScreenActionResult.Failed("বর্তমান স্ক্রিন অ্যাক্সেস করা যাচ্ছে না।")

        val pkg = root.packageName?.toString().orEmpty()
        val clickableCards = collectClickableContentCards(root)
        val youtubeFiltered = if (pkg == "com.google.android.youtube") {
            clickableCards.filter { (_, label) ->
                val l = label.lowercase()
                l.length >= 10 && l !in setOf("all", "shorts", "videos", "unwatched", "watched", "recently uploaded", "live")
            }.ifEmpty { clickableCards }
        } else {
            clickableCards
        }
        val filtered = if (fallbackKeywords.isNotEmpty()) {
            val kw = youtubeFiltered.filter { (_, label) ->
                fallbackKeywords.any { k -> k in label.lowercase() }
            }
            kw.ifEmpty { youtubeFiltered }
        } else {
            youtubeFiltered
        }

        if (filtered.isEmpty()) {
            return ScreenActionResult.Failed("স্ক্রিনে ক্লিক করার মতো কোনো ফলাফল কার্ড পাওয়া যায়নি।")
        }
        if (ordinalIndex > filtered.size) {
            return ScreenActionResult.Failed("বর্তমান স্ক্রিনে মাত্র ${filtered.size}টি আইটেম দেখা যাচ্ছে। আরও নিচে স্ক্রল করতে বলো।")
        }
        val (targetNode, label) = filtered[ordinalIndex - 1]
        return if (targetNode.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
            val shortLabel = label.take(55)
            ScreenActionResult.Success("${ordinalIndex} নম্বর আইটেম (\"$shortLabel\") খোলা হয়েছে।")
        } else {
            ScreenActionResult.Failed("${ordinalIndex} নম্বর আইটেমে ক্লিক করা যায়নি।")
        }
    }

    private fun collectClickableContentCards(root: AccessibilityNodeInfo): List<Pair<AccessibilityNodeInfo, String>> {
        val candidates = mutableListOf<Triple<AccessibilityNodeInfo, String, Int>>()
        val ignoreNavLabels = setOf(
            "back", "navigate up", "search", "menu", "more options", "home", "shorts",
            "subscriptions", "you", "library", "notifications", "cast", "voice search"
        )
        fun walk(node: AccessibilityNodeInfo?, depth: Int) {
            if (node == null || depth > 18 || candidates.size >= 40) return
            if (node.isClickable && !node.isPassword && !node.isEditable) {
                val rect = android.graphics.Rect()
                node.getBoundsInScreen(rect)
                val height = rect.bottom - rect.top
                val width = rect.right - rect.left
                val combinedText = collectShallowTexts(node, maxNodes = 8)
                    .joinToString(" • ")
                    .trim()
                val lower = combinedText.lowercase()
                val isTopToolbar = rect.top < 190 && height < 170
                val isBottomNav = height < 190 && width < 260 && lower in ignoreNavLabels
                if (combinedText.length >= 4 && !isTopToolbar && !isBottomNav && height >= 90) {
                    candidates.add(Triple(node, combinedText, rect.top))
                    return
                }
            }
            for (i in 0 until node.childCount) {
                walk(node.getChild(i), depth + 1)
            }
        }
        walk(root, 0)
        return candidates
            .sortedBy { it.third }
            .distinctBy { it.second.lowercase() }
            .map { it.first to it.second }
    }

    fun inspectYouTubeVideoPlayer(): Boolean {
        val root = rootInActiveWindow ?: return false
        if (root.packageName?.toString() != "com.google.android.youtube") return false
        val texts = collectShallowTexts(root, maxNodes = 30).map { it.lowercase() }
        val playerMarkers = listOf("pause video", "play video", "fullscreen", "subscribe", "share", "save", "remix", "মন্তব্য", "লাইক")
        return playerMarkers.any { marker -> texts.any { marker in it } } ||
            findNodeByDescriptionOrId(root, listOf("pause video", "play video", "enter fullscreen"), "player_view") != null
    }

    fun automateTikTokSearch(query: String): ScreenActionResult {
        val trimmed = query.trim()
        if (trimmed.isBlank()) {
            return ScreenActionResult.Failed("টিকটকে কী খুঁজতে হবে তা বলো।")
        }
        val root = rootInActiveWindow
            ?: return ScreenActionResult.Failed("টিকটক স্ক্রিন অ্যাক্সেস করা যাচ্ছে না।")
        val pkg = root.packageName?.toString().orEmpty()
        if (pkg != "com.zhiliaoapp.musically" && pkg != "com.ss.android.ugc.trill") {
            return ScreenActionResult.Failed("টিকটক এখন সামনে খোলা নেই।")
        }
        var editable = findFirstEditableNode(root)
        if (editable == null) {
            val searchBtn = findNodeByDescriptionOrId(root, listOf("search", "সার্চ"), "search")
            val clickable = searchBtn?.let { if (it.isClickable) it else findClickableParent(it) }
            clickable?.performAction(AccessibilityNodeInfo.ACTION_CLICK)
            val refreshed = rootInActiveWindow ?: root
            editable = findFirstEditableNode(refreshed)
        }
        if (editable == null) {
            return ScreenActionResult.Failed("টিকটকের সার্চ বক্স পাওয়া যায়নি।")
        }
        val args = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, trimmed)
        }
        if (!editable.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)) {
            return ScreenActionResult.Failed("টিকটক সার্চ বক্সে লেখা যায়নি।")
        }
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R) {
            editable.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id)
        }
        return ScreenActionResult.Success("টিকটকে \"$trimmed\" সার্চ করা হয়েছে।")
    }
}
