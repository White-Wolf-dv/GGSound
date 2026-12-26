package com.whitewolf.ggsound.ui

import android.animation.ValueAnimator
import android.view.View
import android.view.animation.DecelerateInterpolator
import android.view.animation.Interpolator
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * GPU-friendly RenderNode motion helper for GGSound Android.
 * Strictly animates translationX/Y, scaleX/Y, rotation, and alpha (never layoutParams).
 * Honors both system reduced-motion settings and the manual Sandevistan FX toggle.
 */
object CyberMotion {

    private val snapEase = DecelerateInterpolator(2.2f)
    private val crispSpring = SpringInterpolator(dampingRatio = 0.82f, frequency = 15f)
    private val popSpring = SpringInterpolator(dampingRatio = 0.62f, frequency = 18f)

    fun canAnimate(fxEnabled: Boolean): Boolean =
        fxEnabled && ValueAnimator.areAnimatorsEnabled()

    fun revealPanel(view: View, fxEnabled: Boolean, fromYDp: Float = 10f, durationMs: Long = 260L) {
        view.animate().cancel()
        if (!canAnimate(fxEnabled)) {
            view.alpha = 1f
            view.translationY = 0f
            return
        }
        val fromPx = fromYDp * view.resources.displayMetrics.density
        view.alpha = 0f
        view.translationY = fromPx
        view.animate()
            .alpha(1f)
            .translationY(0f)
            .setDuration(durationMs)
            .setInterpolator(crispSpring)
            .withLayer()
            .start()
    }

    fun pop(view: View, fxEnabled: Boolean, peakScale: Float = 1.07f, durationMs: Long = 190L) {
        if (!canAnimate(fxEnabled)) return
        view.animate().cancel()
        view.scaleX = peakScale
        view.scaleY = peakScale
        view.animate()
            .scaleX(1f)
            .scaleY(1f)
            .setDuration(durationMs)
            .setInterpolator(popSpring)
            .withLayer()
            .start()
    }

    fun rotateTo(view: View, targetDegrees: Float, fxEnabled: Boolean, durationMs: Long = 210L) {
        view.animate().cancel()
        if (!canAnimate(fxEnabled)) {
            view.rotation = targetDegrees
            return
        }
        view.animate()
            .rotation(targetDegrees)
            .setDuration(durationMs)
            .setInterpolator(crispSpring)
            .withLayer()
            .start()
    }

    fun glitchTitle(baseTitle: View, cyanGhost: View, crimsonGhost: View, fxEnabled: Boolean) {
        baseTitle.animate().cancel()
        cyanGhost.animate().cancel()
        crimsonGhost.animate().cancel()

        if (!canAnimate(fxEnabled)) {
            baseTitle.translationX = 0f
            cyanGhost.alpha = 0f
            crimsonGhost.alpha = 0f
            return
        }

        val dp = baseTitle.resources.displayMetrics.density
        cyanGhost.alpha = 0.9f
        cyanGhost.translationX = -3.5f * dp
        cyanGhost.animate()
            .translationX(2.5f * dp)
            .alpha(0.65f)
            .setDuration(90L)
            .setInterpolator(snapEase)
            .withEndAction {
                cyanGhost.animate()
                    .translationX(0f)
                    .alpha(0f)
                    .setDuration(190L)
                    .setInterpolator(snapEase)
                    .start()
            }
            .start()

        crimsonGhost.alpha = 0.85f
        crimsonGhost.translationX = 3.5f * dp
        crimsonGhost.animate()
            .translationX(-2f * dp)
            .alpha(0.55f)
            .setDuration(105L)
            .setInterpolator(snapEase)
            .withEndAction {
                crimsonGhost.animate()
                    .translationX(0f)
                    .alpha(0f)
                    .setDuration(180L)
                    .setInterpolator(snapEase)
                    .start()
            }
            .start()

        baseTitle.translationX = -1.5f * dp
        baseTitle.animate()
            .translationX(0f)
            .setDuration(210L)
            .setInterpolator(crispSpring)
            .start()
    }
}

class SpringInterpolator(
    private val dampingRatio: Float = 0.82f,
    private val frequency: Float = 15f
) : Interpolator {
    override fun getInterpolation(t: Float): Float {
        if (t <= 0f) return 0f
        if (t >= 1f) return 1f
        val z = dampingRatio.coerceIn(0.15f, 1.0f)
        val w = frequency.coerceAtLeast(4f)
        return if (z < 0.999f) {
            val wd = w * sqrt(1f - z * z)
            val env = exp((-z * w * t).toDouble()).toFloat()
            val value = 1f - env * (cos(wd * t) + (z * w / wd) * sin(wd * t))
            val tail = if (t > 0.85f) (t - 0.85f) / 0.15f else 0f
            value + (1f - value) * tail * tail
        } else {
            val env = exp((-w * t).toDouble()).toFloat()
            1f - env * (1f + w * t)
        }
    }
}
