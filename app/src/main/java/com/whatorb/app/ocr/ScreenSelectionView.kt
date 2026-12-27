package com.whatorb.app.ocr

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Full-screen translucent HawkEye OCR overlay with 2-step confirmation:
 * 1) Drag to draw initial selection box.
 * 2) Adjust freely: drag inside to push/move the box, or drag any of the 4 corners / 4 edges
 *    to resize precisely, or drag outside to draw a fresh box.
 * 3) Tap the floating Aurora Glass action bar to Confirm OCR, Redraw, or Cancel.
 */
class ScreenSelectionView(
    context: Context,
    private val onRegionSelected: (Rect) -> Unit,
    private val onCancelled: () -> Unit
) : View(context) {

    private enum class Mode {
        IDLE,
        DRAWING,
        ADJUSTING
    }

    private enum class BarAction {
        NONE,
        CANCEL,
        REDRAW,
        CONFIRM
    }

    private val density = resources.displayMetrics.density

    private val scrimPaint = Paint().apply {
        color = Color.parseColor("#7A060B18")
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
    private val activeBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#7DD3FC")
        style = Paint.Style.STROKE
        strokeWidth = 2.8f * density
    }
    private val guideGridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#4438BDF8")
        style = Paint.Style.STROKE
        strokeWidth = 0.9f * density
    }
    private val cornerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#A78BFA")
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeWidth = 4.2f * density
    }
    private val handleFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#F8FAFC")
        style = Paint.Style.FILL
    }
    private val handleStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#38BDF8")
        style = Paint.Style.STROKE
        strokeWidth = 2.4f * density
    }
    private val activeHandleFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#38BDF8")
        style = Paint.Style.FILL
    }
    private val edgeGripPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#E0F2FE")
        style = Paint.Style.FILL
    }
    private val activeEdgeGripPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#38BDF8")
        style = Paint.Style.FILL
    }
    private val bannerBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#EB0F172A")
        style = Paint.Style.FILL
    }
    private val bannerStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#8838BDF8")
        style = Paint.Style.STROKE
        strokeWidth = 1.2f * density
    }
    private val barBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#F20D1528")
        style = Paint.Style.FILL
    }
    private val barPressedPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#33FFFFFF")
        style = Paint.Style.FILL
    }
    private val confirmFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textSize = 13f * density
        textAlign = Paint.Align.CENTER
    }
    private val cancelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#FCA5A5")
        textSize = 13f * density
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    }
    private val redrawPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#CBD5E1")
        textSize = 13f * density
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    }
    private val confirmTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textSize = 13.2f * density
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    }

    private var mode = Mode.IDLE
    private var startX = 0f
    private var startY = 0f
    private var curX = 0f
    private var curY = 0f

    private var adjustedBox: SelectionBoxGeometry.BoxF? = null
    private var activeHandle = SelectionBoxGeometry.DragHandle.NONE
    private var lastTouchX = 0f
    private var lastTouchY = 0f
    private var pressedBarAction = BarAction.NONE

    private val selectionRectF = RectF()
    private val bannerRectF = RectF()
    private val idleCancelRectF = RectF()
    private val barRectF = RectF()
    private val barCancelRectF = RectF()
    private val barRedrawRectF = RectF()
    private val barConfirmRectF = RectF()
    private var lastGradientLeft = Float.NaN
    private var lastGradientRight = Float.NaN
    private var safeTopInsetPx = 0f
    private var safeBottomInsetPx = 0f
    private val screenLoc = IntArray(2)

    init {
        setLayerType(LAYER_TYPE_HARDWARE, null)
    }

    override fun onApplyWindowInsets(insets: android.view.WindowInsets): android.view.WindowInsets {
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R) {
            val sys = insets.getInsets(
                android.view.WindowInsets.Type.statusBars() or
                    android.view.WindowInsets.Type.displayCutout()
            )
            val nav = insets.getInsets(android.view.WindowInsets.Type.navigationBars())
            safeTopInsetPx = sys.top.toFloat()
            safeBottomInsetPx = nav.bottom.toFloat()
            invalidate()
        }
        return super.onApplyWindowInsets(insets)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()

        // Dimmed full-screen scrim
        canvas.drawRect(0f, 0f, w, h, scrimPaint)

        // Top floating instruction pill (respects status bar & display cutout on phones & tablets)
        val topY = max(36f * density, safeTopInsetPx + 14f * density)
        val pillW = min(w - 28f * density, 360f * density)
        val pillH = 42f * density
        bannerRectF.set((w - pillW) / 2f, topY, (w + pillW) / 2f, topY + pillH)
        canvas.drawRoundRect(bannerRectF, 21f * density, 21f * density, bannerBgPaint)
        canvas.drawRoundRect(bannerRectF, 21f * density, 21f * density, bannerStrokePaint)

        val label = when (mode) {
            Mode.IDLE -> "手指拖动框选要查的英文单词或短语"
            Mode.DRAWING -> "松手后可继续推动位置、拉边角改大小"
            Mode.ADJUSTING -> "拖框内可平移 · 拖边角可改大小 · 点确认识词"
        }
        val textOffsetY = -(textPaint.descent() + textPaint.ascent()) * 0.5f
        canvas.drawText(label, bannerRectF.centerX(), bannerRectF.centerY() + textOffsetY, textPaint)

        // Bottom cancel pill shown while idle/drawing (respects nav bar / tablet taskbar)
        if (mode != Mode.ADJUSTING) {
            val cancelW = 112f * density
            val cancelH = 40f * density
            val cancelBottom = h - max(46f * density, safeBottomInsetPx + 24f * density)
            idleCancelRectF.set(
                (w - cancelW) / 2f,
                cancelBottom - cancelH,
                (w + cancelW) / 2f,
                cancelBottom
            )
            canvas.drawRoundRect(idleCancelRectF, 20f * density, 20f * density, bannerBgPaint)
            canvas.drawRoundRect(idleCancelRectF, 20f * density, 20f * density, bannerStrokePaint)
            val cancelOffsetY = -(cancelPaint.descent() + cancelPaint.ascent()) * 0.5f
            canvas.drawText(
                "取消识屏",
                idleCancelRectF.centerX(),
                idleCancelRectF.centerY() + cancelOffsetY,
                cancelPaint
            )
        } else {
            idleCancelRectF.setEmpty()
        }

        when (mode) {
            Mode.DRAWING -> {
                val l = min(startX, curX)
                val t = min(startY, curY)
                val r = max(startX, curX)
                val b = max(startY, curY)
                if (r - l < 8f || b - t < 8f) return
                drawSelectionFrame(canvas, l, t, r, b, showHandles = false)
            }
            Mode.ADJUSTING -> {
                val box = adjustedBox ?: return
                drawSelectionFrame(canvas, box.left, box.top, box.right, box.bottom, showHandles = true)
                drawConfirmationBar(canvas, box, w, h)
            }
            Mode.IDLE -> return
        }
    }

    private fun drawSelectionFrame(
        canvas: Canvas,
        left: Float,
        top: Float,
        right: Float,
        bottom: Float,
        showHandles: Boolean
    ) {
        val boxW = right - left
        val boxH = bottom - top
        selectionRectF.set(left, top, right, bottom)
        val r = 10f * density

        // Punch crystal-clear cutout through scrim so target text remains razor-sharp
        canvas.drawRoundRect(selectionRectF, r, r, clearPaint)

        // Subtle alignment rule-of-thirds grid only while actively dragging/resizing
        if (showHandles && activeHandle != SelectionBoxGeometry.DragHandle.NONE) {
            val thirdW = boxW / 3f
            val thirdH = boxH / 3f
            canvas.drawLine(left + thirdW, top + r * 0.5f, left + thirdW, bottom - r * 0.5f, guideGridPaint)
            canvas.drawLine(left + thirdW * 2f, top + r * 0.5f, left + thirdW * 2f, bottom - r * 0.5f, guideGridPaint)
            canvas.drawLine(left + r * 0.5f, top + thirdH, right - r * 0.5f, top + thirdH, guideGridPaint)
            canvas.drawLine(left + r * 0.5f, top + thirdH * 2f, right - r * 0.5f, top + thirdH * 2f, guideGridPaint)
        }

        val bPaint = if (activeHandle != SelectionBoxGeometry.DragHandle.NONE) activeBorderPaint else borderPaint
        canvas.drawRoundRect(selectionRectF, r, r, bPaint)

        // Glowing corner L-brackets
        val cornerLen = min(18f * density, min(boxW, boxH) * 0.34f)
        canvas.drawLine(left, top + cornerLen, left, top, cornerPaint)
        canvas.drawLine(left, top, left + cornerLen, top, cornerPaint)
        canvas.drawLine(right - cornerLen, top, right, top, cornerPaint)
        canvas.drawLine(right, top, right, top + cornerLen, cornerPaint)
        canvas.drawLine(left, bottom - cornerLen, left, bottom, cornerPaint)
        canvas.drawLine(left, bottom, left + cornerLen, bottom, cornerPaint)
        canvas.drawLine(right - cornerLen, bottom, right, bottom, cornerPaint)
        canvas.drawLine(right, bottom - cornerLen, right, bottom, cornerPaint)

        if (!showHandles) return

        // 4 circular corner drag nodes
        drawCornerNode(canvas, left, top, activeHandle == SelectionBoxGeometry.DragHandle.TOP_LEFT)
        drawCornerNode(canvas, right, top, activeHandle == SelectionBoxGeometry.DragHandle.TOP_RIGHT)
        drawCornerNode(canvas, left, bottom, activeHandle == SelectionBoxGeometry.DragHandle.BOTTOM_LEFT)
        drawCornerNode(canvas, right, bottom, activeHandle == SelectionBoxGeometry.DragHandle.BOTTOM_RIGHT)

        // 4 edge midpoint pill grips (shown whenever that edge has room)
        val gripHalfLong = 12f * density
        val gripHalfShort = 2.4f * density
        if (boxW >= 64f * density) {
            val cx = (left + right) * 0.5f
            drawEdgeGrip(
                canvas,
                cx - gripHalfLong, top - gripHalfShort, cx + gripHalfLong, top + gripHalfShort,
                activeHandle == SelectionBoxGeometry.DragHandle.TOP
            )
            drawEdgeGrip(
                canvas,
                cx - gripHalfLong, bottom - gripHalfShort, cx + gripHalfLong, bottom + gripHalfShort,
                activeHandle == SelectionBoxGeometry.DragHandle.BOTTOM
            )
        }
        if (boxH >= 48f * density) {
            val cy = (top + bottom) * 0.5f
            drawEdgeGrip(
                canvas,
                left - gripHalfShort, cy - gripHalfLong, left + gripHalfShort, cy + gripHalfLong,
                activeHandle == SelectionBoxGeometry.DragHandle.LEFT
            )
            drawEdgeGrip(
                canvas,
                right - gripHalfShort, cy - gripHalfLong, right + gripHalfShort, cy + gripHalfLong,
                activeHandle == SelectionBoxGeometry.DragHandle.RIGHT
            )
        }
    }

    private fun drawCornerNode(canvas: Canvas, x: Float, y: Float, isActive: Boolean) {
        val radius = (if (isActive) 8.2f else 6.2f) * density
        canvas.drawCircle(x, y, radius, if (isActive) activeHandleFillPaint else handleFillPaint)
        canvas.drawCircle(x, y, radius, handleStrokePaint)
    }

    private fun drawEdgeGrip(
        canvas: Canvas,
        l: Float,
        t: Float,
        r: Float,
        b: Float,
        isActive: Boolean
    ) {
        val rad = 3f * density
        canvas.drawRoundRect(l, t, r, b, rad, rad, if (isActive) activeEdgeGripPaint else edgeGripPaint)
    }

    private fun drawConfirmationBar(
        canvas: Canvas,
        box: SelectionBoxGeometry.BoxF,
        screenW: Float,
        screenH: Float
    ) {
        val barW = min(screenW - 28f * density, 296f * density)
        val barH = 48f * density
        val placed = SelectionBoxGeometry.computeActionBarBounds(
            box = box,
            barW = barW,
            barH = barH,
            marginPx = 14f * density,
            gapPx = 26f * density,
            topSafePx = max(96f * density, safeTopInsetPx + 66f * density),
            bottomSafePx = max(36f * density, safeBottomInsetPx + 18f * density),
            screenW = screenW,
            screenH = screenH
        )
        barRectF.set(placed.left, placed.top, placed.right, placed.bottom)

        val barRad = barH * 0.5f
        canvas.drawRoundRect(barRectF, barRad, barRad, barBgPaint)
        canvas.drawRoundRect(barRectF, barRad, barRad, bannerStrokePaint)

        val pad = 5f * density
        val innerH = barH - pad * 2f
        val innerRad = innerH * 0.5f
        val cancelW = barW * 0.27f
        val redrawW = barW * 0.27f

        barCancelRectF.set(barRectF.left + pad, barRectF.top + pad, barRectF.left + cancelW, barRectF.bottom - pad)
        barRedrawRectF.set(barCancelRectF.right + 2f * density, barRectF.top + pad, barCancelRectF.right + redrawW, barRectF.bottom - pad)
        barConfirmRectF.set(barRedrawRectF.right + 4f * density, barRectF.top + pad, barRectF.right - pad, barRectF.bottom - pad)

        if (pressedBarAction == BarAction.CANCEL) {
            canvas.drawRoundRect(barCancelRectF, innerRad, innerRad, barPressedPaint)
        } else if (pressedBarAction == BarAction.REDRAW) {
            canvas.drawRoundRect(barRedrawRectF, innerRad, innerRad, barPressedPaint)
        }

        if (lastGradientLeft != barConfirmRectF.left || lastGradientRight != barConfirmRectF.right) {
            confirmFillPaint.shader = LinearGradient(
                barConfirmRectF.left,
                barConfirmRectF.top,
                barConfirmRectF.right,
                barConfirmRectF.bottom,
                Color.parseColor("#0EA5E9"),
                Color.parseColor("#8B5CF6"),
                Shader.TileMode.CLAMP
            )
            lastGradientLeft = barConfirmRectF.left
            lastGradientRight = barConfirmRectF.right
        }
        confirmFillPaint.alpha = if (pressedBarAction == BarAction.CONFIRM) 210 else 255
        canvas.drawRoundRect(barConfirmRectF, innerRad, innerRad, confirmFillPaint)

        val cancelTextY = barCancelRectF.centerY() - (cancelPaint.descent() + cancelPaint.ascent()) * 0.5f
        val redrawTextY = barRedrawRectF.centerY() - (redrawPaint.descent() + redrawPaint.ascent()) * 0.5f
        val confirmTextY = barConfirmRectF.centerY() - (confirmTextPaint.descent() + confirmTextPaint.ascent()) * 0.5f

        canvas.drawText("✕ 取消", barCancelRectF.centerX(), cancelTextY, cancelPaint)
        canvas.drawText("↺ 重框", barRedrawRectF.centerX(), redrawTextY, redrawPaint)
        canvas.drawText("✓ 确认识词", barConfirmRectF.centerX(), confirmTextY, confirmTextPaint)
    }

    override fun performClick(): Boolean = super.performClick()

    override fun onTouchEvent(event: MotionEvent): Boolean {
        val x = event.x
        val y = event.y
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                if (mode == Mode.ADJUSTING) {
                    // 1. Check floating confirmation bar buttons first
                    val hitAction = hitBarAction(x, y)
                    if (hitAction != BarAction.NONE) {
                        pressedBarAction = hitAction
                        invalidate()
                        return true
                    }

                    // 2. Check corner / edge / interior move handles on current box
                    val box = adjustedBox
                    if (box != null) {
                        val handle = SelectionBoxGeometry.hitTest(
                            x = x,
                            y = y,
                            box = box,
                            cornerRadiusPx = 26f * density,
                            edgeHalfThicknessPx = 20f * density
                        )
                        if (handle != SelectionBoxGeometry.DragHandle.NONE) {
                            activeHandle = handle
                            lastTouchX = x
                            lastTouchY = y
                            performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                            invalidate()
                            return true
                        }
                    }

                    // 3. Touch outside box & bar: seamlessly start drawing a fresh box
                    adjustedBox = null
                    activeHandle = SelectionBoxGeometry.DragHandle.NONE
                    startX = x
                    startY = y
                    curX = x
                    curY = y
                    mode = Mode.DRAWING
                    invalidate()
                    return true
                }

                // IDLE state
                if (idleCancelRectF.contains(x, y)) {
                    onCancelled()
                    return true
                }
                startX = x
                startY = y
                curX = x
                curY = y
                mode = Mode.DRAWING
                invalidate()
                return true
            }

            MotionEvent.ACTION_MOVE -> {
                if (pressedBarAction != BarAction.NONE) {
                    if (hitBarAction(x, y) != pressedBarAction) {
                        pressedBarAction = BarAction.NONE
                        invalidate()
                    }
                    return true
                }

                if (mode == Mode.ADJUSTING && activeHandle != SelectionBoxGeometry.DragHandle.NONE) {
                    val box = adjustedBox ?: return true
                    val dx = x - lastTouchX
                    val dy = y - lastTouchY
                    lastTouchX = x
                    lastTouchY = y
                    adjustedBox = SelectionBoxGeometry.applyDrag(
                        box = box,
                        handle = activeHandle,
                        dx = dx,
                        dy = dy,
                        boundsW = width.toFloat(),
                        boundsH = height.toFloat(),
                        minW = 36f * density,
                        minH = 24f * density
                    )
                    invalidate()
                    return true
                }

                if (mode == Mode.DRAWING) {
                    curX = x
                    curY = y
                    invalidate()
                }
                return true
            }

            MotionEvent.ACTION_UP -> {
                if (pressedBarAction != BarAction.NONE) {
                    val action = pressedBarAction
                    pressedBarAction = BarAction.NONE
                    if (hitBarAction(x, y) == action) {
                        performClick()
                        when (action) {
                            BarAction.CANCEL -> {
                                onCancelled()
                            }
                            BarAction.REDRAW -> {
                                performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                                adjustedBox = null
                                activeHandle = SelectionBoxGeometry.DragHandle.NONE
                                mode = Mode.IDLE
                                invalidate()
                            }
                            BarAction.CONFIRM -> {
                                val finalBox = adjustedBox
                                if (finalBox != null) {
                                    performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK)
                                    // Convert view-local coordinates to absolute physical screen coordinates
                                    getLocationOnScreen(screenLoc)
                                    val ox = screenLoc[0]
                                    val oy = screenLoc[1]
                                    val rect = Rect(
                                        ox + finalBox.left.toInt(),
                                        oy + finalBox.top.toInt(),
                                        ox + finalBox.right.toInt(),
                                        oy + finalBox.bottom.toInt()
                                    )
                                    onRegionSelected(rect)
                                }
                            }
                            BarAction.NONE -> Unit
                        }
                    } else {
                        invalidate()
                    }
                    return true
                }

                if (mode == Mode.ADJUSTING && activeHandle != SelectionBoxGeometry.DragHandle.NONE) {
                    activeHandle = SelectionBoxGeometry.DragHandle.NONE
                    invalidate()
                    return true
                }

                if (mode == Mode.DRAWING) {
                    val dx = abs(curX - startX)
                    val dy = abs(curY - startY)
                    val minDrawW = 18f * density
                    val minDrawH = 12f * density
                    if (dx >= minDrawW && dy >= minDrawH) {
                        val wF = width.toFloat()
                        val hF = height.toFloat()
                        var l = min(startX, curX).coerceIn(0f, wF)
                        var t = min(startY, curY).coerceIn(0f, hF)
                        var r = max(startX, curX).coerceIn(0f, wF)
                        var b = max(startY, curY).coerceIn(0f, hF)
                        // Auto-expand tiny quick single-word drags to an easily adjustable minimum size
                        val minBoxW = 36f * density
                        val minBoxH = 24f * density
                        if (r - l < minBoxW) {
                            val padX = (minBoxW - (r - l)) * 0.5f
                            l = (l - padX).coerceAtLeast(0f)
                            r = (l + minBoxW).coerceAtMost(wF)
                            l = (r - minBoxW).coerceAtLeast(0f)
                        }
                        if (b - t < minBoxH) {
                            val padY = (minBoxH - (b - t)) * 0.5f
                            t = (t - padY).coerceAtLeast(0f)
                            b = (t + minBoxH).coerceAtMost(hF)
                            t = (b - minBoxH).coerceAtLeast(0f)
                        }
                        adjustedBox = SelectionBoxGeometry.BoxF(l, t, r, b)
                        mode = Mode.ADJUSTING
                        performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                    } else {
                        adjustedBox = null
                        mode = Mode.IDLE
                    }
                    invalidate()
                }
                return true
            }

            MotionEvent.ACTION_CANCEL -> {
                // Keep the adjusted box intact instead of dismissing on accidental palm/edge cancel
                pressedBarAction = BarAction.NONE
                activeHandle = SelectionBoxGeometry.DragHandle.NONE
                if (mode == Mode.DRAWING) {
                    mode = if (adjustedBox != null) Mode.ADJUSTING else Mode.IDLE
                }
                invalidate()
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    private fun hitBarAction(x: Float, y: Float): BarAction = when {
        barConfirmRectF.contains(x, y) -> BarAction.CONFIRM
        barRedrawRectF.contains(x, y) -> BarAction.REDRAW
        barCancelRectF.contains(x, y) -> BarAction.CANCEL
        else -> BarAction.NONE
    }
}
