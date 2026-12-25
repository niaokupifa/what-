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
    ANSWERING,
    GESTURE_ARMED
}

/**
 * Zero-allocation, hardware-friendly Siri-inspired glowing fluid orb view.
 * All Paint, Path, Matrix, and Shader objects are cached so onDraw allocates zero objects per frame,
 * keeping animations silky smooth without GC stutter or background battery drain.
 */
class SiriOrbView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    var orbTheme: com.whatorb.app.data.OrbTheme = com.whatorb.app.data.OrbTheme.AURORA
        set(value) {
            if (field != value) {
                field = value
                if (width > 0 && height > 0) rebuildShaders(width.toFloat(), height.toFloat())
                invalidate()
            }
        }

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

    /**
     * When true (used by desktop floating orb over games/video/apps), IDLE breathing drops to a
     * whisper-light ~9fps to slash SurfaceFlinger recompositions, snapping instantly to 60fps
     * whenever [isInteracting] is true or [orbState] leaves IDLE.
     */
    var lowPowerIdle: Boolean = false

    var isInteracting: Boolean = false
        set(value) {
            if (field != value) {
                field = value
                lastDrawMs = 0L
                if (value) invalidate()
            }
        }

    private var manuallyPaused = false
    private var isWindowVisible = true

    private var phase = 0f
    private var targetAmplitude = 0f
    private var smoothedAmplitude = 0f
    private var lastFrameTimeMs = 0L
    private var lastDrawMs = 0L

    private val sweepMatrix = Matrix()
    private val haloMatrix = Matrix()
    private val lobeMatrix1 = Matrix()
    private val lobeMatrix2 = Matrix()
    private val wavePath = Path()

    private val haloPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val coreBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#E60F172A")
    }
    private val plasmaPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val lobePaint1 = Paint(Paint.ANTI_ALIAS_FLAG)
    private val lobePaint2 = Paint(Paint.ANTI_ALIAS_FLAG)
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
    private val dotFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        style = Paint.Style.FILL
    }
    private val highlightPaint = Paint(Paint.ANTI_ALIAS_FLAG)

    private var sweepShader: SweepGradient? = null
    private var haloShader: RadialGradient? = null
    private var lobeShader1: RadialGradient? = null
    private var lobeShader2: RadialGradient? = null

    private val animator = ValueAnimator.ofFloat(0f, 1f).apply {
        duration = 1000L
        repeatCount = ValueAnimator.INFINITE
        interpolator = LinearInterpolator()
        addUpdateListener {
            val now = System.nanoTime() / 1_000_000L
            val minFrameIntervalMs = when {
                isInteracting || orbState != OrbState.IDLE -> 14L
                lowPowerIdle -> 110L
                else -> 36L
            }
            if (now - lastDrawMs < minFrameIntervalMs) return@addUpdateListener
            lastDrawMs = now

            val dt = if (lastFrameTimeMs == 0L) 16f else (now - lastFrameTimeMs).coerceIn(1L, 120L).toFloat()
            lastFrameTimeMs = now

            val speed = when (orbState) {
                OrbState.IDLE -> 0.0014f
                OrbState.LISTENING -> 0.0038f + smoothedAmplitude * 0.004f
                OrbState.THINKING -> 0.0062f
                OrbState.ANSWERING -> 0.0024f
                OrbState.GESTURE_ARMED -> 0.0085f
            }
            phase = (phase + dt * speed) % (2f * PI.toFloat())
            smoothedAmplitude += (targetAmplitude - smoothedAmplitude) * 0.22f
            invalidate()
        }
    }

    fun setAudioLevel(normalizedLevel: Float) {
        targetAmplitude = normalizedLevel.coerceIn(0f, 1f)
    }

    fun setAnimationPaused(paused: Boolean) {
        if (manuallyPaused == paused) return
        manuallyPaused = paused
        syncAnimatorState()
    }

    private fun syncAnimatorState() {
        val shouldRun = isAttachedToWindow && isWindowVisible && isShown && !manuallyPaused
        if (shouldRun) {
            lastFrameTimeMs = 0L
            lastDrawMs = 0L
            if (!animator.isRunning) {
                animator.start()
            } else if (animator.isPaused) {
                animator.resume()
            }
        } else {
            if (animator.isRunning && !animator.isPaused) {
                animator.pause()
            }
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        isWindowVisible = windowVisibility == VISIBLE
        syncAnimatorState()
    }

    override fun onDetachedFromWindow() {
        animator.cancel()
        super.onDetachedFromWindow()
    }

    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        isWindowVisible = visibility == VISIBLE
        syncAnimatorState()
    }

    override fun onVisibilityChanged(changedView: View, visibility: Int) {
        super.onVisibilityChanged(changedView, visibility)
        syncAnimatorState()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        rebuildShaders(w.toFloat(), h.toFloat())
    }

    private class ThemePalette(
        val sweepColors: IntArray,
        val haloInner: Int,
        val haloMid: Int,
        val lobe1Color: Int,
        val lobe2Color: Int
    )

    private fun rebuildShaders(w: Float, h: Float) {
        val cx = w / 2f
        val cy = h / 2f
        val maxR = min(w, h) / 2f
        if (maxR <= 0f) return

        val palette = when (orbTheme) {
            com.whatorb.app.data.OrbTheme.CYBER -> ThemePalette(
                intArrayOf(
                    Color.parseColor("#10B981"),
                    Color.parseColor("#06B6D4"),
                    Color.parseColor("#38BDF8"),
                    Color.parseColor("#2DD4BF"),
                    Color.parseColor("#10B981")
                ),
                Color.argb(215, 16, 185, 129),
                Color.argb(120, 6, 182, 212),
                Color.parseColor("#8810B981"),
                Color.parseColor("#8806B6D4")
            )
            com.whatorb.app.data.OrbTheme.SUNSET -> ThemePalette(
                intArrayOf(
                    Color.parseColor("#F59E0B"),
                    Color.parseColor("#F97316"),
                    Color.parseColor("#EC4899"),
                    Color.parseColor("#FB7185"),
                    Color.parseColor("#F59E0B")
                ),
                Color.argb(215, 249, 115, 22),
                Color.argb(120, 236, 72, 153),
                Color.parseColor("#88F59E0B"),
                Color.parseColor("#88EC4899")
            )
            com.whatorb.app.data.OrbTheme.INK -> ThemePalette(
                intArrayOf(
                    Color.parseColor("#94A3B8"),
                    Color.parseColor("#64748B"),
                    Color.parseColor("#38BDF8"),
                    Color.parseColor("#475569"),
                    Color.parseColor("#94A3B8")
                ),
                Color.argb(165, 100, 116, 139),
                Color.argb(90, 56, 189, 248),
                Color.parseColor("#6694A3B8"),
                Color.parseColor("#6638BDF8")
            )
            com.whatorb.app.data.OrbTheme.AURORA -> ThemePalette(
                intArrayOf(
                    Color.parseColor("#38BDF8"),
                    Color.parseColor("#6366F1"),
                    Color.parseColor("#8B5CF6"),
                    Color.parseColor("#EC4899"),
                    Color.parseColor("#38BDF8")
                ),
                Color.argb(220, 139, 92, 246),
                Color.argb(120, 56, 189, 248),
                Color.parseColor("#8838BDF8"),
                Color.parseColor("#88EC4899")
            )
        }

        sweepShader = SweepGradient(
            cx,
            cy,
            palette.sweepColors,
            floatArrayOf(0f, 0.25f, 0.55f, 0.8f, 1f)
        )
        plasmaPaint.shader = sweepShader
        rimPaint.shader = sweepShader

        haloShader = RadialGradient(
            cx,
            cy,
            maxR,
            intArrayOf(palette.haloInner, palette.haloMid, Color.TRANSPARENT),
            floatArrayOf(0.45f, 0.78f, 1f),
            Shader.TileMode.CLAMP
        )
        haloPaint.shader = haloShader

        val lobeBaseR = maxR * 0.44f
        lobeShader1 = RadialGradient(
            0f,
            0f,
            lobeBaseR,
            palette.lobe1Color,
            Color.TRANSPARENT,
            Shader.TileMode.CLAMP
        )
        lobePaint1.shader = lobeShader1

        lobeShader2 = RadialGradient(
            0f,
            0f,
            lobeBaseR,
            palette.lobe2Color,
            Color.TRANSPARENT,
            Shader.TileMode.CLAMP
        )
        lobePaint2.shader = lobeShader2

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
        val breathe = sin(phase)

        val baseOrbRadius = maxR * when (orbState) {
            OrbState.IDLE -> 0.68f + breathe * 0.02f
            OrbState.LISTENING -> 0.72f + smoothedAmplitude * 0.08f
            OrbState.THINKING -> 0.70f + breathe * 0.03f
            OrbState.ANSWERING -> 0.71f + breathe * 0.02f
            OrbState.GESTURE_ARMED -> 0.75f + breathe * 0.03f
        }

        // 1. Expanding outer Siri audio ripples when LISTENING or GESTURE_ARMED
        if (orbState == OrbState.LISTENING || orbState == OrbState.GESTURE_ARMED) {
            val rippleProgress1 = (phase / (2f * PI.toFloat())) % 1f
            val rippleProgress2 = ((phase / (2f * PI.toFloat())) + 0.5f) % 1f
            drawRipple(canvas, cx, cy, baseOrbRadius, maxR, rippleProgress1, 56, 189, 248)
            drawRipple(canvas, cx, cy, baseOrbRadius, maxR, rippleProgress2, 236, 72, 153)
        }

        // 2. Soft luminous outer halo (matrix-scaled cached shader)
        val haloScale = ((baseOrbRadius * (1.28f + smoothedAmplitude * 0.14f)) / maxR).coerceAtMost(1f)
        haloMatrix.reset()
        haloMatrix.setScale(haloScale, haloScale, cx, cy)
        haloShader?.setLocalMatrix(haloMatrix)
        haloPaint.alpha = when (orbState) {
            OrbState.IDLE -> 130
            OrbState.LISTENING -> (190 + smoothedAmplitude * 65).toInt().coerceAtMost(255)
            OrbState.THINKING -> 210
            OrbState.ANSWERING -> 185
            OrbState.GESTURE_ARMED -> 255
        }
        canvas.drawCircle(cx, cy, maxR * haloScale, haloPaint)

        // 3. Dark glass orb body
        canvas.drawCircle(cx, cy, baseOrbRadius, coreBgPaint)

        // 4. Swirling iridescent Siri plasma layers inside the orb
        val angleDeg = (phase * 180f / PI.toFloat())
        sweepMatrix.reset()
        sweepMatrix.setRotate(angleDeg, cx, cy)
        sweepShader?.setLocalMatrix(sweepMatrix)

        plasmaPaint.alpha = when (orbState) {
            OrbState.IDLE -> 165
            OrbState.LISTENING -> 235
            OrbState.THINKING -> 225
            OrbState.ANSWERING -> 210
            OrbState.GESTURE_ARMED -> 250
        }
        canvas.drawCircle(cx, cy, baseOrbRadius * 0.92f, plasmaPaint)

        // Inner swirling glow lobes using pre-cached shaders + matrix transform
        val lobeScale = 1f + smoothedAmplitude * 0.2f
        val lx1 = cx + cos(phase) * baseOrbRadius * 0.24f
        val ly1 = cy + sin(phase) * baseOrbRadius * 0.24f
        lobeMatrix1.reset()
        lobeMatrix1.setScale(lobeScale, lobeScale)
        lobeMatrix1.postTranslate(lx1, ly1)
        lobeShader1?.setLocalMatrix(lobeMatrix1)
        canvas.drawCircle(lx1, ly1, baseOrbRadius * 0.6f, lobePaint1)

        val a2 = -phase * 1.3f + 2.1f
        val lx2 = cx + cos(a2) * baseOrbRadius * 0.22f
        val ly2 = cy + sin(a2) * baseOrbRadius * 0.22f
        lobeMatrix2.reset()
        lobeMatrix2.setScale(lobeScale, lobeScale)
        lobeMatrix2.postTranslate(lx2, ly2)
        lobeShader2?.setLocalMatrix(lobeMatrix2)
        canvas.drawCircle(lx2, ly2, baseOrbRadius * 0.6f, lobePaint2)

        // 5. Crisp luminous rim
        rimPaint.strokeWidth = maxR * 0.065f
        rimPaint.alpha = if (orbState == OrbState.IDLE) 200 else 255
        canvas.drawCircle(cx, cy, baseOrbRadius - rimPaint.strokeWidth * 0.4f, rimPaint)

        // 6. Specular glass highlight
        canvas.drawCircle(cx, cy, baseOrbRadius * 0.88f, highlightPaint)

        // 7. Center dynamic waveform / thinking dots
        drawCenterGlyph(canvas, cx, cy, baseOrbRadius)
    }

    private fun drawRipple(
        canvas: Canvas,
        cx: Float,
        cy: Float,
        startR: Float,
        maxR: Float,
        progress: Float,
        r: Int,
        g: Int,
        b: Int
    ) {
        val radius = startR + (maxR - startR) * progress
        val alpha = ((1f - progress) * (150 + smoothedAmplitude * 90)).toInt().coerceIn(0, 240)
        ripplePaint.color = Color.argb(alpha, r, g, b)
        ripplePaint.strokeWidth = (maxR * 0.045f) * (1f - progress * 0.5f)
        canvas.drawCircle(cx, cy, radius, ripplePaint)
    }

    private fun drawCenterGlyph(canvas: Canvas, cx: Float, cy: Float, orbR: Float) {
        wavePaint.strokeWidth = (orbR * 0.11f).coerceAtLeast(3f)
        wavePaint.alpha = if (orbState == OrbState.IDLE) 230 else 255

        when (orbState) {
            OrbState.THINKING -> {
                val dotRadius = orbR * 0.09f
                for (i in 0..2) {
                    val a = phase * 2.2f + i * (2f * PI.toFloat() / 3f)
                    val dx = cx + cos(a) * orbR * 0.34f
                    val dy = cy + sin(a) * orbR * 0.34f
                    dotFillPaint.alpha = (160 + (sin(a) * 90).toInt()).coerceIn(90, 255)
                    canvas.drawCircle(dx, dy, dotRadius, dotFillPaint)
                }
            }
            else -> {
                val halfW = orbR * 0.44f
                val maxAmp = when (orbState) {
                    OrbState.IDLE -> orbR * 0.16f
                    OrbState.LISTENING -> orbR * (0.24f + smoothedAmplitude * 0.32f)
                    OrbState.ANSWERING -> orbR * 0.22f
                    OrbState.GESTURE_ARMED -> orbR * 0.28f
                    OrbState.THINKING -> orbR * 0.16f
                }

                wavePath.reset()
                val steps = 18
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
