package com.whatorb.app.ui

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import android.util.AttributeSet
import android.view.View
import android.view.animation.LinearInterpolator
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/**
 * Zero-allocation ambient cosmic aurora background canvas for the flagship Home header.
 * Gently drifts soft cyan, violet, and magenta nebula glows at a power-friendly 30fps.
 */
class AuroraAmbientView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private var phase = 0f
    private var lastDrawMs = 0L

    private val matrix1 = Matrix()
    private val matrix2 = Matrix()
    private val matrix3 = Matrix()

    private val paint1 = Paint(Paint.ANTI_ALIAS_FLAG)
    private val paint2 = Paint(Paint.ANTI_ALIAS_FLAG)
    private val paint3 = Paint(Paint.ANTI_ALIAS_FLAG)

    private var shader1: RadialGradient? = null
    private var shader2: RadialGradient? = null
    private var shader3: RadialGradient? = null

    private var isWindowVisible = true

    private val animator = ValueAnimator.ofFloat(0f, 1f).apply {
        duration = 1000L
        repeatCount = ValueAnimator.INFINITE
        interpolator = LinearInterpolator()
        addUpdateListener {
            val now = System.nanoTime() / 1_000_000L
            if (now - lastDrawMs < 45L) return@addUpdateListener
            lastDrawMs = now
            phase = (phase + 0.022f) % (2f * PI.toFloat())
            invalidate()
        }
    }

    private fun syncAnimatorState() {
        val shouldRun = isAttachedToWindow && isWindowVisible && isShown
        if (shouldRun) {
            lastDrawMs = 0L
            if (!animator.isRunning) {
                animator.start()
            } else if (animator.isPaused) {
                animator.resume()
            }
        } else if (animator.isRunning && !animator.isPaused) {
            animator.pause()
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

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec)
        val h = if (MeasureSpec.getMode(heightMeasureSpec) == MeasureSpec.UNSPECIFIED) 0 else MeasureSpec.getSize(heightMeasureSpec)
        setMeasuredDimension(w, h)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        val r = (min(w, h) * 0.44f).coerceAtLeast(80f)
        shader1 = RadialGradient(0f, 0f, r, Color.parseColor("#3038BDF8"), Color.TRANSPARENT, Shader.TileMode.CLAMP)
        shader2 = RadialGradient(0f, 0f, r * 1.04f, Color.parseColor("#368B5CF6"), Color.TRANSPARENT, Shader.TileMode.CLAMP)
        shader3 = RadialGradient(0f, 0f, r * 0.88f, Color.parseColor("#24E6C27A"), Color.TRANSPARENT, Shader.TileMode.CLAMP)
        paint1.shader = shader1
        paint2.shader = shader2
        paint3.shader = shader3
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f || shader1 == null) return

        val r = (min(w, h) * 0.44f).coerceAtLeast(80f)
        val cx = w * 0.50f
        val cy = h * 0.46f

        val x1 = cx - w * 0.08f + cos(phase) * w * 0.045f
        val y1 = cy - h * 0.04f + sin(phase * 0.8f) * h * 0.04f
        matrix1.reset()
        matrix1.setTranslate(x1, y1)
        shader1?.setLocalMatrix(matrix1)
        canvas.drawCircle(x1, y1, r, paint1)

        val x2 = cx + w * 0.08f + cos(phase + 2.1f) * w * 0.045f
        val y2 = cy + h * 0.03f + sin(phase * 0.7f + 1.2f) * h * 0.04f
        matrix2.reset()
        matrix2.setTranslate(x2, y2)
        shader2?.setLocalMatrix(matrix2)
        canvas.drawCircle(x2, y2, r * 1.04f, paint2)

        val x3 = cx + sin(phase * 1.1f) * w * 0.05f
        val y3 = cy + h * 0.08f + cos(phase * 0.9f) * h * 0.03f
        matrix3.reset()
        matrix3.setTranslate(x3, y3)
        shader3?.setLocalMatrix(matrix3)
        canvas.drawCircle(x3, y3, r * 0.88f, paint3)
    }
}
