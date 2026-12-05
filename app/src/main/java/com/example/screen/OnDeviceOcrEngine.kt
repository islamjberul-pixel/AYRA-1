package com.example.screen

import android.graphics.Bitmap
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

sealed interface OcrReadResult {
    data class Success(val orderedLines: List<String>, val redactedCount: Int) : OcrReadResult
    data class Failed(val reason: String) : OcrReadResult
}

/**
 * 100% On-device ML Kit OCR engine. No screen images ever leave the device.
 */
class OnDeviceOcrEngine {

    private val recognizer by lazy {
        TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
    }

    suspend fun extractOrderedLines(bitmap: Bitmap): OcrReadResult {
        if (bitmap.isRecycled) {
            return OcrReadResult.Failed("স্ক্রিন ইমেজ প্রসেস করা যায়নি।")
        }
        return suspendCancellableCoroutine { cont ->
            val inputImage = InputImage.fromBitmap(bitmap, 0)
            recognizer.process(inputImage)
                .addOnSuccessListener { visionText ->
                    val rawLines = visionText.textBlocks
                        .flatMap { it.lines }
                        .sortedWith(
                            compareBy<com.google.mlkit.vision.text.Text.Line> {
                                (it.boundingBox?.top ?: 0) / 20
                            }.thenBy { it.boundingBox?.left ?: 0 }
                        )
                        .map { it.text.trim() }
                        .filter { it.isNotBlank() }

                    val (safeLines, redacted) = SecureScreenGuard.filterSafeLines(rawLines)
                    if (cont.isActive) {
                        cont.resume(OcrReadResult.Success(safeLines.distinct(), redacted))
                    }
                }
                .addOnFailureListener { err ->
                    if (cont.isActive) {
                        cont.resume(OcrReadResult.Failed("অন-ডিভাইস OCR ব্যর্থ: ${err.localizedMessage ?: "ত্রুটি"}"))
                    }
                }
        }
    }

    fun close() {
        runCatching { recognizer.close() }
    }
}
