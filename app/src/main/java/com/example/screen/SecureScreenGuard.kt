package com.example.screen

import android.graphics.Bitmap
import android.graphics.Color

object SecureScreenGuard {

    private val SENSITIVE_PACKAGE_KEYWORDS = listOf(
        "bkash", "nagad", "rocket", "upay", "cellfin", "nexuspay", "surecash",
        "bank", "wallet", "paypal", "payoneer", "stripe", "wise", "revolut",
        "1password", "bitwarden", "keepass", "lastpass", "dashlane", "authy",
        "authenticator", "autofill", "keychain", "credential"
    )

    private val SENSITIVE_TEXT_PATTERN = Regex(
        "\\b(otp|one[- ]time|verification code|verify code|passcode|password|pin code|cvv|2fa|auth code|secret key|private key)\\b|" +
            "(পাসওয়ার্ড|ওটিপি|পিন কোড|গোপন পিন|ভেরিফিকেশন কোড)",
        RegexOption.IGNORE_CASE
    )

    private val NUMERIC_OTP_LINE_PATTERN = Regex(
        "(otp|code|pin|ওটিপি|পিন|কোড).*?\\b\\d{4,8}\\b",
        RegexOption.IGNORE_CASE
    )

    fun isSensitivePackage(packageName: String): Boolean {
        val lower = packageName.trim().lowercase()
        if (lower.isBlank()) return false
        return SENSITIVE_PACKAGE_KEYWORDS.any { it in lower }
    }

    fun isSensitiveText(text: String): Boolean {
        val clean = text.trim()
        if (clean.isBlank()) return false
        return SENSITIVE_TEXT_PATTERN.containsMatchIn(clean) ||
            NUMERIC_OTP_LINE_PATTERN.containsMatchIn(clean)
    }

    fun filterSafeLines(lines: List<String>): Pair<List<String>, Int> {
        val safe = mutableListOf<String>()
        var redactedCount = 0
        for (line in lines) {
            val trimmed = line.trim()
            if (trimmed.isBlank()) continue
            if (isSensitiveText(trimmed)) {
                redactedCount++
            } else {
                safe.add(trimmed)
            }
        }
        return safe to redactedCount
    }

    /**
     * Detects FLAG_SECURE protected screens rendered as solid black frames by MediaProjection.
     * Samples a coarse 8x8 grid to remain near-zero cost on low-end ARM devices.
     */
    fun isAllBlackSecureBitmap(bitmap: Bitmap): Boolean {
        if (bitmap.isRecycled || bitmap.width <= 0 || bitmap.height <= 0) return true
        val stepX = (bitmap.width / 8).coerceAtLeast(1)
        val stepY = (bitmap.height / 8).coerceAtLeast(1)
        var nonBlackPixels = 0
        var totalSamples = 0
        var y = stepY / 2
        while (y < bitmap.height) {
            var x = stepX / 2
            while (x < bitmap.width) {
                val pixel = bitmap.getPixel(x, y)
                val r = Color.red(pixel)
                val g = Color.green(pixel)
                val b = Color.blue(pixel)
                if (r > 12 || g > 12 || b > 12) {
                    nonBlackPixels++
                }
                totalSamples++
                x += stepX
            }
            y += stepY
        }
        return totalSamples > 0 && nonBlackPixels == 0
    }
}
