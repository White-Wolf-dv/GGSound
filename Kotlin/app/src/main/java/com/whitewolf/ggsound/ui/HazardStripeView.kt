package com.whitewolf.ggsound.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.util.AttributeSet
import android.view.View

/**
 * Crisp DPI-accurate repeating diagonal hazard stripe header bar (Edgerunners signature).
 */
class HazardStripeView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private var palette: CyberPalette = CyberPalette.NightCity
    private val stripePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val path = Path()

    fun applyPalette(newPalette: CyberPalette) {
        palette = newPalette
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        canvas.drawColor(palette.stripeInk)
        stripePaint.color = palette.yellow

        val step = (18f * resources.displayMetrics.density).coerceAtLeast(14f)
        val band = step * 0.5f
        val slant = h * 0.9f

        var x = -slant - step
        while (x < w + slant + step) {
            path.reset()
            path.moveTo(x, h)
            path.lineTo(x + slant, 0f)
            path.lineTo(x + slant + band, 0f)
            path.lineTo(x + band, h)
            path.close()
            canvas.drawPath(path, stripePaint)
            x += step
        }
    }
}
