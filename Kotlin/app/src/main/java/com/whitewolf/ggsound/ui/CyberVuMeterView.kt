package com.whitewolf.ggsound.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.util.AttributeSet
import android.view.View
import kotlin.math.ceil
import kotlin.math.roundToInt

/**
 * Zero-relayout, zero-allocation 20-segment Edgerunners LED VU meter.
 * Replaces layoutParams.width mutation storms with GPU-smooth Canvas invalidation,
 * fast attack / exponential decay, and delayed peak-hold bar.
 */
class CyberVuMeterView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private val segmentCount = 20
    private val segmentRect = RectF()
    private val barPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }

    private var palette: CyberPalette = CyberPalette.NightCity
    private var targetLevel: Float = 0f
    private var displayLevel: Float = 0f
    private var peakHold: Float = 0f
    private var peakHoldFrames: Int = 0
    private var isAnimating = false
    private var isWindowVisible = true

    var onPeakPercentChanged: ((Int) -> Unit)? = null
    private var lastReportedPct = -1

    private val gapPx: Float = 2.5f * resources.displayMetrics.density

    private val tickRunnable = object : Runnable {
        override fun run() {
            if (!isWindowVisible || !isAttachedToWindow) {
                isAnimating = false
                return
            }

            // Fast attack, smooth exponential decay
            displayLevel = if (targetLevel > displayLevel) {
                displayLevel + (targetLevel - displayLevel) * 0.72f
            } else {
                displayLevel * 0.80f
            }
            if (displayLevel < 0.005f) displayLevel = 0f
            targetLevel *= 0.86f

            if (displayLevel >= peakHold) {
                peakHold = displayLevel
                peakHoldFrames = 18
            } else if (peakHoldFrames > 0) {
                peakHoldFrames--
            } else {
                peakHold = (peakHold - 0.03f).coerceAtLeast(0f)
            }

            val pct = (peakHold * 100f).roundToInt().coerceIn(0, 100)
            if (pct != lastReportedPct) {
                lastReportedPct = pct
                onPeakPercentChanged?.invoke(pct)
            }

            invalidate()

            if (displayLevel > 0.002f || peakHold > 0.002f || targetLevel > 0.002f) {
                postOnAnimation(this)
            } else {
                isAnimating = false
            }
        }
    }

    fun applyPalette(newPalette: CyberPalette) {
        palette = newPalette
        invalidate()
    }

    fun setLevel(rawLevel: Float) {
        targetLevel = (rawLevel * 1.25f).coerceIn(0f, 1f)
        if (!isAnimating && isWindowVisible && isAttachedToWindow) {
            isAnimating = true
            postOnAnimation(tickRunnable)
        }
    }

    fun reset() {
        targetLevel = 0f
        displayLevel = 0f
        peakHold = 0f
        peakHoldFrames = 0
        if (lastReportedPct != 0) {
            lastReportedPct = 0
            onPeakPercentChanged?.invoke(0)
        }
        invalidate()
    }

    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        isWindowVisible = visibility == VISIBLE
        if (!isWindowVisible) {
            removeCallbacks(tickRunnable)
            isAnimating = false
        }
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(tickRunnable)
        isAnimating = false
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 4f || h <= 2f) return

        val totalGaps = gapPx * (segmentCount - 1)
        val segW = ((w - totalGaps) / segmentCount).coerceAtLeast(2f)

        val litCount = (displayLevel * segmentCount).roundToInt()
        val peakIndex = if (peakHold > 0.03f) {
            (ceil((peakHold * segmentCount).toDouble()).toInt() - 1).coerceIn(0, segmentCount - 1)
        } else -1

        for (i in 0 until segmentCount) {
            val left = i * (segW + gapPx)
            val right = left + segW
            val isLit = i < litCount
            val isPeak = i == peakIndex

            if (isLit || isPeak) {
                barPaint.color = when {
                    i >= 17 -> palette.crimson
                    i >= 13 -> palette.yellow
                    else -> palette.cyan
                }
                barPaint.alpha = if (isLit) 255 else 215
                val barTop = if (isLit) 0f else h * 0.25f
                segmentRect.set(left, barTop, right, h)
                canvas.drawRect(segmentRect, barPaint)
            } else {
                barPaint.color = palette.vuDim
                barPaint.alpha = 180
                segmentRect.set(left, h * 0.35f, right, h)
                canvas.drawRect(segmentRect, barPaint)
            }
        }
    }
}
