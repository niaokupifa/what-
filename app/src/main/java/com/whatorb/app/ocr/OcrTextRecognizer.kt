package com.whatorb.app.ocr

import android.graphics.Bitmap
import android.graphics.Rect
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

/**
 * Offline on-device Latin OCR engine powered by bundled ML Kit Text Recognition.
 * Works completely offline without Google Play Services.
 */
class OcrTextRecognizer {

    private val recognizer = lazy {
        TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
    }

    // ML Kit may still be reading the bitmap when the coroutine is cancelled.
    // Transfer ownership to the recognition task until it actually completes.
    suspend fun recognizeAndRecycle(bitmap: Bitmap): String = suspendCancellableCoroutine { cont ->
        try {
            val input = InputImage.fromBitmap(bitmap, 0)
            recognizer.value.process(input).addOnCompleteListener { task ->
                bitmap.recycle()
                if (cont.isActive) {
                    cont.resume(if (task.isSuccessful) cleanOcrText(task.result.text) else "")
                }
            }
        } catch (_: Exception) {
            bitmap.recycle()
            if (cont.isActive) cont.resume("")
        }
    }

    fun close() {
        if (recognizer.isInitialized()) recognizer.value.close()
    }

    companion object {
        internal fun cleanOcrText(raw: String): String {
            if (raw.isBlank()) return ""
            // Join line-break hyphenated words (e.g., "ephem-\neral" -> "ephemeral")
            val dehyphenated = raw.replace(Regex("([A-Za-z])-\\s*\\n\\s*([A-Za-z])"), "$1$2")
            return dehyphenated
                .replace('\u2018', '\'')
                .replace('\u2019', '\'')
                .replace('\u201C', '"')
                .replace('\u201D', '"')
                .replace(Regex("\\s+"), " ")
                .trim()
        }
    }
}

/** Takes ownership of the image. A full-frame crop can return the original bitmap. */
internal fun cropSelection(source: Bitmap, region: Rect, width: Int = source.width): Bitmap {
    var crop: Bitmap? = null
    try {
        val pad = 8
        val left = (region.left - pad).coerceIn(0, width - 1)
        val top = (region.top - pad).coerceIn(0, source.height - 1)
        val right = (region.right + pad).coerceIn(left + 1, width)
        val bottom = (region.bottom + pad).coerceIn(top + 1, source.height)
        crop = Bitmap.createBitmap(source, left, top, right - left, bottom - top)
        return crop
    } finally {
        if (crop !== source) source.recycle()
    }
}
