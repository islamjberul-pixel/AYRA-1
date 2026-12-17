package com.example.voice

/**
 * Normalizes, deduplicates, and corrects noisy on-device Android STT transcripts
 * across Bengali, Banglish, and English without altering intended user meaning.
 */
object LiveTranscriptProcessor {

    private val MULTISPACE_REGEX = Regex("\\s+")

    private val ASR_CORRECTION_RULES: List<Pair<Regex, String>> = listOf(
        Regex("প্লে\\s*[অআ]স্টোর|প্লে\\s*এস্টোর|প্লেস্টোর|play\\s*a?store", RegexOption.IGNORE_CASE) to "Play Store",
        Regex("ইউটুব|ইউটিউপ|ইউটুবে|u\\s*tube|you\\s*tup", RegexOption.IGNORE_CASE) to "YouTube",
        Regex("স্ক্রল\\s*ডাউন্?|স্ক্রল\\s*ডাওন|ইস্ক্রল\\s*ডাউন", RegexOption.IGNORE_CASE) to "Scroll Down",
        Regex("স্ক্রল\\s*আপ|ইস্ক্রল\\s*আপ", RegexOption.IGNORE_CASE) to "Scroll Up",
        Regex("হো[ওযয়]া?টসাপ|হো[ওযয়]া?টস্যাপ|হোয়াটস্যাপ|হোয়াটসাপ|what'?s\\s*up\\s*app|watsapp", RegexOption.IGNORE_CASE) to "WhatsApp",
        Regex("ক্রোম\\s*ব্রাউসার|গরম\\s*খোলো", RegexOption.IGNORE_CASE) to "Chrome"
    )

    private val TRAILING_CONNECTORS = setOf(
        "এবং", "আর", "কিন্তু", "তবে", "তারপর", "যে", "দিয়ে", "দিয়ে",
        "থেকে", "করে", "and", "or", "with", "to", "for", "from"
    )

    fun processPartial(raw: String): String {
        val normalized = deduplicateWordsAndPhrases(raw)
        if (normalized.isBlank()) return ""
        return applyAsrCorrections(normalized)
    }

    fun processFinal(raw: String): String {
        val partialCleaned = processPartial(raw)
        if (partialCleaned.isBlank()) return ""
        return partialCleaned.trimEnd(' ', ',', '।', '.')
            .ifBlank { partialCleaned }
    }

    fun isLikelyIncomplete(raw: String): Boolean {
        val clean = processPartial(raw)
        if (clean.isBlank()) return false
        val tokens = clean.split(' ').filter { it.isNotBlank() }
        if (tokens.isEmpty()) return false
        val last = tokens.last().lowercase().trimEnd(',', '.', '।', '?')
        return last in TRAILING_CONNECTORS || clean.endsWith("...")
    }

    fun applyAsrCorrections(input: String): String {
        var out = input
        for ((pattern, replacement) in ASR_CORRECTION_RULES) {
            out = out.replace(pattern, replacement)
        }
        return out.replace(MULTISPACE_REGEX, " ").trim()
    }

    private val BENGALI_REDUPLICATED_WORDS = setOf(
        "না", "হ্যাঁ", "এক", "ধীরে", "আস্তে", "বার", "কখন", "কার", "কে",
        "কী", "কি", "ভালো", "ছোট", "বড়", "বড়", "সাথে", "পাশে", "মাঝে",
        "উপরে", "নিচে", "ভেতরে", "বাইরে", "দিন", "রাত", "ফিরে", "ঘুরে",
        "হয়ে", "হয়ে", "করে", "বলে", "চলে"
    )

    fun deduplicateWordsAndPhrases(raw: String): String {
        val collapsed = raw.replace(MULTISPACE_REGEX, " ").trim()
        if (collapsed.isBlank()) return ""
        val words = collapsed.split(' ')
        val deduped = ArrayList<String>(words.size)
        for (word in words) {
            val prev = deduped.lastOrNull()
            val prevPrev = if (deduped.size >= 2) deduped[deduped.size - 2] else null
            val isSameAsPrev = prev != null && prev.equals(word, ignoreCase = true)
            val allowPair = word.lowercase() in BENGALI_REDUPLICATED_WORDS &&
                (prevPrev == null || !prevPrev.equals(word, ignoreCase = true))
            if (!isSameAsPrev || allowPair) {
                deduped.add(word)
            }
        }
        // Collapse immediate 2-word phrase stutter: "a b a b" -> "a b"
        if (deduped.size >= 4) {
            val collapsedPhrases = ArrayList<String>(deduped.size)
            var i = 0
            while (i < deduped.size) {
                if (i + 3 < deduped.size &&
                    deduped[i].equals(deduped[i + 2], ignoreCase = true) &&
                    deduped[i + 1].equals(deduped[i + 3], ignoreCase = true)
                ) {
                    collapsedPhrases.add(deduped[i])
                    collapsedPhrases.add(deduped[i + 1])
                    i += 4
                } else {
                    collapsedPhrases.add(deduped[i])
                    i++
                }
            }
            return collapsedPhrases.joinToString(" ").trim()
        }
        return deduped.joinToString(" ").trim()
    }
}
