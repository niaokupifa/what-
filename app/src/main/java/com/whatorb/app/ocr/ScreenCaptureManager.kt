package com.whatorb.app.ocr

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.graphics.Rect
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.Image
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Handler
import android.os.Looper
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/**
 * Manages MediaProjection screen capture with a PERSISTENT VirtualDisplay + ImageReader.
 * Keeping a single VirtualDisplay alive avoids Android 14/15's single-use MediaProjection
 * SecurityException so users are NOT prompted repeatedly during the same session.
 */
class ScreenCaptureManager(private val context: Context) {

    private var mediaProjection: MediaProjection? = null
    private var imageReader: ImageReader? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var captureWidth: Int = 0
    private var captureHeight: Int = 0
    private val mainHandler = Handler(Looper.getMainLooper())

    val isReady: Boolean
        get() = mediaProjection != null && virtualDisplay != null && imageReader != null

    fun setProjectionToken(
        resultCode: Int,
        data: Intent,
        screenWidth: Int,
        screenHeight: Int,
        densityDpi: Int
    ): Boolean {
        release()
        val mgr = context.getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        val projection = mgr.getMediaProjection(resultCode, data) ?: return false

        projection.registerCallback(object : MediaProjection.Callback() {
            override fun onStop() {
                if (mediaProjection === projection) release()
            }
        }, mainHandler)

        return try {
            val reader = ImageReader.newInstance(screenWidth, screenHeight, PixelFormat.RGBA_8888, 2)
            imageReader = reader
            val display = projection.createVirtualDisplay(
                "WhatOrbPersistentCapture",
                screenWidth,
                screenHeight,
                densityDpi,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                reader.surface,
                null,
                mainHandler
            )
            mediaProjection = projection
            virtualDisplay = display
            captureWidth = screenWidth
            captureHeight = screenHeight
            true
        } catch (_: Exception) {
            try {
                projection.stop()
            } catch (_: Exception) {
            }
            release()
            false
        }
    }

    suspend fun captureRegion(
        region: Rect,
        currentScreenW: Int = 0,
        currentScreenH: Int = 0,
        densityDpi: Int = 0
    ): Bitmap? = withContext(Dispatchers.IO) {
        if (currentScreenW > 0 && currentScreenH > 0 &&
            (captureWidth != currentScreenW || captureHeight != currentScreenH)
        ) {
            val vd = virtualDisplay
            if (vd != null) {
                try {
                    val newReader = ImageReader.newInstance(
                        currentScreenW,
                        currentScreenH,
                        PixelFormat.RGBA_8888,
                        2
                    )
                    val oldReader = imageReader
                    vd.resize(currentScreenW, currentScreenH, if (densityDpi > 0) densityDpi else 320)
                    vd.surface = newReader.surface
                    imageReader = newReader
                    captureWidth = currentScreenW
                    captureHeight = currentScreenH
                    try {
                        oldReader?.close()
                    } catch (_: Exception) {
                    }
                    delay(90L)
                } catch (_: Exception) {
                }
            }
        }

        val reader = imageReader ?: return@withContext null
        val w = captureWidth
        val h = captureHeight
        if (w <= 0 || h <= 0) return@withContext null

        try {
            // Drain any stale frame so we capture the clean post-overlay screen
            try {
                reader.acquireLatestImage()?.close()
            } catch (_: Exception) {
            }

            // Wait briefly for the next fresh compositor frame (up to ~1.2s)
            var image: Image? = null
            for (attempt in 0 until 24) {
                image = try {
                    reader.acquireLatestImage()
                } catch (_: Exception) {
                    null
                }
                if (image != null) break
                delay(50L)
            }

            val validImage = image ?: return@withContext null
            try {
                val plane = validImage.planes[0]
                // Clamp to the real display width, never to the padded row width.
                val padded = Bitmap.createBitmap(plane.rowStride / plane.pixelStride, h, Bitmap.Config.ARGB_8888)
                try {
                    padded.copyPixelsFromBuffer(plane.buffer)
                } catch (e: Exception) {
                    padded.recycle()
                    throw e
                }
                cropSelection(padded, region, w)
            } finally {
                validImage.close()
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: SecurityException) {
            release()
            null
        } catch (_: Exception) {
            null
        }
    }

    fun release() {
        try {
            virtualDisplay?.release()
        } catch (_: Exception) {
        }
        virtualDisplay = null

        try {
            imageReader?.close()
        } catch (_: Exception) {
        }
        imageReader = null

        val old = mediaProjection
        mediaProjection = null
        try {
            old?.stop()
        } catch (_: Exception) {
        }
    }
}
