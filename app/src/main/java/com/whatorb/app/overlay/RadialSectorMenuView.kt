package com.whatorb.app.overlay

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.view.View
import android.view.animation.LinearInterpolator
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

enum class RadialSector(
    val title: String,
    val iconText: String,
    val startAngleDeg: Float,
    val accentHex: String
) {
    RIGHT("框选识屏", "📷", -45f, "#38BDF8"),
    BOTTOM("打字查", "⌨️", 45f, "#8B5CF6"),
    LEFT("剪贴板", "📋", 135f, "#EC4899"),
    TOP("微复习", "🧠", 225f, "#34D399"),
    NONE("设置", "⚙️", 0f, "#94A3B8")
}

object RadialSectorCalculator {

    /**
     * Resolves pointer delta (dx, dy) from wheel center into one of the 4 diagonal-split sectors
     * or [RadialSector.NONE] when inside the center deadzone.
     */
    fun resolveSector(dx: Float, dy: Float, deadzonePx: Float): RadialSector {
        val dist = hypot(dx.toDouble(), dy.toDouble()).toFloat()
        if (dist < deadzonePx) return RadialSector.NONE

        var deg = Math.toDegrees(atan2(dy.toDouble(), dx.toDouble())).toFloat()
        if (deg < 0f) deg += 360f

        return when {
            deg >= 315f || deg < 45f -> RadialSector.RIGHT
            deg in 45f..135f -> RadialSector.BOTTOM
            deg in 135f..225f -> RadialSector.LEFT
            else -> RadialSector.TOP
        }
    }
}

/**
 * Full-screen non-touchable radial 4-sector glass menu centered on the imploded orb.
 * Blossoms outward smoothly on long-press; each sector lights up and springs outward
 * as the user slides their finger over it.
 */
class RadialSectorMenuView(
    context: Context,
    val centerX: Float,
    val centerY: Float,
    private val anchorX: Float = centerX,
    private val anchorY: Float = centerY
) : View(context) {

    private val density = resources.displayMetrics.density
    private val innerRadius = 34f * density
    private val baseOuterRadius = 112f * density
    private val hoverExpandPx = 15f * density
    val deadzonePx = 28f * density

    private val activeSectors = listOf(
        RadialSector.RIGHT,
        RadialSector.BOTTOM,
        RadialSector.LEFT,
        RadialSector.TOP
    )

    var selectedSector: RadialSector = RadialSector.NONE
        private set

    private var openProgress = 0f
    private var targetOpen = 1f
    private val sectorHover = FloatArray(4)
    private var lastFrameMs = 0L

    private val outerRect = RectF()
    private val innerRect = RectF()
    private val sectorPath = Path()
    private val viewLoc = IntArray(2)

    private val scrimPaint = Paint().apply {
        color = Color.parseColor("#3D040814")
        style = Paint.Style.FILL
    }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
    }
    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
    }
    private val centerRingPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.6f * density
        color = Color.parseColor("#88A78BFA")
    }
    private val iconPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = 18f * density
        textAlign = Paint.Align.CENTER
        color = Color.WHITE
    }
    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = 12f * density
        textAlign = Paint.Align.CENTER
        isFakeBoldText = true
        color = Color.WHITE
    }
    private val centerTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = 10.5f * density
        textAlign = Paint.Align.CENTER
        isFakeBoldText = true
        color = Color.parseColor("#E2E8F0")
    }

    private val ticker = ValueAnimator.ofFloat(0f, 1f).apply {
        duration = 1000L
        repeatCount = ValueAnimator.INFINITE
        interpolator = LinearInterpolator()
        addUpdateListener {
            val now = System.nanoTime() / 1_000_000L
            if (now - lastFrameMs < 14L) return@addUpdateListener
            lastFrameMs = now

            // Spring-like smooth blossom open & per-sector hover expansion
            openProgress += (targetOpen - openProgress) * 0.28f
            for (i in activeSectors.indices) {
                val target = if (activeSectors[i] == selectedSector) 1f else 0f
                sectorHover[i] += (target - sectorHover[i]) * 0.30f
            }
            invalidate()
        }
    }

    /**
     * Updates finger position in raw screen coordinates relative to the thumb's hold anchor
     * (so sliding left/right works naturally even when the visual wheel nudged inward from an edge).
     */
    fun updatePointer(rawX: Float, rawY: Float): Boolean {
        val next = RadialSectorCalculator.resolveSector(rawX - anchorX, rawY - anchorY, deadzonePx)
        val changed = next != selectedSector
        selectedSector = next
        return changed
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        lastFrameMs = 0L
        openProgress = 0.08f
        targetOpen = 1f
        if (!ticker.isRunning) ticker.start()
    }

    override fun onDetachedFromWindow() {
        ticker.cancel()
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)

        getLocationOnScreen(viewLoc)
        val drawCx = centerX - viewLoc[0]
        val drawCy = centerY - viewLoc[1]

        // Subtle dimmed backdrop fade-in
        scrimPaint.alpha = (openProgress * 78f).toInt().coerceIn(0, 88)
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), scrimPaint)

        val scale = openProgress.coerceIn(0.05f, 1.05f)
        val curInnerR = innerRadius * (0.65f + 0.35f * scale)
        val gapDeg = 3.5f
        val sweepDeg = 90f - gapDeg * 2f

        for (i in activeSectors.indices) {
            val sector = activeSectors[i]
            val hover = sectorHover[i]
            val accent = Color.parseColor(sector.accentHex)
            val r = Color.red(accent)
            val g = Color.green(accent)
            val b = Color.blue(accent)

            val sectorOuterR = (baseOuterRadius + hover * hoverExpandPx) * scale
            val sectorInnerR = curInnerR + hover * 3.5f * density
            val startDeg = sector.startAngleDeg + gapDeg

            buildAnnularWedgePath(
                cx = drawCx,
                cy = drawCy,
                innerR = sectorInnerR,
                outerR = sectorOuterR,
                startAngle = startDeg,
                sweepAngle = sweepDeg
            )

            // Frosted obsidian base -> vibrant luminous accent tint on hover
            val baseAlpha = (210 * scale).toInt().coerceIn(0, 235)
            val fillColor = if (hover > 0.02f) {
                blendColors(Color.argb(baseAlpha, 15, 23, 42), Color.argb(232, r, g, b), hover * 0.58f)
            } else {
                val dim = if (selectedSector != RadialSector.NONE) 0.78f else 1f
                Color.argb((baseAlpha * dim).toInt(), 15, 23, 42)
            }
            fillPaint.color = fillColor
            canvas.drawPath(sectorPath, fillPaint)

            // Luminous outer glow ring when hovered
            if (hover > 0.05f) {
                glowPaint.color = Color.argb((hover * 120f).toInt().coerceIn(0, 140), r, g, b)
                glowPaint.strokeWidth = (4.5f + hover * 3.5f) * density
                canvas.drawPath(sectorPath, glowPaint)
            }

            // Crisp neon rim stroke
            strokePaint.color = Color.argb(
                ((100 + hover * 155f) * scale).toInt().coerceIn(0, 255),
                r,
                g,
                b
            )
            strokePaint.strokeWidth = (1.3f + hover * 1.4f) * density
            canvas.drawPath(sectorPath, strokePaint)

            // Draw icon & Chinese label at sector midpoint
            if (scale > 0.45f) {
                val midRad = Math.toRadians((sector.startAngleDeg + 45f).toDouble())
                val midR = (sectorInnerR + sectorOuterR) * 0.52f
                val tx = drawCx + (cos(midRad) * midR).toFloat()
                val ty = drawCy + (sin(midRad) * midR).toFloat()

                val textAlpha = (((scale - 0.45f) / 0.55f) * (if (selectedSector == RadialSector.NONE || hover > 0.2f) 255f else 175f))
                    .toInt().coerceIn(0, 255)
                iconPaint.alpha = textAlpha
                labelPaint.alpha = textAlpha
                labelPaint.color = if (hover > 0.35f) Color.WHITE else Color.parseColor("#E2E8F0")

                canvas.drawText(sector.iconText, tx, ty - 2f * density, iconPaint)
                canvas.drawText(sector.title, tx, ty + 15f * density, labelPaint)
            }
        }

        // Subtle luminous ring around the imploded center orb
        centerRingPaint.alpha = (180 * scale).toInt().coerceIn(0, 220)
        canvas.drawCircle(drawCx, drawCy, curInnerR - 3f * density, centerRingPaint)

        // Show compact active action hint beneath the center core when hovering center
        if (scale > 0.6f && selectedSector == RadialSector.NONE) {
            centerTextPaint.alpha = (200 * scale).toInt().coerceIn(0, 220)
            canvas.drawText("设置", drawCx, drawCy + curInnerR * 0.65f, centerTextPaint)
        }
    }

    private fun buildAnnularWedgePath(
        cx: Float,
        cy: Float,
        innerR: Float,
        outerR: Float,
        startAngle: Float,
        sweepAngle: Float
    ) {
        sectorPath.reset()
        outerRect.set(cx - outerR, cy - outerR, cx + outerR, cy + outerR)
        innerRect.set(cx - innerR, cy - innerR, cx + innerR, cy + innerR)

        sectorPath.arcTo(outerRect, startAngle, sweepAngle, true)
        sectorPath.arcTo(innerRect, startAngle + sweepAngle, -sweepAngle, false)
        sectorPath.close()
    }

    private fun blendColors(c1: Int, c2: Int, ratio: Float): Int {
        val t = ratio.coerceIn(0f, 1f)
        val a = (Color.alpha(c1) * (1f - t) + Color.alpha(c2) * t).toInt()
        val r = (Color.red(c1) * (1f - t) + Color.red(c2) * t).toInt()
        val g = (Color.green(c1) * (1f - t) + Color.green(c2) * t).toInt()
        val b = (Color.blue(c1) * (1f - t) + Color.blue(c2) * t).toInt()
        return Color.argb(a, r, g, b)
    }
}
