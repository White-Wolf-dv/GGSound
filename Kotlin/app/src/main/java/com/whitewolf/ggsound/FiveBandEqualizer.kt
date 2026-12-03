package com.whitewolf.ggsound

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.tanh

/**
 * Exact Kotlin port of Windows GGSound's EqualizerSampleProvider (5-band RBJ Peaking EQ + Tanh soft limiter).
 */
class FiveBandEqualizer(
    private val sampleRate: Int,
    private val channels: Int,
    initialGainsDb: FloatArray,
    @Volatile var isEnabled: Boolean
) {
    companion object {
        val BAND_FREQUENCIES = floatArrayOf(60f, 230f, 910f, 3600f, 14000f)
        private const val DEFAULT_Q = 1.0f

        fun presetGains(name: String): FloatArray = when (name) {
            "Bass" -> floatArrayOf(7f, 4f, 0f, -1f, 0f)
            "Vocal" -> floatArrayOf(-2f, 1f, 5f, 4f, 1f)
            "Rock" -> floatArrayOf(5f, 2f, -1f, 3f, 5f)
            "Treble" -> floatArrayOf(-1f, 0f, 1f, 5f, 7f)
            else -> floatArrayOf(0f, 0f, 0f, 0f, 0f)
        }
    }

    private val gainsDb = FloatArray(BAND_FREQUENCIES.size)
    private val filters = Array(channels) { Array(BAND_FREQUENCIES.size) { PeakingFilter() } }
    @Volatile
    private var dirty = true

    init {
        for (b in BAND_FREQUENCIES.indices) {
            gainsDb[b] = if (b < initialGainsDb.size) initialGainsDb[b].coerceIn(-12f, 12f) else 0f
        }
        updateCoefficients()
    }

    fun setBandGain(bandIndex: Int, gainDb: Float) {
        if (bandIndex !in gainsDb.indices) return
        gainsDb[bandIndex] = gainDb.coerceIn(-12f, 12f)
        dirty = true
    }

    fun setAllGains(newGains: FloatArray) {
        for (i in gainsDb.indices) {
            if (i < newGains.size) {
                gainsDb[i] = newGains[i].coerceIn(-12f, 12f)
            }
        }
        dirty = true
    }

    private fun updateCoefficients() {
        val nyquist = sampleRate * 0.48f
        for (b in BAND_FREQUENCIES.indices) {
            val freq = min(BAND_FREQUENCIES[b], nyquist)
            val gain = gainsDb[b]
            for (ch in 0 until channels) {
                filters[ch][b].configure(sampleRate.toFloat(), freq, DEFAULT_Q, gain)
            }
        }
        dirty = false
    }

    fun processInPlace(buffer: FloatArray, count: Int) {
        if (dirty) updateCoefficients()
        if (!isEnabled) return

        val bandCount = BAND_FREQUENCIES.size
        for (i in 0 until count) {
            val ch = i % channels
            var sample = buffer[i]
            val chFilters = filters[ch]
            for (b in 0 until bandCount) {
                sample = chFilters[b].transform(sample)
            }
            if (sample > 1f || sample < -1f) {
                sample = tanh(sample.toDouble()).toFloat()
            }
            buffer[i] = sample
        }
    }

    private class PeakingFilter {
        private var b0 = 1f
        private var b1 = 0f
        private var b2 = 0f
        private var a1 = 0f
        private var a2 = 0f
        private var z1 = 0f
        private var z2 = 0f

        fun configure(sampleRate: Float, freq: Float, q: Float, gainDb: Float) {
            if (abs(gainDb) < 0.05f) {
                b0 = 1f; b1 = 0f; b2 = 0f; a1 = 0f; a2 = 0f
                return
            }
            val a = 10.0.pow((gainDb / 40f).toDouble()).toFloat()
            val w0 = (2.0 * PI * freq / sampleRate).toFloat()
            val cosW0 = cos(w0.toDouble()).toFloat()
            val sinW0 = sin(w0.toDouble()).toFloat()
            val alpha = sinW0 / (2f * q)

            val tb0 = 1f + alpha * a
            val tb1 = -2f * cosW0
            val tb2 = 1f - alpha * a
            val ta0 = 1f + alpha / a
            val ta1 = -2f * cosW0
            val ta2 = 1f - alpha / a

            val invA0 = 1f / ta0
            b0 = tb0 * invA0
            b1 = tb1 * invA0
            b2 = tb2 * invA0
            a1 = ta1 * invA0
            a2 = ta2 * invA0
        }

        fun transform(input: Float): Float {
            val output = b0 * input + z1
            z1 = b1 * input - a1 * output + z2
            z2 = b2 * input - a2 * output
            return output
        }
    }
}
