package com.example.screen

import com.example.accessibility.ScreenSnapshot
import com.example.accessibility.ScreenUiElement
import com.example.accessibility.ScreenUiRole
import kotlin.math.abs

sealed interface ScreenReferenceResolution {
    data class ResolvedTarget(
        val element: ScreenUiElement,
        val explanationBn: String,
        val isFromPreviousSnapshot: Boolean = false
    ) : ScreenReferenceResolution

    data class StaleOrUnavailable(
        val reasonBn: String
    ) : ScreenReferenceResolution
}

/**
 * Tracks active and previous [ScreenSnapshot] state, resolves contextual / relative /
 * ordinal Bengali & English UI references ("ওইটা", "তার পাশে", "দ্বিতীয়টা", "আগেরটা"),
 * and invalidates stale node targets whenever foreground app or screen structure changes.
 */
class ScreenContextEngine(
    private val staleTimeoutMs: Long = DEFAULT_STALE_TIMEOUT_MS
) {
    @Volatile
    private var currentSnapshot: ScreenSnapshot? = null

    @Volatile
    private var previousSnapshot: ScreenSnapshot? = null

    @Volatile
    private var currentLines: List<String> = emptyList()

    @Volatile
    private var currentSourceLayer: String = ""

    @Volatile
    private var lastReferencedIndex: Int = -1

    @Synchronized
    fun recordSnapshot(
        snapshot: ScreenSnapshot?,
        combinedLines: List<String>,
        sourceLayer: String
    ) {
        val prev = currentSnapshot
        if (snapshot != null) {
            if (prev != null && hasSignificantScreenChange(prev, snapshot)) {
                previousSnapshot = prev
                lastReferencedIndex = -1
            } else if (prev == null) {
                lastReferencedIndex = -1
            }
            currentSnapshot = snapshot
        } else if (prev != null && combinedLines.isNotEmpty()) {
            // OCR-only screen update when foreground package changed or tree unavailable
            previousSnapshot = prev
            currentSnapshot = ScreenSnapshot(
                packageName = prev.packageName,
                visibleTexts = combinedLines,
                clickableItems = emptyList(),
                editableFieldCount = 0,
                capturedAt = System.currentTimeMillis(),
                appLabel = prev.appLabel,
                orderedElements = combinedLines.mapIndexed { idx, line ->
                    ScreenUiElement(
                        text = line,
                        role = ScreenUiRole.TEXT,
                        topPx = idx * 80,
                        leftPx = 40
                    )
                }
            )
            lastReferencedIndex = -1
        }
        currentLines = combinedLines
        currentSourceLayer = sourceLayer
    }

    @Synchronized
    fun invalidateIfChanged(
        foregroundPackage: String?,
        nowMs: Long = System.currentTimeMillis()
    ): Boolean {
        val snap = currentSnapshot ?: return false
        val pkgChanged = !foregroundPackage.isNullOrBlank() &&
            snap.packageName.isNotBlank() &&
            !snap.packageName.equals(foregroundPackage, ignoreCase = true)
        val expired = (nowMs - snap.capturedAt) > staleTimeoutMs
        if (pkgChanged || expired) {
            previousSnapshot = snap
            currentSnapshot = null
            lastReferencedIndex = -1
            return true
        }
        return false
    }

    @Synchronized
    fun currentContextSummary(): String {
        val snap = currentSnapshot ?: return ""
        val app = snap.appLabel.ifBlank { snap.packageName }
        val highlights = currentLines.take(6).joinToString(" | ")
        return "App=$app, Layer=$currentSourceLayer, Elements=${snap.orderedElements.size}, Top=$highlights"
    }

    @Synchronized
    fun snapshotPair(): Pair<ScreenSnapshot?, ScreenSnapshot?> = currentSnapshot to previousSnapshot

    @Synchronized
    fun clear() {
        currentSnapshot = null
        previousSnapshot = null
        currentLines = emptyList()
        currentSourceLayer = ""
        lastReferencedIndex = -1
    }

    @Synchronized
    fun resolveContextReference(
        userQuery: String,
        snapshotOverride: ScreenSnapshot? = currentSnapshot,
        currentForegroundPkg: String? = null,
        nowMs: Long = System.currentTimeMillis()
    ): ScreenReferenceResolution {
        val query = userQuery.trim().lowercase()
        val snap = snapshotOverride
            ?: return ScreenReferenceResolution.StaleOrUnavailable(
                "আগের স্ক্রিনের কোনো সক্রিয় তথ্য নেই; অনুগ্রহ করে আবার স্ক্রিনটি পড়ি।"
            )

        if (nowMs - snap.capturedAt > staleTimeoutMs) {
            invalidateIfChanged(currentForegroundPkg, nowMs)
            return ScreenReferenceResolution.StaleOrUnavailable(
                "স্ক্রিনের আগের তথ্যটি পুরোনো হয়ে গেছে। নির্ভুল কাজের জন্য স্ক্রিনটি আবার পড়ে নিচ্ছি।"
            )
        }

        if (!currentForegroundPkg.isNullOrBlank() &&
            snap.packageName.isNotBlank() &&
            !snap.packageName.equals(currentForegroundPkg, ignoreCase = true)
        ) {
            invalidateIfChanged(currentForegroundPkg, nowMs)
            return ScreenReferenceResolution.StaleOrUnavailable(
                "সামনের অ্যাপ বদলে গেছে ($currentForegroundPkg)। পুরোনো স্ক্রিনের বোতামে চাপ না দিয়ে নতুন স্ক্রিন পরীক্ষা করছি।"
            )
        }

        val ordered = buildOrderedCandidates(snap)
        if (ordered.isEmpty()) {
            return ScreenReferenceResolution.StaleOrUnavailable(
                "বর্তমান স্ক্রিনে কোনো শনাক্তযোগ্য উপাদান পাওয়া যায়নি।"
            )
        }

        // 1. Previous screen / element reference
        if ("আগেরটা" in query || "আগের পেজ" in query || "previous" in query) {
            val prev = previousSnapshot
            val prevOrdered = prev?.let { buildOrderedCandidates(it) }.orEmpty()
            val prevEl = prevOrdered.firstOrNull()
            return if (prevEl != null) {
                ScreenReferenceResolution.ResolvedTarget(
                    element = prevEl,
                    explanationBn = "আগের স্ক্রিন (${prev?.appLabel?.ifBlank { prev.packageName }}) থেকে \"${prevEl.text}\" পাওয়া গেছে।",
                    isFromPreviousSnapshot = true
                )
            } else {
                ScreenReferenceResolution.StaleOrUnavailable("আগের স্ক্রিনের কোনো সংরক্ষিত উপাদান পাওয়া যায়নি।")
            }
        }

        // 2. Ordinal reference (১ম / ২য় / ৩য় / second / third...)
        val ordinal = parseContextualOrdinal(query)
        if (ordinal != null) {
            val idx = ordinal - 1
            return if (idx in ordered.indices) {
                lastReferencedIndex = idx
                val chosen = ordered[idx]
                ScreenReferenceResolution.ResolvedTarget(
                    element = chosen,
                    explanationBn = "${ordinal} নম্বর উপাদান হলো \"${chosen.text}\"।"
                )
            } else {
                ScreenReferenceResolution.StaleOrUnavailable(
                    "বর্তমান স্ক্রিনে ${ordered.size}টি উপাদান আছে, ${ordinal} নম্বরটি পাওয়া যায়নি।"
                )
            }
        }

        // 3. Adjacent / beside reference ("তার পাশে", "পাশেরটা", "next to it")
        if ("তার পাশে" in query || "পাশের" in query || "পাশে" in query || "next to it" in query || "beside" in query) {
            val anchorIdx = lastReferencedIndex.takeIf { it in ordered.indices } ?: 0
            val anchor = ordered[anchorIdx]
            val beside = ordered.withIndex()
                .filter { (i, el) ->
                    i != anchorIdx &&
                        abs(el.topPx - anchor.topPx) <= 140 &&
                        el.leftPx != anchor.leftPx
                }
                .minByOrNull { (_, el) -> abs(el.leftPx - anchor.leftPx) }
                ?: ordered.getOrNull(anchorIdx + 1)?.let { IndexedValue(anchorIdx + 1, it) }

            return if (beside != null) {
                lastReferencedIndex = beside.index
                ScreenReferenceResolution.ResolvedTarget(
                    element = beside.value,
                    explanationBn = "\"${anchor.text}\"-এর পাশের উপাদান হলো \"${beside.value.text}\"।"
                )
            } else {
                ScreenReferenceResolution.StaleOrUnavailable(
                    "\"${anchor.text}\"-এর পাশে আলাদা কোনো উপাদান পাওয়া যায়নি।"
                )
            }
        }

        // 4. Relative vertical position ("নিচেরটা", "উপরেরটা", "bottom", "top")
        if ("নিচেরটা" in query || "সবচেয়ে নিচে" in query || "bottom" in query) {
            val target = ordered.withIndex().maxByOrNull { it.value.topPx } ?: IndexedValue(ordered.lastIndex, ordered.last())
            lastReferencedIndex = target.index
            return ScreenReferenceResolution.ResolvedTarget(
                element = target.value,
                explanationBn = "নিচের দিকের উপাদান হলো \"${target.value.text}\"।"
            )
        }
        if ("উপরেরটা" in query || "সবচেয়ে উপরে" in query || "top" in query) {
            val target = ordered.withIndex().minByOrNull { it.value.topPx } ?: IndexedValue(0, ordered.first())
            lastReferencedIndex = target.index
            return ScreenReferenceResolution.ResolvedTarget(
                element = target.value,
                explanationBn = "উপরের দিকের উপাদান হলো \"${target.value.text}\"।"
            )
        }

        // 5. Deictic pronoun ("ওইটা", "ওটা", "এটা", "this one", "that one")
        if ("ওইটা" in query || "ওটা" in query || "এটা" in query || "এটাই" in query ||
            "this one" in query || "that one" in query || "it" == query
        ) {
            val targetIdx = lastReferencedIndex.takeIf { it in ordered.indices } ?: 0
            lastReferencedIndex = targetIdx
            val chosen = ordered[targetIdx]
            return ScreenReferenceResolution.ResolvedTarget(
                element = chosen,
                explanationBn = "সর্বশেষ নির্দেশিত উপাদান \"${chosen.text}\" নির্বাচন করা হয়েছে।"
            )
        }

        return ScreenReferenceResolution.StaleOrUnavailable(
            "নির্দিষ্ট কোনো স্ক্রিন উপাদানের নাম উল্লেখ করো।"
        )
    }

    private fun buildOrderedCandidates(snap: ScreenSnapshot): List<ScreenUiElement> {
        if (snap.orderedElements.isNotEmpty()) {
            val actionables = snap.orderedElements.filter {
                it.role == ScreenUiRole.BUTTON || it.role == ScreenUiRole.MENU || it.role == ScreenUiRole.FIELD
            }
            return if (actionables.isNotEmpty()) actionables else snap.orderedElements
        }
        val fallback = (snap.clickableItems + snap.menuOrNavItems + snap.visibleTexts).distinct()
        return fallback.mapIndexed { idx, label ->
            ScreenUiElement(
                text = label,
                role = if (label in snap.clickableItems) ScreenUiRole.BUTTON else ScreenUiRole.TEXT,
                topPx = idx * 80,
                leftPx = 40
            )
        }
    }

    private fun hasSignificantScreenChange(old: ScreenSnapshot, fresh: ScreenSnapshot): Boolean {
        if (!old.packageName.equals(fresh.packageName, ignoreCase = true)) return true
        val oldSet = old.visibleTexts.map { it.lowercase().trim() }.toSet()
        val newSet = fresh.visibleTexts.map { it.lowercase().trim() }.toSet()
        if (oldSet.isEmpty() || newSet.isEmpty()) return true
        val overlap = oldSet.intersect(newSet).size.toDouble() / maxOf(oldSet.size, newSet.size).toDouble()
        return overlap < 0.30
    }

    private fun parseContextualOrdinal(query: String): Int? {
        val map = mapOf(
            "প্রথমটা" to 1, "১মটা" to 1, "প্রথম" to 1, "first" to 1, "1st" to 1,
            "দ্বিতীয়টা" to 2, "দ্বিতীয়টা" to 2, "২য়টা" to 2, "দ্বিতীয়" to 2, "দ্বিতীয়" to 2, "second" to 2, "2nd" to 2,
            "তৃতীয়টা" to 3, "তৃতীয়টা" to 3, "৩য়টা" to 3, "তৃতীয়" to 3, "তৃতীয়" to 3, "third" to 3, "3rd" to 3,
            "চতুর্থটা" to 4, "৪র্থটা" to 4, "fourth" to 4, "4th" to 4,
            "পঞ্চমটা" to 5, "৫মটা" to 5, "fifth" to 5, "5th" to 5
        )
        return map.entries.firstOrNull { (key, _) -> key in query }?.value
    }

    companion object {
        const val DEFAULT_STALE_TIMEOUT_MS = 30_000L
    }
}
