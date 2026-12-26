package com.whitewolf.ggsound.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Shader
import android.util.AttributeSet
import android.view.View
import kotlin.math.roundToInt

/**
 * Drifting tactical grid + faint CRT scanlines rendered with a pre-baked BitmapShader
 * and Matrix translation. Zero allocations in onDraw(); auto-pauses when hidden or FX off.
 */
class CyberGridBackgroundView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private var palette: CyberPalette = CyberPalette.NightCity
    private var fxEnabled: Boolean = true
    private var isWindowVisible: Boolean = true
    private var isResumed: Boolean = false

    private val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val scanlinePaint = Paint()
    private val driftMatrix = Matrix()
    private var gridShader: BitmapShader? = null
    private var tileSizePx: Int = (28f * resources.displayMetrics.density).roundToInt().coerceAtLeast(16)
    private var driftOffset: Float = 0f
    private var lastFrameNs: Long = 0L
    private var isTicking = false

    private val driftRunnable = object : Runnable {
        override fun run() {
            if (!shouldAnimate()) {
                isTicking = false
                return
            }
            val now = System.nanoTime()
            if (lastFrameNs != 0L) {
                val dtSec = ((now - lastFrameNs) / 1_000_000_000.0).toFloat().coerceIn(0f, 0.05f)
                driftOffset = (driftOffset + dtSec * 4.5f) % tileSizePx
                driftMatrix.setTranslate(driftOffset, driftOffset)
                gridShader?.setLocalMatrix(driftMatrix)
                invalidate()
            }
            lastFrameNs = now
            postOnAnimation(this)
        }
    }

    init {
        isClickable = false
        isFocusable = false
        rebuildShaders()
    }

    fun applyPalette(newPalette: CyberPalette) {
        palette = newPalette
        rebuildShaders()
        invalidate()
    }

    fun setFxEnabled(enabled: Boolean) {
        fxEnabled = enabled
        updateLoopState()
    }

    fun setHostActive(active: Boolean) {
        isResumed = active
        updateLoopState()
    }

    private fun rebuildShaders() {
        val gridBmp = Bitmap.createBitmap(tileSizePx, tileSizePx, Bitmap.Config.ARGB_8888)
        val gCanvas = Canvas(gridBmp)
        val linePaint = Paint().apply {
            color = palette.gridLine
            strokeWidth = 1f.coerceAtLeast(resources.displayMetrics.density * 0.7f)
        }
        gCanvas.drawLine(0f, 0f, tileSizePx.toFloat(), 0f, linePaint)
        gCanvas.drawLine(0f, 0f, 0f, tileSizePx.toFloat(), linePaint)
        gridShader = BitmapShader(gridBmp, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT).apply {
            setLocalMatrix(driftMatrix)
        }
        gridPaint.shader = gridShader

        val scanH = (4f * resources.displayMetrics.density).roundToInt().coerceAtLeast(3)
        val scanBmp = Bitmap.createBitmap(4, scanH, Bitmap.Config.ARGB_8888)
        val sCanvas = Canvas(scanBmp)
        val sp = Paint().apply { color = palette.scanline }
        sCanvas.drawRect(0f, 0f, 4f, 1f, sp)
        scanlinePaint.shader = BitmapShader(scanBmp, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT)
    }

    private fun shouldAnimate(): Boolean =
        CyberMotion.canAnimate(fxEnabled) && isWindowVisible && isResumed && isAttachedToWindow

    private fun updateLoopState() {
        if (shouldAnimate() && !isTicking) {
            isTicking = true
            lastFrameNs = 0L
            postOnAnimation(driftRunnable)
        } else if (!shouldAnimate()) {
            removeCallbacks(driftRunnable)
            isTicking = false
        }
    }

    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        isWindowVisible = visibility == VISIBLE
        updateLoopState()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        updateLoopState()
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(driftRunnable)
        isTicking = false
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        canvas.drawColor(palette.bg)
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), gridPaint)
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), scanlinePaint)
    }
}
