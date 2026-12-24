package com.whatorb.app.overlay

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Shader
import android.graphics.SweepGradient
import android.util.AttributeSet
import android.view.View
import android.view.animation.LinearInterpolator
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

enum class OrbState {
    IDLE,
    LISTENING,
    THINKING,
    ANSWERING
}

/**
 * Siri-inspired glowing fluid orb view rendered smoothly on Android Canvas.
 * Reacts in real time to voice amplitude during LISTENING state.
 */
class SiriOrbView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    var orbState: OrbState = OrbState.IDLE
        set(value) {
            if (field != value) {
                field = value
                if (value != OrbState.LISTENING) {
                    targetAmplitude = 0f
                }
                invalidate()
            }
        }

    private var phase = 0f
    private var targetAmplitude = 0f
    private var smoothedAmplitude = 0f
    private var lastFrameTimeMs = 0L

    private val matrix = Matrix()
    private val wavePath = Path()

    private val haloPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val coreBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#E60F172A")
    }
    private val plasmaPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
    }
    private val ripplePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
    }
    private val wavePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        color = Color.WHITE
    }
    private val highlightPaint = Paint(Paint.ANTI_ALIAS_FLAG)

    private var sweepShader: SweepGradient? = null
    private var cachedRadius = 0f

    private val animator = ValueAnimator.ofFloat(0f, 1f).apply {
        duration = 1000L
        repeatCount = ValueAnimator.INFINITE
        interpolator = LinearInterpolator()
        addUpdateListener {
            val now = System.nanoTime() / 1_000_000L
            val dt = if (lastFrameTimeMs == 0L) 16f else (now - lastFrameTimeMs).coerceIn(1L, 64L).toFloat()
            lastFrameTimeMs = now

            val speed = when (orbState) {
                OrbState.IDLE -> 0.0014f
                OrbState.LISTENING -> 0.0038f + smoothedAmplitude * 0.004f
                OrbState.THINKING -> 0.0062f
                OrbState.ANSWERING -> 0.0024f
            }
            phase = (phase + dt * speed) % (2f * PI.toFloat())

            // Smooth voice amplitude transitions
            smoothedAmplitude += (targetAmplitude - smoothedAmplitude) * 0.22f
            invalidate()
        }
    }

    fun setAudioLevel(normalizedLevel: Float) {
        targetAmplitude = normalizedLevel.coerceIn(0f, 1f)
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        lastFrameTimeMs = 0L
        if (!animator.isRunning) {
            animator.start()
        }
    }

    override fun onDetachedFromWindow() {
        animator.cancel()
        super.onDetachedFromWindow()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        rebuildShaders(w.toFloat(), h.toFloat())
    }

    private fun rebuildShaders(w: Float, h: Float) {
        val cx = w / 2f
        val cy = h / 2f
        val maxR = min(w, h) / 2f
        if (maxR <= 0f) return
        cachedRadius = maxR

        sweepShader = SweepGradient(
            cx,
            cy,
            intArrayOf(
                Color.parseColor("#38BDF8"), // Cyan
                Color.parseColor("#6366F1"), // Indigo
                Color.parseColor("#8B5CF6"), // Violet
                Color.parseColor("#EC4899"), // Pink
                Color.parseColor("#38BDF8")  // Seamless loop
            ),
            floatArrayOf(0f, 0.25f, 0.55f, 0.8f, 1f)
        )

        highlightPaint.shader = RadialGradient(
            cx - maxR * 0.22f,
            cy - maxR * 0.24f,
            maxR * 0.6f,
            Color.parseColor("#66FFFFFF"),
            Color.TRANSPARENT,
            Shader.TileMode.CLAMP
        )
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        if (sweepShader == null) rebuildShaders(w, h)

        val cx = w / 2f
        val cy = h / 2f
        val maxR = min(w, h) / 2f
        val breathe = sin(phase).toFloat()

        // Base orb radius leaves room for outer glowing halo & listening ripples
        val baseOrbRadius = maxR * when (orbState) {
            OrbState.IDLE -> 0.68f + breathe * 0.02f
            OrbState.LISTENING -> 0.72f + smoothedAmplitude * 0.08f
            OrbState.THINKING -> 0.70f + breathe * 0.03f
            OrbState.ANSWERING -> 0.71f + breathe * 0.02f
        }

        // 1. Expanding outer Siri audio ripples when LISTENING
        if (orbState == OrbState.LISTENING) {
            val rippleProgress1 = (phase / (2f * PI.toFloat())) % 1f
            val rippleProgress2 = ((phase / (2f * PI.toFloat())) + 0.5f) % 1f
            drawRipple(canvas, cx, cy, baseOrbRadius, maxR, rippleProgress1, Color.parseColor("#38BDF8"))
            drawRipple(canvas, cx, cy, baseOrbRadius, maxR, rippleProgress2, Color.parseColor("#EC4899"))
        }

        // 2. Soft luminous outer halo
        val haloRadius = (baseOrbRadius * (1.28f + smoothedAmplitude * 0.14f)).coerceAtMost(maxR)
        val haloAlpha = when (orbState) {
            OrbState.IDLE -> 115
            OrbState.LISTENING -> (180 + smoothedAmplitude * 65).toInt().coerceAtMost(245)
            OrbState.THINKING -> 195
            OrbState.ANSWERING -> 165
        }
        haloPaint.shader = RadialGradient(
            cx,
            cy,
            haloRadius,
            intArrayOf(
                Color.argb(haloAlpha, 139, 92, 246),
                Color.argb((haloAlpha * 0.55f).toInt(), 56, 189, 248),
                Color.TRANSPARENT
            ),
            floatArrayOf(0.45f, 0.78f, 1f),
            Shader.TileMode.CLAMP
        )
        canvas.drawCircle(cx, cy, haloRadius, haloPaint)

        // 3. Dark glass orb body
        canvas.drawCircle(cx, cy, baseOrbRadius, coreBgPaint)

        // 4. Swirling iridescent Siri plasma layers inside the orb
        val angleDeg = Math.toDegrees(phase.toDouble()).toFloat()
        matrix.reset()
        matrix.setRotate(angleDeg, cx, cy)
        sweepShader?.setLocalMatrix(matrix)

        plasmaPaint.shader = sweepShader
        plasmaPaint.alpha = when (orbState) {
            OrbState.IDLE -> 165
            OrbState.LISTENING -> 235
            OrbState.THINKING -> 225
            OrbState.ANSWERING -> 210
        }
        canvas.drawCircle(cx, cy, baseOrbRadius * 0.92f, plasmaPaint)

        // Inner swirling glow blobs for Siri depth
        drawPlasmaLobe(canvas, cx, cy, baseOrbRadius, phase, 0.24f, Color.parseColor("#8838BDF8"))
        drawPlasmaLobe(canvas, cx, cy, baseOrbRadius, -phase * 1.3f + 2.1f, 0.22f, Color.parseColor("#88EC4899"))

        // 5. Crisp luminous rim
        rimPaint.shader = sweepShader
        rimPaint.strokeWidth = maxR * 0.065f
        rimPaint.alpha = if (orbState == OrbState.IDLE) 200 else 255
        canvas.drawCircle(cx, cy, baseOrbRadius - rimPaint.strokeWidth * 0.4f, rimPaint)

        // 6. Specular glass highlight
        canvas.drawCircle(cx, cy, baseOrbRadius * 0.88f, highlightPaint)

        // 7. Center dynamic waveform / thinking arc
        drawCenterGlyph(canvas, cx, cy, baseOrbRadius)
    }

    private fun drawRipple(
        canvas: Canvas,
        cx: Float,
        cy: Float,
        startR: Float,
        maxR: Float,
        progress: Float,
        color: Int
    ) {
        val radius = startR + (maxR - startR) * progress
        val alpha = ((1f - progress) * (150 + smoothedAmplitude * 90)).toInt().coerceIn(0, 240)
        ripplePaint.color = Color.argb(alpha, Color.red(color), Color.green(color), Color.blue(color))
        ripplePaint.strokeWidth = (maxR * 0.045f) * (1f - progress * 0.5f)
        canvas.drawCircle(cx, cy, radius, ripplePaint)
    }

    private fun drawPlasmaLobe(
        canvas: Canvas,
        cx: Float,
        cy: Float,
        orbR: Float,
        angle: Float,
        offsetRatio: Float,
        color: Int
    ) {
        val lx = cx + cos(angle) * orbR * offsetRatio
        val ly = cy + sin(angle) * orbR * offsetRatio
        val lobeR = orbR * (0.58f + smoothedAmplitude * 0.12f)
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(lx, ly, lobeR, color, Color.TRANSPARENT, Shader.TileMode.CLAMP)
        }
        canvas.drawCircle(lx, ly, lobeR, p)
    }

    private fun drawCenterGlyph(canvas: Canvas, cx: Float, cy: Float, orbR: Float) {
        wavePaint.strokeWidth = (orbR * 0.11f).coerceAtLeast(3f)
        wavePaint.alpha = if (orbState == OrbState.IDLE) 230 else 255

        when (orbState) {
            OrbState.THINKING -> {
                // Orbiting 3 glowing dots
                val dotRadius = orbR * 0.09f
                val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = Color.WHITE
                    style = Paint.Style.FILL
                }
                for (i in 0..2) {
                    val a = phase * 2.2f + i * (2f * PI.toFloat() / 3f)
                    val dx = cx + cos(a) * orbR * 0.34f
                    val dy = cy + sin(a) * orbR * 0.34f
                    fillPaint.alpha = (160 + (sin(a) * 90).toInt()).coerceIn(90, 255)
                    canvas.drawCircle(dx, dy, dotRadius, fillPaint)
                }
            }
            else -> {
                // Smooth voice waveform curve
                val halfW = orbR * 0.44f
                val maxAmp = when (orbState) {
                    OrbState.IDLE -> orbR * 0.16f
                    OrbState.LISTENING -> orbR * (0.24f + smoothedAmplitude * 0.32f)
                    OrbState.ANSWERING -> orbR * 0.22f
                    OrbState.THINKING -> orbR * 0.16f
                }

                wavePath.reset()
                val steps = 20
                for (i in 0..steps) {
                    val t = i.toFloat() / steps
                    val x = cx - halfW + t * (halfW * 2f)
                    val envelope = sin(t * PI).toFloat()
                    val freq = if (orbState == OrbState.LISTENING) 3.2f else 2.2f
                    val y = cy + sin(t * PI * freq + phase * 2.2f).toFloat() * envelope * maxAmp
                    if (i == 0) wavePath.moveTo(x, y) else wavePath.lineTo(x, y)
                }
                canvas.drawPath(wavePath, wavePaint)
            }
        }
    }
}
