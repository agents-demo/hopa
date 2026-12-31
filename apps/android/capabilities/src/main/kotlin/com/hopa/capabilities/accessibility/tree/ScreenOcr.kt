package com.hopa.capabilities.accessibility.tree

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlin.coroutines.resume

/**
 * On-device text recognition for screens whose accessibility tree carries no
 * labels: canvases, games, some Flutter/Compose surfaces. The model runs
 * locally, so the pixels never leave the phone.
 */
object ScreenOcr {

    private const val OCR_MAX_EDGE = 3_600
    private const val OCR_MAX_UPSCALE = 1.6f

    private val recognizer by lazy {
        TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
    }

    /** Recognised text, capped, or an empty string when there is nothing. */
    suspend fun recognize(jpeg: ByteArray, maxChars: Int = 2_000): String =
        withContext(Dispatchers.Default) {
            val bitmap = BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size)
                ?: return@withContext ""
            val scaled = upscale(bitmap)
            try {
                suspendCancellableCoroutine { continuation ->
                    recognizer.process(InputImage.fromBitmap(scaled, 0))
                        .addOnSuccessListener { result ->
                            if (continuation.isActive) {
                                continuation.resume(result.text.take(maxChars))
                            }
                        }
                        .addOnFailureListener {
                            if (continuation.isActive) {
                                continuation.resume("")
                            }
                        }
                }
            } finally {
                if (scaled !== bitmap) scaled.recycle()
                bitmap.recycle()
            }
        }

    /**
     * Photos opened in a viewer are often scaled down to fit a phone screen;
     * a larger frame gives ML Kit the glyph edges it needs for small digits
     * such as the last cent of an amount. Cap the long edge so memory stays
     * modest.
     */
    private fun upscale(bitmap: Bitmap): Bitmap {
        val longest = maxOf(bitmap.width, bitmap.height)
        if (longest <= 0 || longest >= OCR_MAX_EDGE) return bitmap
        val scale = minOf(OCR_MAX_EDGE.toFloat() / longest, OCR_MAX_UPSCALE)
        val width = (bitmap.width * scale).toInt().coerceAtLeast(1)
        val height = (bitmap.height * scale).toInt().coerceAtLeast(1)
        return runCatching { Bitmap.createScaledBitmap(bitmap, width, height, true) }
            .getOrDefault(bitmap)
    }

    /**
     * True when the frame is almost uniformly black. Some devices hand back a
     * black bitmap for a `FLAG_SECURE` window instead of an error; such a frame
     * would reach a model as "a screen with nothing on it", so it is refused.
     * Only the central area is sampled: the status and navigation bars may
     * still be drawn.
     */
    fun isBlank(jpeg: ByteArray): Boolean {
        val bitmap = BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size) ?: return true
        val left = bitmap.width / 10
        val right = bitmap.width - left
        val top = bitmap.height / 10
        val bottom = bitmap.height - top
        var bright = 0
        var total = 0
        var y = top
        while (y < bottom) {
            var x = left
            while (x < right) {
                val pixel = bitmap.getPixel(x, y)
                val red = pixel shr 16 and 0xff
                val green = pixel shr 8 and 0xff
                val blue = pixel and 0xff
                val luminance = (red * 299 + green * 587 + blue * 114) / 1000
                if (luminance > 24) {
                    bright++
                }
                total++
                x += 8
            }
            y += 8
        }
        bitmap.recycle()
        return total > 0 && bright * 1000 < total
    }
}
