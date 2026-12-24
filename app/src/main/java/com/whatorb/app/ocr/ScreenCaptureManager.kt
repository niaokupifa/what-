package com.whatorb.app.ocr

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.graphics.Rect
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Handler
import android.os.Looper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume

/**
 * Manages MediaProjection screen capture safely across Android 8–15 (including Android 14+ callback requirement).
 */
class ScreenCaptureManager(private val context: Context) {

    private var mediaProjection: MediaProjection? = null
    private val mainHandler = Handler(Looper.getMainLooper())

    val isReady: Boolean
        get() = mediaProjection != null

    fun setProjectionToken(resultCode: Int, data: Intent): Boolean {
        release()
        val mgr = context.getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        val projection = mgr.getMediaProjection(resultCode, data) ?: return false
        projection.registerCallback(object : MediaProjection.Callback() {
            override fun onStop() {
                mediaProjection = null
            }
        }, mainHandler)
        mediaProjection = projection
        return true
    }

    suspend fun captureRegion(
        region: Rect,
        screenWidth: Int,
        screenHeight: Int,
        densityDpi: Int
    ): Bitmap? = withContext(Dispatchers.IO) {
        val projection = mediaProjection ?: return@withContext null
        val imageReader = ImageReader.newInstance(screenWidth, screenHeight, PixelFormat.RGBA_8888, 2)
        var virtualDisplay: VirtualDisplay? = null

        try {
            val fullBitmap = withTimeoutOrNull(2500L) {
                suspendCancellableCoroutine<Bitmap?> { cont ->
                    imageReader.setOnImageAvailableListener({ reader ->
                        val image = try {
                            reader.acquireLatestImage()
                        } catch (_: Exception) {
                            null
                        } ?: return@setOnImageAvailableListener

                        try {
                            val plane = image.planes[0]
                            val buffer = plane.buffer
                            val pixelStride = plane.pixelStride
                            val rowStride = plane.rowStride
                            val rowPadding = rowStride - pixelStride * screenWidth

                            val rawBmp = Bitmap.createBitmap(
                                screenWidth + rowPadding / pixelStride,
                                screenHeight,
                                Bitmap.Config.ARGB_8888
                            )
                            rawBmp.copyPixelsFromBuffer(buffer)
                            val cleanFull = Bitmap.createBitmap(rawBmp, 0, 0, screenWidth, screenHeight)
                            rawBmp.recycle()

                            reader.setOnImageAvailableListener(null, null)
                            if (cont.isActive) cont.resume(cleanFull)
                        } catch (_: Exception) {
                            if (cont.isActive) cont.resume(null)
                        } finally {
                            image.close()
                        }
                    }, mainHandler)

                    virtualDisplay = projection.createVirtualDisplay(
                        "WhatOrbOcrCapture",
                        screenWidth,
                        screenHeight,
                        densityDpi,
                        DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                        imageReader.surface,
                        null,
                        mainHandler
                    )
                }
            } ?: return@withContext null

            val pad = 8
            val left = (region.left - pad).coerceIn(0, fullBitmap.width - 1)
            val top = (region.top - pad).coerceIn(0, fullBitmap.height - 1)
            val right = (region.right + pad).coerceIn(left + 1, fullBitmap.width)
            val bottom = (region.bottom + pad).coerceIn(top + 1, fullBitmap.height)

            val cropped = Bitmap.createBitmap(fullBitmap, left, top, right - left, bottom - top)
            fullBitmap.recycle()
            cropped
        } catch (_: SecurityException) {
            // Android 14+ single-use token expired; force fresh permission next time
            release()
            null
        } catch (_: Exception) {
            null
        } finally {
            try {
                virtualDisplay?.release()
            } catch (_: Exception) {
            }
            try {
                imageReader.close()
            } catch (_: Exception) {
            }
        }
    }

    fun release() {
        try {
            mediaProjection?.stop()
        } catch (_: Exception) {
        }
        mediaProjection = null
    }
}
