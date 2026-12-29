package com.hopa.agent.decision.hybrid

import java.lang.Math.rint
import kotlin.math.max
import kotlin.math.sqrt

/**
 * Pure-Kotlin port of `hopa/integrations/androidworld/mai_ui_fallback.py:compute_tile_target`.
 *
 * Computes a patch-aligned `(width, height)` target keeping total pixel count
 * within `[minPixels, maxPixels]` while preserving aspect ratio for Qwen-VL /
 * Holo / MAI-UI vision encoders (default `256..768` tiles of `32x32`).
 */
object HybridImageTiles {
    const val DEFAULT_PATCH_ALIGN = 32
    const val DEFAULT_MIN_PIXELS = 256 * DEFAULT_PATCH_ALIGN * DEFAULT_PATCH_ALIGN
    const val DEFAULT_MAX_PIXELS = 768 * DEFAULT_PATCH_ALIGN * DEFAULT_PATCH_ALIGN
    const val DEFAULT_JPEG_QUALITY = 88

    fun computeTileTarget(
        width: Int,
        height: Int,
        minPixels: Int = DEFAULT_MIN_PIXELS,
        maxPixels: Int = DEFAULT_MAX_PIXELS,
        patchAlign: Int = DEFAULT_PATCH_ALIGN,
    ): Pair<Int, Int> {
        require(width > 0 && height > 0) { "invalid dimensions ${width}x$height" }
        val align = max(1, patchAlign)
        val total = width.toDouble() * height.toDouble()
        var sw = width.toDouble()
        var sh = height.toDouble()
        if (maxPixels > 0 && total > maxPixels) {
            val scale = sqrt(maxPixels.toDouble() / total)
            sw *= scale
            sh *= scale
        } else if (minPixels > 0 && total < minPixels) {
            val scale = sqrt(minPixels.toDouble() / total)
            sw *= scale
            sh *= scale
        }
        // rint matches Python's round-half-to-even for exact parity with mai_ui_fallback.py.
        var ow = max(align, rint(sw / align).toInt() * align)
        var oh = max(align, rint(sh / align).toInt() * align)
        while (maxPixels > 0 && ow.toLong() * oh.toLong() > maxPixels.toLong() && (ow > align || oh > align)) {
            if (ow >= oh && ow > align) {
                ow = max(align, ow - align)
            } else if (oh > align) {
                oh = max(align, oh - align)
            } else {
                break
            }
        }
        return ow to oh
    }
}
