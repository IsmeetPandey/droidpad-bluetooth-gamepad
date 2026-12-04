package com.ismeetpandey.droidpad.ui

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.SweepGradient
import android.util.AttributeSet
import android.view.View
import android.view.animation.LinearInterpolator

/**
 * Console-grade animated radial status orb for DroidPad's flagship hero telemetry card.
 */
class ConsoleOrbView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    private var accentColor: Int = 0xFF00E5FF.toInt()
    private var isSpinning: Boolean = true
    private var sweepDeg: Float = 0f

    private val arcRect = RectF()
    private val outerRingPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 3f
        color = 0xFF223250.toInt()
    }
    private val sweepPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeWidth = 6f
    }
    private val corePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val haloPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }

    private var animator: ValueAnimator? = null

    fun setStatusColor(color: Int, animateSweep: Boolean = true) {
        if (accentColor == color && isSpinning == animateSweep) return
        accentColor = color
        isSpinning = animateSweep
        rebuildShader()
        if (animateSweep && isAttachedToWindow) {
            ensureAnimatorRunning()
        } else if (!animateSweep) {
            animator?.cancel()
            animator = null
        }
        invalidate()
    }

    private fun rebuildShader() {
        val w = width
        val h = height
        if (w <= 0 || h <= 0) return
        val cx = w * 0.5f
        val cy = h * 0.5f
        val transparent = Color.argb(0, Color.red(accentColor), Color.green(accentColor), Color.blue(accentColor))
        val mid = Color.argb(145, Color.red(accentColor), Color.green(accentColor), Color.blue(accentColor))
        sweepPaint.shader = SweepGradient(
            cx,
            cy,
            intArrayOf(transparent, mid, accentColor, transparent),
            floatArrayOf(0f, 0.35f, 0.78f, 1f)
        )
        haloPaint.color = Color.argb(46, Color.red(accentColor), Color.green(accentColor), Color.blue(accentColor))
        corePaint.color = accentColor
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        val pad = resources.displayMetrics.density * 4f
        val size = minOf(w, h).toFloat()
        val left = (w - size) * 0.5f + pad
        val top = (h - size) * 0.5f + pad
        arcRect.set(left, top, left + size - pad * 2f, top + size - pad * 2f)
        outerRingPaint.strokeWidth = resources.displayMetrics.density * 1.5f
        sweepPaint.strokeWidth = resources.displayMetrics.density * 3.2f
        rebuildShader()
    }

    override fun onDraw(canvas: Canvas) {
        if (width <= 0 || height <= 0) return
        val cx = width * 0.5f
        val cy = height * 0.5f
        val r = arcRect.width() * 0.5f
        if (r <= 2f) return

        canvas.drawCircle(cx, cy, r * 0.86f, haloPaint)
        canvas.drawCircle(cx, cy, r, outerRingPaint)

        canvas.save()
        canvas.rotate(sweepDeg, cx, cy)
        canvas.drawArc(arcRect, 0f, 360f, false, sweepPaint)
        canvas.restore()

        canvas.drawCircle(cx, cy, r * 0.34f, corePaint)
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (isSpinning) {
            ensureAnimatorRunning()
        }
    }

    override fun onDetachedFromWindow() {
        animator?.cancel()
        animator = null
        super.onDetachedFromWindow()
    }

    private fun ensureAnimatorRunning() {
        if (animator?.isRunning == true) return
        animator = ValueAnimator.ofFloat(0f, 360f).apply {
            duration = 2200L
            repeatCount = ValueAnimator.INFINITE
            interpolator = LinearInterpolator()
            addUpdateListener { anim ->
                sweepDeg = anim.animatedValue as Float
                invalidate()
            }
            start()
        }
    }
}
