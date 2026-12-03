package com.whitewolf.ggsound

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale
import kotlin.math.abs

object AudioProtocol {
    const val STREAM_MAGIC: Int = 0x4C415333
    const val HEADER_SIZE: Int = 16
    const val MAX_CHUNK_SIZE: Int = 1024 * 1024

    data class StreamHeader(
        val sampleRate: Int,
        val channels: Int,
        val bitsPerSample: Int,
        val isFloat: Boolean,
        val blockAlign: Int
    ) {
        fun formatSummary(): String {
            val khz = sampleRate / 1000.0
            val khzStr = if (khz % 1.0 == 0.0) "${khz.toInt()}" else String.format(Locale.US, "%.1f", khz)
            val enc = if (isFloat) "Float" else "PCM"
            return "$khzStr kHz • $bitsPerSample-bit $enc • ${channels}ch"
        }
    }

    fun buildHeader(sampleRate: Int, channels: Int, bitsPerSample: Int, isFloat: Boolean): ByteArray {
        val formatField = bitsPerSample or (if (isFloat) 0x8000 else 0)
        val blockAlign = channels * (bitsPerSample / 8)
        val buf = ByteBuffer.allocate(HEADER_SIZE).order(ByteOrder.LITTLE_ENDIAN)
        buf.putInt(STREAM_MAGIC)
        buf.putInt(sampleRate)
        buf.putShort(channels.toShort())
        buf.putShort(formatField.toShort())
        buf.putInt(blockAlign)
        return buf.array()
    }

    fun parseHeader(bytes: ByteArray): StreamHeader {
        require(bytes.size >= HEADER_SIZE) { "هدر ناقص است." }
        val buf = ByteBuffer.wrap(bytes, 0, HEADER_SIZE).order(ByteOrder.LITTLE_ENDIAN)
        val magic = buf.int
        if (magic != STREAM_MAGIC) {
            throw IllegalArgumentException("پروتکل فرستنده نامعتبر است.")
        }
        val sampleRate = buf.int
        val channels = buf.short.toInt() and 0xFFFF
        val formatField = buf.short.toInt() and 0xFFFF
        val blockAlign = buf.int

        val isFloat = (formatField and 0x8000) != 0
        val bitsPerSample = formatField and 0x7FFF

        if (sampleRate <= 0 || channels !in 1..8 || bitsPerSample !in listOf(16, 24, 32)) {
            throw IllegalArgumentException("فرمت صوتی دریافتی پشتیبانی نمی‌شود.")
        }

        return StreamHeader(sampleRate, channels, bitsPerSample, isFloat, blockAlign)
    }

    fun writeIntLE(dest: ByteArray, offset: Int, value: Int) {
        dest[offset] = (value and 0xFF).toByte()
        dest[offset + 1] = ((value ushr 8) and 0xFF).toByte()
        dest[offset + 2] = ((value ushr 16) and 0xFF).toByte()
        dest[offset + 3] = ((value ushr 24) and 0xFF).toByte()
    }

    fun readIntLE(src: ByteArray, offset: Int = 0): Int {
        return (src[offset].toInt() and 0xFF) or
                ((src[offset + 1].toInt() and 0xFF) shl 8) or
                ((src[offset + 2].toInt() and 0xFF) shl 16) or
                ((src[offset + 3].toInt() and 0xFF) shl 24)
    }

    /**
     * Converts raw incoming Little-Endian audio bytes into normalized Float32 samples [-1f, 1f].
     * Returns the number of float samples written to [outFloats].
     */
    fun decodeToFloat(
        src: ByteArray,
        length: Int,
        bitsPerSample: Int,
        isFloat: Boolean,
        outFloats: FloatArray
    ): Int {
        var count = 0
        if (isFloat && bitsPerSample == 32) {
            var i = 0
            while (i + 3 < length) {
                val bits = readIntLE(src, i)
                outFloats[count++] = java.lang.Float.intBitsToFloat(bits)
                i += 4
            }
        } else if (bitsPerSample == 16) {
            var i = 0
            while (i + 1 < length) {
                val lo = src[i].toInt() and 0xFF
                val hi = src[i + 1].toInt()
                val sample = ((hi shl 8) or lo).toShort()
                outFloats[count++] = sample / 32768f
                i += 2
            }
        } else if (bitsPerSample == 24) {
            var i = 0
            while (i + 2 < length) {
                val b0 = src[i].toInt() and 0xFF
                val b1 = src[i + 1].toInt() and 0xFF
                val b2 = src[i + 2].toInt()
                val sample = (b2 shl 16) or (b1 shl 8) or b0
                outFloats[count++] = sample / 8388608f
                i += 3
            }
        } else if (!isFloat && bitsPerSample == 32) {
            var i = 0
            while (i + 3 < length) {
                val sample = readIntLE(src, i)
                outFloats[count++] = sample / 2147483648f
                i += 4
            }
        }
        return count
    }

    fun calculatePeakFloat(samples: FloatArray, count: Int): Float {
        var peak = 0f
        for (i in 0 until count) {
            val a = abs(samples[i])
            if (a > peak) peak = a
        }
        return peak
    }

    fun calculatePeakPcm16(bytes: ByteArray, length: Int): Float {
        var peak = 0f
        var i = 0
        while (i + 1 < length) {
            val lo = bytes[i].toInt() and 0xFF
            val hi = bytes[i + 1].toInt()
            val sample = ((hi shl 8) or lo).toShort()
            val a = abs(sample / 32768f)
            if (a > peak) peak = a
            i += 2
        }
        return peak
    }
}
