package com.whitewolf.ggsound.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Shader
import android.util.AttributeSet
import android.view.View
import android.view.animation.DecelerateInterpolator

/**
 * Non-interactive diagonal Sandevistan sweep overlay animated strictly via GPU
 * translationX and alpha. Triggered on mode switch, stream toggle, preset, or theme change.
 */
class SandevistanSweepView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private var palette: CyberPalette = CyberPalette.NightCity
    private val sweepPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val skewPath = Path()
    private val ease = DecelerateInterpolator(2.0f)

    init {
        isClickable = false
        isFocusable = false
        alpha = 0f
    }

    fun applyPalette(newPalette: CyberPalette) {
        palette = newPalette
        rebuildGradient()
    }

    private fun rebuildGradient() {
        val w = width.toFloat().coerceAtLeast(1f)
        val bandW = (w * 0.42f).coerceAtLeast(120f)
        sweepPaint.shader = LinearGradient(
            0f, 0f, bandW, 0f,
            intArrayOf(0x00000000, palette.sweepPrimary, palette.sweepSecondary, 0x00000000),
            floatArrayOf(0f, 0.42f, 0.65f, 1f),
            Shader.TileMode.CLAMP
        )
        val skew = height * 0.22f
        skewPath.reset()
        skewPath.moveTo(skew, 0f)
        skewPath.lineTo(bandW + skew, 0f)
        skewPath.lineTo(bandW, height.toFloat())
        skewPath.lineTo(0f, height.toFloat())
        skewPath.close()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        rebuildGradient()
    }

    fun trigger(fxEnabled: Boolean) {
        animate().cancel()
        if (!CyberMotion.canAnimate(fxEnabled) || width <= 0) {
            alpha = 0f
            return
        }
        val travel = width.toFloat() * 1.25f
        translationX = -travel * 0.55f
        alpha = 0.92f
        animate()
            .translationX(travel)
            .alpha(0f)
            .setDuration(330L)
            .setInterpolator(ease)
            .withLayer()
            .start()
    }

    override fun onDraw(canvas: Canvas) {
        if (alpha <= 0.01f) return
        canvas.drawPath(skewPath, sweepPaint)
    }
}
