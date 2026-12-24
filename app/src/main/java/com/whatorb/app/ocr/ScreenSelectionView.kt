package com.whatorb.app.ocr

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Rect
import android.graphics.RectF
import android.view.MotionEvent
import android.view.View
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Full-screen translucent drag-to-select overlay summoned by long-pressing the orb and sliding right.
 * Draws a crystal-clear luminous cutout frame around the user's selected region and fires [onRegionSelected].
 */
class ScreenSelectionView(
    context: Context,
    private val onRegionSelected: (Rect) -> Unit,
    private val onCancelled: () -> Unit
) : View(context) {

    private val density = resources.displayMetrics.density

    private val scrimPaint = Paint().apply {
        color = Color.parseColor("#73060B18")
        style = Paint.Style.FILL
    }
    private val clearPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        xfermode = PorterDuffXfermode(PorterDuff.Mode.CLEAR)
    }
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#38BDF8")
        style = Paint.Style.STROKE
        strokeWidth = 2.2f * density
    }
    private val cornerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#A78BFA")
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeWidth = 4.2f * density
    }
    private val bannerBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#E6111827")
        style = Paint.Style.FILL
    }
    private val bannerStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#8838BDF8")
        style = Paint.Style.STROKE
        strokeWidth = 1.2f * density
    }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textSize = 13.5f * density
        textAlign = Paint.Align.CENTER
    }
    private val cancelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#F87171")
        textSize = 13f * density
        textAlign = Paint.Align.CENTER
    }

    private var startX = 0f
    private var startY = 0f
    private var curX = 0f
    private var curY = 0f
    private var isDraggingBox = false

    private val selectionRectF = RectF()
    private val bannerRectF = RectF()
    private val cancelRectF = RectF()

    init {
        setLayerType(LAYER_TYPE_HARDWARE, null)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()

        // Dimmed full-screen scrim
        canvas.drawRect(0f, 0f, w, h, scrimPaint)

        // Draw top floating instruction pill + cancel button
        val topY = 48f * density
        val pillW = min(w - 32f * density, 320f * density)
        val pillH = 42f * density
        bannerRectF.set((w - pillW) / 2f, topY, (w + pillW) / 2f, topY + pillH)
        canvas.drawRoundRect(bannerRectF, 21f * density, 21f * density, bannerBgPaint)
        canvas.drawRoundRect(bannerRectF, 21f * density, 21f * density, bannerStrokePaint)

        val label = if (isDraggingBox) "松手立即识别框内英文并出释义" else "手指拖动框选要查的英文单词或句子"
        canvas.drawText(label, bannerRectF.centerX(), bannerRectF.centerY() + 5f * density, textPaint)

        // Bottom cancel pill
        val cancelW = 104f * density
        val cancelH = 38f * density
        cancelRectF.set((w - cancelW) / 2f, h - 86f * density, (w + cancelW) / 2f, h - 86f * density + cancelH)
        canvas.drawRoundRect(cancelRectF, 19f * density, 19f * density, bannerBgPaint)
        canvas.drawRoundRect(cancelRectF, 19f * density, 19f * density, bannerStrokePaint)
        canvas.drawText("取消识屏", cancelRectF.centerX(), cancelRectF.centerY() + 5f * density, cancelPaint)

        if (!isDraggingBox) return

        val left = min(startX, curX)
        val top = min(startY, curY)
        val right = max(startX, curX)
        val bottom = max(startY, curY)
        if (right - left < 8f || bottom - top < 8f) return

        selectionRectF.set(left, top, right, bottom)
        val r = 10f * density

        // Punch crystal-clear window through scrim so target text stays sharp
        canvas.drawRoundRect(selectionRectF, r, r, clearPaint)
        canvas.drawRoundRect(selectionRectF, r, r, borderPaint)

        // Glowing corner L-brackets
        val cornerLen = min(18f * density, min(selectionRectF.width(), selectionRectF.height()) * 0.35f)
        // Top-left
        canvas.drawLine(left, top + cornerLen, left, top, cornerPaint)
        canvas.drawLine(left, top, left + cornerLen, top, cornerPaint)
        // Top-right
        canvas.drawLine(right - cornerLen, top, right, top, cornerPaint)
        canvas.drawLine(right, top, right, top + cornerLen, cornerPaint)
        // Bottom-left
        canvas.drawLine(left, bottom - cornerLen, left, bottom, cornerPaint)
        canvas.drawLine(left, bottom, left + cornerLen, bottom, cornerPaint)
        // Bottom-right
        canvas.drawLine(right - cornerLen, bottom, right, bottom, cornerPaint)
        canvas.drawLine(right, bottom - cornerLen, right, bottom, cornerPaint)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                if (cancelRectF.contains(event.x, event.y)) {
                    onCancelled()
                    return true
                }
                startX = event.x
                startY = event.y
                curX = event.x
                curY = event.y
                isDraggingBox = true
                invalidate()
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                if (isDraggingBox) {
                    curX = event.x
                    curY = event.y
                    invalidate()
                }
                return true
            }
            MotionEvent.ACTION_UP -> {
                if (isDraggingBox) {
                    isDraggingBox = false
                    val dx = abs(curX - startX)
                    val dy = abs(curY - startY)
                    val minW = 22f * density
                    val minH = 14f * density
                    if (dx >= minW && dy >= minH) {
                        val rect = Rect(
                            min(startX, curX).toInt(),
                            min(startY, curY).toInt(),
                            max(startX, curX).toInt(),
                            max(startY, curY).toInt()
                        )
                        onRegionSelected(rect)
                    } else {
                        invalidate()
                    }
                }
                return true
            }
            MotionEvent.ACTION_CANCEL -> {
                isDraggingBox = false
                onCancelled()
                return true
            }
        }
        return super.onTouchEvent(event)
    }
}
