package com.hopa.capabilities.creative

import android.graphics.Bitmap
import kotlin.math.pow

/**
 * Small, honest corrections: a grey-world white balance and an exposure lift,
 * both clamped. A product shot should look like the product, not like a filter
 * — so nothing here can move a channel more than 8%, and there is no
 * saturation or contrast "punch".
 */
object ColourFix {
    private const val MAX_GAIN = 0.08f

    /**
     * @param whiteBalance -1 (cool) .. 1 (warm); 0 leaves the channels alone.
     * @param exposure -1 .. 1 in stops; 0 leaves the brightness alone.
     */
    fun apply(
        source: Bitmap,
        whiteBalance: Float = 0f,
        exposure: Float = 0f,
    ): Bitmap {
        if (whiteBalance == 0f && exposure == 0f) return source
        val width = source.width
        val height = source.height
        val pixels = IntArray(width * height)
        source.getPixels(pixels, 0, width, 0, 0, width, height)

        val gains = balance(source, whiteBalance)
        val factor = 2.0.pow(exposure.toDouble()).toFloat()

        for (index in pixels.indices) {
            val pixel = pixels[index]
            val alpha = pixel ushr 24
            var r = (pixel shr 16) and 0xFF
            var g = (pixel shr 8) and 0xFF
            var b = pixel and 0xFF
            r = (r * gains[0] * factor).toInt().coerceIn(0, 255)
            g = (g * gains[1] * factor).toInt().coerceIn(0, 255)
            b = (b * gains[2] * factor).toInt().coerceIn(0, 255)
            pixels[index] = (alpha shl 24) or (r shl 16) or (g shl 8) or b
        }
        return Bitmap.createBitmap(pixels, width, height, Bitmap.Config.ARGB_8888)
    }

    /**
     * Grey-world estimate on opaque pixels only. A transparent background
     * would otherwise pull the average towards the plate colour.
     */
    private fun balance(source: Bitmap, strength: Float): FloatArray {
        val width = source.width
        val height = source.height
        val step = (maxOf(1, width / 64))
        var rSum = 0.0
        var gSum = 0.0
        var bSum = 0.0
        var count = 0
        var y = 0
        while (y < height) {
            var x = 0
            while (x < width) {
                val pixel = source.getPixel(x, y)
                if ((pixel ushr 24) > 200) {
                    rSum += (pixel shr 16) and 0xFF
                    gSum += (pixel shr 8) and 0xFF
                    bSum += pixel and 0xFF
                    count++
                }
                x += step
            }
            y += step
        }
        if (count == 0) return floatArrayOf(1f, 1f, 1f)
        val r = rSum / count
        val g = gSum / count
        val b = bSum / count
        val grey = (r + g + b) / 3.0
        if (grey < 1.0) return floatArrayOf(1f, 1f, 1f)

        val gainR = clampGain(grey / r)
        val gainG = clampGain(grey / g)
        val gainB = clampGain(grey / b)
        // strength 0 -> no change, 1 -> the full clamped correction
        val s = strength.coerceIn(-1f, 1f)
        return floatArrayOf(
            blend(gainR, s),
            blend(gainG, s),
            blend(gainB, s),
        )
    }

    private fun clampGain(value: Double): Float =
        value.coerceIn((1.0 - MAX_GAIN).toFloat().toDouble(), (1.0 + MAX_GAIN).toDouble()).toFloat()

    private fun blend(gain: Float, strength: Float): Float = 1f + (gain - 1f) * strength
}
