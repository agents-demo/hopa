package com.hopa.capabilities.creative

import android.graphics.Bitmap

/**
 * The segmenter returns everything that looks like "a subject", which on a
 * desk shot includes the monitor and a stray cable. Before composing, the
 * cut-out is reduced to one blob, its edges are softened, and the transparent
 * margin is cropped away — otherwise the plate has a tiny object and a shadow
 * floating in the wrong place.
 */
object MattePolish {
    private const val ALPHA_FLOOR = 24

    /**
     * Keeps the blob nearest the middle; a desk shot has more than one candidate.
     */
    fun keepCentral(bitmap: Bitmap): Bitmap {
        val width = bitmap.width
        val height = bitmap.height
        val pixels = IntArray(width * height)
        bitmap.getPixels(pixels, 0, width, 0, 0, width, height)
        val alpha = ByteArray(pixels.size) { index -> (pixels[index] ushr 24).toByte() }
        val cleaned = AlphaMask.keepMostCentral(alpha, width, height, ALPHA_FLOOR)
        if (cleaned.contentEquals(alpha)) return bitmap
        for (index in pixels.indices) {
            pixels[index] = ((cleaned[index].toInt() and 0xFF) shl 24) or
                (pixels[index] and 0x00FFFFFF)
        }
        return Bitmap.createBitmap(pixels, width, height, Bitmap.Config.ARGB_8888)
    }

    /** Keeps only the largest opaque blob; used when centrality is not wanted. */
    fun keepLargest(bitmap: Bitmap): Bitmap {
        val width = bitmap.width
        val height = bitmap.height
        val pixels = IntArray(width * height)
        bitmap.getPixels(pixels, 0, width, 0, 0, width, height)
        val alpha = ByteArray(pixels.size) { index -> (pixels[index] ushr 24).toByte() }
        val cleaned = AlphaMask.keepLargest(alpha, width, height, ALPHA_FLOOR)
        if (cleaned.contentEquals(alpha)) return bitmap
        for (index in pixels.indices) {
            pixels[index] = ((cleaned[index].toInt() and 0xFF) shl 24) or
                (pixels[index] and 0x00FFFFFF)
        }
        return Bitmap.createBitmap(pixels, width, height, Bitmap.Config.ARGB_8888)
    }

    /** One-pixel feather so the edge is not a hard sticker line. */
    fun feather(bitmap: Bitmap, radius: Int = 1): Bitmap {
        val width = bitmap.width
        val height = bitmap.height
        val pixels = IntArray(width * height)
        bitmap.getPixels(pixels, 0, width, 0, 0, width, height)
        val alpha = ByteArray(pixels.size) { index -> (pixels[index] ushr 24).toByte() }
        val soft = AlphaMask.feather(alpha, width, height, radius)
        for (index in pixels.indices) {
            pixels[index] = ((soft[index].toInt() and 0xFF) shl 24) or
                (pixels[index] and 0x00FFFFFF)
        }
        return Bitmap.createBitmap(pixels, width, height, Bitmap.Config.ARGB_8888)
    }

    /** Crops the transparent margin, keeping a hair of padding around the subject. */
    fun trim(bitmap: Bitmap, paddingFraction: Float = 0.02f): Bitmap {
        val width = bitmap.width
        val height = bitmap.height
        val pixels = IntArray(width * height)
        bitmap.getPixels(pixels, 0, width, 0, 0, width, height)
        var left = width
        var top = height
        var right = -1
        var bottom = -1
        for (y in 0 until height) {
            val row = y * width
            for (x in 0 until width) {
                if ((pixels[row + x] ushr 24) <= ALPHA_FLOOR) continue
                if (x < left) left = x
                if (x > right) right = x
                if (y < top) top = y
                if (y > bottom) bottom = y
            }
        }
        if (right < left || bottom < top) return bitmap
        val pad = (maxOf(right - left, bottom - top) * paddingFraction).toInt().coerceAtLeast(1)
        val leftOut = (left - pad).coerceAtLeast(0)
        val topOut = (top - pad).coerceAtLeast(0)
        val rightOut = (right + pad).coerceAtMost(width - 1)
        val bottomOut = (bottom + pad).coerceAtMost(height - 1)
        val croppedWidth = rightOut - leftOut + 1
        val croppedHeight = bottomOut - topOut + 1
        if (croppedWidth == width && croppedHeight == height) return bitmap
        return Bitmap.createBitmap(bitmap, leftOut, topOut, croppedWidth, croppedHeight)
    }

    /** The whole tidy-up, in the order the plate needs it. */
    fun polish(bitmap: Bitmap): Bitmap = trim(feather(keepCentral(bitmap)))

    /** True when anything is actually visible; an empty cut-out must not ship. */
    fun hasOpaque(bitmap: Bitmap, threshold: Int = ALPHA_FLOOR): Boolean {
        val width = bitmap.width
        val height = bitmap.height
        val step = 4
        var y = 0
        while (y < height) {
            var x = 0
            while (x < width) {
                if ((bitmap.getPixel(x, y) ushr 24) > threshold) return true
                x += step
            }
            y += step
        }
        return false
    }
}
