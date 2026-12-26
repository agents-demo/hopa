package com.hopa.capabilities.accessibility.tree

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import kotlin.coroutines.resume

/**
 * On-device text recognition for screens whose accessibility tree carries no
 * labels: canvases, games, some Flutter/Compose surfaces. The model runs
 * locally, so the pixels never leave the phone; the caller redacts the result
 * with the same rules the tree uses.
 */
object ScreenOcr {

    private const val OCR_MAX_EDGE = 3_600
    private const val OCR_MAX_UPSCALE = 1.6f

    private val recognizer by lazy {
        TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
    }

    /** One recognised line and where it sits in the image. */
    data class OcrBlock(
        val text: String,
        val left: Int,
        val top: Int,
        val right: Int,
        val bottom: Int,
    )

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
                                val lines = result.textBlocks
                                    .flatMap { it.lines }
                                    .sortedWith(
                                        compareBy(
                                            { it.boundingBox?.top ?: 0 },
                                            { it.boundingBox?.left ?: 0 },
                                        ),
                                    )
                                    .joinToString("\n") { it.text }
                                continuation.resume(lines.take(maxChars))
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
     * Black out every block whose text the redactor would change. Returns the
     * original bytes when there is nothing sensitive, and null when recognition
     * failed: an unredacted frame must never be sent to a model.
     */
    suspend fun redact(jpeg: ByteArray, redactText: (String) -> String): ByteArray? =
        withContext(Dispatchers.Default) {
            val found = blocks(jpeg) ?: return@withContext null
            if (found.isEmpty()) {
                return@withContext jpeg
            }
            val bitmap = BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size)
                ?.copy(Bitmap.Config.ARGB_8888, true)
                ?: return@withContext null
            val canvas = Canvas(bitmap)
            val paint = Paint().apply {
                color = Color.BLACK
                style = Paint.Style.FILL
            }
            var masked = false
            for (block in found) {
                if (redactText(block.text) == block.text) {
                    continue
                }
                canvas.drawRect(
                    block.left.toFloat(),
                    block.top.toFloat(),
                    block.right.toFloat(),
                    block.bottom.toFloat(),
                    paint,
                )
                masked = true
            }
            val output = if (masked) {
                ByteArrayOutputStream().also {
                    bitmap.compress(Bitmap.CompressFormat.JPEG, 88, it)
                }.toByteArray()
            } else {
                jpeg
            }
            bitmap.recycle()
            output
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

    /** Null when recognition failed; an empty list when the image has no text. */
    private suspend fun blocks(jpeg: ByteArray): List<OcrBlock>? =
        withContext(Dispatchers.Default) {
            val bitmap = BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size)
                ?: return@withContext null
            try {
                suspendCancellableCoroutine { continuation ->
                    recognizer.process(InputImage.fromBitmap(bitmap, 0))
                        .addOnSuccessListener { result ->
                            if (continuation.isActive) {
                                continuation.resume(
                                    result.textBlocks.mapNotNull { block ->
                                        val box = block.boundingBox ?: return@mapNotNull null
                                        OcrBlock(
                                            text = block.text,
                                            left = box.left,
                                            top = box.top,
                                            right = box.right,
                                            bottom = box.bottom,
                                        )
                                    },
                                )
                            }
                        }
                        .addOnFailureListener {
                            if (continuation.isActive) {
                                continuation.resume(null)
                            }
                        }
                }
            } finally {
                bitmap.recycle()
            }
        }
}
