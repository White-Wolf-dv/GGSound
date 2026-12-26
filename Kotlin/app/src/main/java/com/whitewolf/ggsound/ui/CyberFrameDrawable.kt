package com.whitewolf.ggsound.ui

import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.drawable.Drawable
import kotlin.math.min

/**
 * Reusable 45-degree chamfered polygon Drawable with crisp border, corner reticle ticks,
 * and pressed/focused/disabled visual state feedback. Zero allocations inside draw().
 */
class CyberFrameDrawable(
    private var fillColor: Int,
    private var strokeColor: Int,
    private val strokeWidthPx: Float,
    private val cutPx: Float,
    private val cutTopLeft: Boolean = false,
    private val cutTopRight: Boolean = true,
    private val cutBottomLeft: Boolean = true,
    private val cutBottomRight: Boolean = false,
    private var reticleColor: Int = 0,
    private val pressedOverlayColor: Int = 0x22FFFFFF
) : Drawable() {

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = fillColor
    }

    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = strokeWidthPx
        strokeJoin = Paint.Join.MITER
        color = strokeColor
    }

    private val reticlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = (strokeWidthPx * 1.3f).coerceAtLeast(2f)
        color = reticleColor
    }

    private val path = Path()
    private var isPressed = false
    private var isFocused = false
    private var isEnabledState = true

    fun updateColors(fill: Int, stroke: Int, reticle: Int = 0) {
        fillColor = fill
        strokeColor = stroke
        reticleColor = reticle
        fillPaint.color = fill
        strokePaint.color = stroke
        reticlePaint.color = reticle
        invalidateSelf()
    }

    override fun onBoundsChange(bounds: Rect) {
        super.onBoundsChange(bounds)
        rebuildPath(bounds)
    }

    private fun rebuildPath(b: Rect) {
        val inset = strokeWidthPx * 0.5f
        val l = b.left + inset
        val t = b.top + inset
        val r = (b.right - inset).coerceAtLeast(l + 1f)
        val bt = (b.bottom - inset).coerceAtLeast(t + 1f)
        val c = cutPx.coerceIn(0f, min((r - l) * 0.45f, (bt - t) * 0.45f))

        path.reset()
        path.moveTo(if (cutTopLeft) l + c else l, t)

        if (cutTopRight) {
            path.lineTo(r - c, t)
            path.lineTo(r, t + c)
        } else {
            path.lineTo(r, t)
        }

        if (cutBottomRight) {
            path.lineTo(r, bt - c)
            path.lineTo(r - c, bt)
        } else {
            path.lineTo(r, bt)
        }

        if (cutBottomLeft) {
            path.lineTo(l + c, bt)
            path.lineTo(l, bt - c)
        } else {
            path.lineTo(l, bt)
        }

        if (cutTopLeft) {
            path.lineTo(l, t + c)
        }
        path.close()
    }

    override fun isStateful(): Boolean = true

    override fun onStateChange(state: IntArray): Boolean {
        val prevPressed = isPressed
        val prevFocused = isFocused
        val prevEnabled = isEnabledState

        isPressed = state.contains(android.R.attr.state_pressed)
        isFocused = state.contains(android.R.attr.state_focused)
        isEnabledState = state.contains(android.R.attr.state_enabled) || state.isEmpty()

        return prevPressed != isPressed || prevFocused != isFocused || prevEnabled != isEnabledState
    }

    override fun draw(canvas: Canvas) {
        if (bounds.width() <= 1 || bounds.height() <= 1) return

        val prevAlpha = fillPaint.alpha
        if (!isEnabledState) {
            fillPaint.alpha = (prevAlpha * 0.48f).toInt()
        }
        fillPaint.color = fillColor
        canvas.drawPath(path, fillPaint)

        if (isPressed) {
            fillPaint.color = pressedOverlayColor
            canvas.drawPath(path, fillPaint)
        }
        fillPaint.alpha = prevAlpha

        if (strokeWidthPx > 0f && strokeColor != 0) {
            strokePaint.color = if (isFocused && reticleColor != 0) reticleColor else strokeColor
            canvas.drawPath(path, strokePaint)
        }

        if (reticleColor != 0) {
            reticlePaint.color = reticleColor
            val tick = min(22f, min(bounds.width(), bounds.height()) * 0.25f)
            val l = bounds.left + strokeWidthPx * 0.5f
            val t = bounds.top + strokeWidthPx * 0.5f
            val r = bounds.right - strokeWidthPx * 0.5f
            val bt = bounds.bottom - strokeWidthPx * 0.5f

            if (!cutTopLeft) {
                canvas.drawLine(l, t, l + tick, t, reticlePaint)
                canvas.drawLine(l, t, l, t + tick, reticlePaint)
            }
            if (!cutBottomRight) {
                canvas.drawLine(r - tick, bt, r, bt, reticlePaint)
                canvas.drawLine(r, bt - tick, r, bt, reticlePaint)
            }
        }
    }

    override fun setAlpha(alpha: Int) {
        fillPaint.alpha = alpha
        strokePaint.alpha = alpha
        reticlePaint.alpha = alpha
        invalidateSelf()
    }

    override fun setColorFilter(colorFilter: ColorFilter?) {
        fillPaint.colorFilter = colorFilter
        strokePaint.colorFilter = colorFilter
        reticlePaint.colorFilter = colorFilter
        invalidateSelf()
    }

    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
}
