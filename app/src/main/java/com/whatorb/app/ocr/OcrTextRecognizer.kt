package com.whatorb.app.ocr

import android.graphics.Bitmap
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

    private val recognizer by lazy {
        TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
    }

    suspend fun recognize(bitmap: Bitmap): String = suspendCancellableCoroutine { cont ->
        val input = InputImage.fromBitmap(bitmap, 0)
        recognizer.process(input)
            .addOnSuccessListener { result ->
                if (cont.isActive) {
                    cont.resume(cleanOcrText(result.text))
                }
            }
            .addOnFailureListener {
                if (cont.isActive) {
                    cont.resume("")
                }
            }
    }

    fun close() {
        try {
            recognizer.close()
        } catch (_: Exception) {
        }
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
