package com.glassmirror

import android.graphics.Bitmap
import android.graphics.Color

object Dither {
    private const val S = Proto.ART_W

    /** Center-crops to a square, scales to 48x48, auto-levels, then dithers/thresholds to 1 bit. */
    fun process(input: Bitmap, dither: Boolean, invert: Boolean): ArtResult {
        val src = if (input.config == Bitmap.Config.HARDWARE) input.copy(Bitmap.Config.ARGB_8888, false) else input
        val side = minOf(src.width, src.height)
        val crop = Bitmap.createBitmap(src, (src.width - side) / 2, (src.height - side) / 2, side, side)
        val scaled = Bitmap.createScaledBitmap(crop, S, S, true)

        val px = IntArray(S * S)
        scaled.getPixels(px, 0, S, 0, 0, S, S)
        val lum = FloatArray(S * S) { i ->
            val c = px[i]
            0.299f * Color.red(c) + 0.587f * Color.green(c) + 0.114f * Color.blue(c)
        }

        // auto-levels so dark or washed-out covers still use the full range
        var lo = 255f
        var hi = 0f
        for (v in lum) {
            if (v < lo) lo = v
            if (v > hi) hi = v
        }
        if (hi - lo > 8f) {
            for (i in lum.indices) lum[i] = (lum[i] - lo) / (hi - lo) * 255f
        }

        val on = BooleanArray(S * S)
        for (y in 0 until S) {
            for (x in 0 until S) {
                val i = y * S + x
                val old = lum[i]
                val lit = old >= 128f
                on[i] = lit
                if (dither) {
                    val err = old - (if (lit) 255f else 0f)
                    if (x + 1 < S) lum[i + 1] += err * 7f / 16f
                    if (y + 1 < S) {
                        if (x > 0) lum[i + S - 1] += err * 3f / 16f
                        lum[i + S] += err * 5f / 16f
                        if (x + 1 < S) lum[i + S + 1] += err * 1f / 16f
                    }
                }
            }
        }

        val bytes = ByteArray(Proto.ART_BYTES)
        val preview = Bitmap.createBitmap(S, S, Bitmap.Config.ARGB_8888)
        for (y in 0 until S) {
            for (x in 0 until S) {
                val lit = on[y * S + x] != invert
                if (lit) {
                    val idx = y * (S / 8) + (x shr 3)
                    bytes[idx] = (bytes[idx].toInt() or (1 shl (x and 7))).toByte()
                }
                preview.setPixel(x, y, if (lit) 0xFFE6F6FF.toInt() else 0xFF000000.toInt())
            }
        }
        return ArtResult(bytes, preview)
    }
}
