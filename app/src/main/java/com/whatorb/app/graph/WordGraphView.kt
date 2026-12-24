package com.whatorb.app.graph

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.sin

/**
 * Interactive orbital constellation graph showing a target word at the center
 * surrounded by clickable cognate word-family satellites.
 */
class WordGraphView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private data class NodePos(val word: String, val x: Float, val y: Float, val radius: Float)

    private val density = resources.displayMetrics.density
    private var centerWord: String = ""
    private var centerSubtitle: String = ""
    private var satellites: List<String> = emptyList()
    private val renderedSatellites = ArrayList<NodePos>()

    var onNodeClickListener: ((String) -> Unit)? = null

    private val orbitPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#336366F1")
        style = Paint.Style.STROKE
        strokeWidth = 1.2f * density
    }
    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#5538BDF8")
        style = Paint.Style.STROKE
        strokeWidth = 1.4f * density
    }
    private val centerFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#8B5CF6")
        style = Paint.Style.FILL
    }
    private val centerGlowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#338B5CF6")
        style = Paint.Style.FILL
    }
    private val satFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#1E293B")
        style = Paint.Style.FILL
    }
    private val satStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#38BDF8")
        style = Paint.Style.STROKE
        strokeWidth = 1.5f * density
    }
    private val centerTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textSize = 13f * density
        textAlign = Paint.Align.CENTER
        isFakeBoldText = true
    }
    private val subTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#E0E7FF")
        textSize = 9.5f * density
        textAlign = Paint.Align.CENTER
    }
    private val satTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#F8FAFC")
        textSize = 11.5f * density
        textAlign = Paint.Align.CENTER
    }

    fun setGraph(word: String, rootLabel: String, cognates: List<String>) {
        centerWord = word
        centerSubtitle = rootLabel
        satellites = cognates.take(6)
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (centerWord.isEmpty()) return

        val w = width.toFloat()
        val h = height.toFloat()
        val cx = w / 2f
        val cy = h / 2f
        val orbitRx = (w * 0.35f).coerceAtLeast(60f * density)
        val orbitRy = (h * 0.34f).coerceAtLeast(48f * density)

        // Subtle orbital ellipse
        canvas.drawOval(cx - orbitRx, cy - orbitRy, cx + orbitRx, cy + orbitRy, orbitPaint)

        renderedSatellites.clear()
        val count = satellites.size
        val satRadius = 28f * density

        for (i in 0 until count) {
            val angle = (-PI / 2.0) + (2.0 * PI * i / count)
            val sx = cx + (cos(angle) * orbitRx).toFloat()
            val sy = cy + (sin(angle) * orbitRy).toFloat()

            canvas.drawLine(cx, cy, sx, sy, linePaint)
            renderedSatellites.add(NodePos(satellites[i], sx, sy, satRadius))
        }

        // Draw satellite pills
        for (node in renderedSatellites) {
            val textW = satTextPaint.measureText(node.word)
            val halfW = (textW / 2f + 11f * density).coerceAtLeast(30f * density)
            val halfH = 15f * density
            canvas.drawRoundRect(
                node.x - halfW,
                node.y - halfH,
                node.x + halfW,
                node.y + halfH,
                halfH,
                halfH,
                satFillPaint
            )
            canvas.drawRoundRect(
                node.x - halfW,
                node.y - halfH,
                node.x + halfW,
                node.y + halfH,
                halfH,
                halfH,
                satStrokePaint
            )
            canvas.drawText(node.word, node.x, node.y + 4f * density, satTextPaint)
        }

        // Draw glowing center word node
        val centerR = min(w, h) * 0.22f
        canvas.drawCircle(cx, cy, centerR * 1.24f, centerGlowPaint)
        canvas.drawCircle(cx, cy, centerR, centerFillPaint)
        canvas.drawText(centerWord, cx, cy + (if (centerSubtitle.isBlank()) 4f else -1f) * density, centerTextPaint)
        if (centerSubtitle.isNotBlank()) {
            canvas.drawText(centerSubtitle, cx, cy + 13f * density, subTextPaint)
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_UP) {
            for (node in renderedSatellites) {
                if (hypot(event.x - node.x, event.y - node.y) <= node.radius * 1.35f) {
                    onNodeClickListener?.invoke(node.word)
                    return true
                }
            }
        }
        return true
    }
}
