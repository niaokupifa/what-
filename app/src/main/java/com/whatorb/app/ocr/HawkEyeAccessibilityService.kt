package com.whatorb.app.ocr

import android.accessibilityservice.AccessibilityService
import android.graphics.Bitmap
import android.graphics.Rect
import android.os.Build
import android.view.Display
import android.view.accessibility.AccessibilityEvent
import androidx.annotation.RequiresApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.Executors
import kotlin.coroutines.resume

/**
 * Lightweight AccessibilityService used exclusively for zero-prompt, permanent screen capture
 * on Android 11+ (API 30+) via [AccessibilityService.takeScreenshot].
 * Once enabled by the user once in system settings, drag-box OCR never shows a permission dialog again.
 */
class HawkEyeAccessibilityService : AccessibilityService() {

    private val captureExecutor by lazy { Executors.newSingleThreadExecutor() }

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // Intentionally no-op: we never monitor user typing or read app content passively.
    }

    override fun onInterrupt() {}

    override fun onDestroy() {
        if (instance === this) {
            instance = null
        }
        try {
            captureExecutor.shutdownNow()
        } catch (_: Exception) {
        }
        super.onDestroy()
    }

    @RequiresApi(Build.VERSION_CODES.R)
    suspend fun captureRegion(region: Rect): Bitmap? = withContext(Dispatchers.IO) {
        val fullBitmap = withTimeoutOrNull(2500L) {
            suspendCancellableCoroutine<Bitmap?> { cont ->
                try {
                    takeScreenshot(
                        Display.DEFAULT_DISPLAY,
                        captureExecutor,
                        object : TakeScreenshotCallback {
                            override fun onSuccess(screenshot: ScreenshotResult) {
                                val hwBuffer = screenshot.hardwareBuffer
                                val colorSpace = screenshot.colorSpace
                                try {
                                    val hwBmp = Bitmap.wrapHardwareBuffer(hwBuffer, colorSpace)
                                    val softBmp = hwBmp?.copy(Bitmap.Config.ARGB_8888, false)
                                    hwBmp?.recycle()
                                    if (cont.isActive) cont.resume(softBmp)
                                } catch (_: Exception) {
                                    if (cont.isActive) cont.resume(null)
                                } finally {
                                    hwBuffer.close()
                                }
                            }

                            override fun onFailure(errorCode: Int) {
                                if (cont.isActive) cont.resume(null)
                            }
                        }
                    )
                } catch (_: Exception) {
                    if (cont.isActive) cont.resume(null)
                }
            }
        } ?: return@withContext null

        try {
            val pad = 8
            val left = (region.left - pad).coerceIn(0, fullBitmap.width - 1)
            val top = (region.top - pad).coerceIn(0, fullBitmap.height - 1)
            val right = (region.right + pad).coerceIn(left + 1, fullBitmap.width)
            val bottom = (region.bottom + pad).coerceIn(top + 1, fullBitmap.height)
            Bitmap.createBitmap(fullBitmap, left, top, right - left, bottom - top)
        } catch (_: Exception) {
            null
        } finally {
            fullBitmap.recycle()
        }
    }

    companion object {
        @Volatile
        private var instance: HawkEyeAccessibilityService? = null

        fun isAvailable(): Boolean =
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && instance != null

        suspend fun captureRegionIfAvailable(region: Rect): Bitmap? {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return null
            val svc = instance ?: return null
            return svc.captureRegion(region)
        }
    }
}
