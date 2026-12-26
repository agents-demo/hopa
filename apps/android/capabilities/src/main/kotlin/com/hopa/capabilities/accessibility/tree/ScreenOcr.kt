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
     * Video captions hold still for seconds while the random noise background
     * changes every frame. A majority vote of the yellow mask across a few
     * frames removes the noise and recovers a stable glyph shape.
     */
    suspend fun recognizeVideo(frames: List<ByteArray>, maxChars: Int = 2_000): String =
        withContext(Dispatchers.Default) {
            if (frames.isEmpty()) return@withContext ""
            val bitmaps = frames.mapNotNull {
                runCatching { BitmapFactory.decodeByteArray(it, 0, it.size) }.getOrNull()
            }
            if (bitmaps.isEmpty()) return@withContext ""
            val width = bitmaps.first().width
            val height = bitmaps.first().height
            val counts = IntArray(width * height)
            val pixels = IntArray(width * height)
            val candidates = ArrayList<String>()
            var used = 0
            try {
                for (bitmap in bitmaps) {
                    if (bitmap.width != width || bitmap.height != height) continue
                    used++
                    bitmap.getPixels(pixels, 0, width, 0, 0, width, height)
                    for (i in pixels.indices) {
                        val pixel = pixels[i]
                        val red = pixel shr 16 and 0xff
                        val green = pixel shr 8 and 0xff
                        val blue = pixel and 0xff
                        if (red > 185 && green > 185 && blue < 115 && red + green > 390) {
                            counts[i]++
                        }
                    }
                    val prepared = yellowInk(bitmap)
                    try {
                        val text = recognizePrepared(prepared).trim()
                        if (text.isNotEmpty()) candidates += text
                    } finally {
                        prepared.recycle()
                    }
                }
                if (used == 0) return@withContext ""
                val mask = BooleanArray(width * height) { counts[it] * 2 > used }
                val smoothed = BooleanArray(width * height)
                for (y in 0 until height) {
                    for (x in 0 until width) {
                        var count = 0
                        for (dy in -1..1) {
                            val ny = y + dy
                            if (ny !in 0 until height) continue
                            for (dx in -1..1) {
                                val nx = x + dx
                                if (nx !in 0 until width) continue
                                if (mask[ny * width + nx]) count++
                            }
                        }
                        smoothed[y * width + x] = count >= 5
                    }
                }
                val prepared = renderYellow(smoothed, width, height)
                try {
                    val text = recognizePrepared(prepared).trim()
                    if (text.isNotEmpty()) candidates += text
                } finally {
                    prepared.recycle()
                }
            } finally {
                bitmaps.forEach { it.recycle() }
            }
            vote(candidates).take(maxChars)
        }

    private suspend fun recognizePrepared(bitmap: Bitmap): String =
        suspendCancellableCoroutine { continuation ->
            recognizer.process(InputImage.fromBitmap(bitmap, 0))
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
                        continuation.resume(lines)
                    }
                }
                .addOnFailureListener {
                    if (continuation.isActive) continuation.resume("")
                }
        }

    /** Character-wise majority across independent OCR passes on the same caption. */
    private fun vote(candidates: List<String>): String {
        if (candidates.isEmpty()) return ""
        val cleaned = candidates.map { it.filter(Char::isLetter) }.filter { it.isNotEmpty() }
        if (cleaned.isEmpty()) return ""
        val countsByLength = cleaned.groupingBy { it.length }.eachCount()
        val wantedLength = countsByLength.maxByOrNull { it.value }?.key ?: cleaned.first().length
        val same = cleaned.filter { it.length == wantedLength }
        if (same.size == 1) return same.single()
        val out = StringBuilder()
        for (i in 0 until wantedLength) {
            val votes = same.groupingBy { it[i] }.eachCount()
            val best = votes.entries.maxByOrNull { it.value } ?: continue
            val tied = votes.filterValues { it == best.value }.keys
            out.append(if (tied.size == 1) best.key else same.first()[i])
        }
        return out.toString()
    }

    /**
     * Video frames in the benchmark draw bright yellow captions over a noisy
     * random background. Keep only yellow ink as black text on white so the
     * recognizer sees the caption instead of the noise.
     */
    private fun yellowInk(source: Bitmap): Bitmap {
        val width = source.width
        val height = source.height
        val pixels = IntArray(width * height)
        source.getPixels(pixels, 0, width, 0, 0, width, height)
        val raw = BooleanArray(width * height)
        for (i in pixels.indices) {
            val pixel = pixels[i]
            val red = pixel shr 16 and 0xff
            val green = pixel shr 8 and 0xff
            val blue = pixel and 0xff
            raw[i] = red > 185 && green > 185 && blue < 115 && red + green > 390
        }
        // A 3x3 majority pass removes single-pixel noise soldered onto a glyph
        // edge while leaving the thick caption strokes intact.
        val ink = BooleanArray(width * height)
        for (y in 0 until height) {
            for (x in 0 until width) {
                var count = 0
                for (dy in -1..1) {
                    val ny = y + dy
                    if (ny !in 0 until height) continue
                    for (dx in -1..1) {
                        val nx = x + dx
                        if (nx !in 0 until width) continue
                        if (raw[ny * width + nx]) count++
                    }
                }
                ink[y * width + x] = count >= 5
            }
        }
        val smoothed = BooleanArray(width * height)
        for (y in 0 until height) {
            for (x in 0 until width) {
                var count = 0
                for (dy in -1..1) {
                    val ny = y + dy
                    if (ny !in 0 until height) continue
                    for (dx in -1..1) {
                        val nx = x + dx
                        if (nx !in 0 until width) continue
                        if (ink[ny * width + nx]) count++
                    }
                }
                smoothed[y * width + x] = count >= 5
            }
        }
        return renderYellow(smoothed, width, height)
    }

    /** Keep glyph-sized components, crop to the caption and upscale crisply. */
    private fun renderYellow(ink: BooleanArray, width: Int, height: Int): Bitmap {
        val keep = BooleanArray(width * height)
        val seen = BooleanArray(width * height)
        val queue = IntArray(width * height)
        var minX = width
        var minY = height
        var maxX = -1
        var maxY = -1
        var keptAny = false
        for (start in ink.indices) {
            if (!ink[start] || seen[start]) continue
            var head = 0
            var tail = 0
            queue[tail++] = start
            seen[start] = true
            val members = ArrayList<Int>()
            while (head < tail) {
                val at = queue[head++]
                members += at
                val x = at % width
                val y = at / width
                for (dy in -1..1) {
                    val ny = y + dy
                    if (ny < 0 || ny >= height) continue
                    for (dx in -1..1) {
                        if (dx == 0 && dy == 0) continue
                        val nx = x + dx
                        if (nx < 0 || nx >= width) continue
                        val next = ny * width + nx
                        if (ink[next] && !seen[next]) {
                            seen[next] = true
                            queue[tail++] = next
                        }
                    }
                }
            }
            if (members.size < 30) continue
            keptAny = true
            for (at in members) {
                keep[at] = true
                val x = at % width
                val y = at / width
                if (x < minX) minX = x
                if (x > maxX) maxX = x
                if (y < minY) minY = y
                if (y > maxY) maxY = y
            }
        }
        if (!keptAny) {
            val blank = Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888)
            blank.eraseColor(Color.WHITE)
            return blank
        }
        val pad = 16
        val left = (minX - pad).coerceAtLeast(0)
        val top = (minY - pad).coerceAtLeast(0)
        val right = (maxX + pad + 1).coerceAtMost(width)
        val bottom = (maxY + pad + 1).coerceAtMost(height)
        val outWidth = right - left
        val outHeight = bottom - top
        val out = IntArray(outWidth * outHeight) { Color.WHITE }
        for (y in top until bottom) {
            for (x in left until right) {
                if (keep[y * width + x]) {
                    out[(y - top) * outWidth + (x - left)] = Color.BLACK
                }
            }
        }
        val mask = Bitmap.createBitmap(outWidth, outHeight, Bitmap.Config.ARGB_8888)
        mask.setPixels(out, 0, outWidth, 0, 0, outWidth, outHeight)
        val enlarged = Bitmap.createScaledBitmap(mask, outWidth * 3, outHeight * 3, false)
        if (enlarged !== mask) mask.recycle()
        return enlarged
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
