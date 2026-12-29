package com.hopa.app.hybrid

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import com.hopa.agent.decision.hybrid.HybridImageTiles
import java.io.ByteArrayOutputStream

/**
 * Tile-target screenshot preprocessor for both local JNI (`libhopa_vlm.so`) and
 * eval-only HTTP CUDA (`llama-server`) Hybrid VLM calls.
 *
 * Mirrors `hopa/integrations/androidworld/mai_ui_fallback.py:preprocess_screenshot`:
 * resizes to a `32px`-aligned pixel budget (`256..768` tiles) and re-encodes as
 * JPEG q88. On decode/resize error, falls back safely to the raw input bytes so
 * a corrupt/stub frame never crashes a step.
 */
object HybridImagePreprocessor {

    data class Result(
        val bytes: ByteArray,
        val preMs: Long,
        val origW: Int,
        val origH: Int,
        val targetW: Int,
        val targetH: Int,
        val origBytes: Int,
        val scaled: Boolean,
    ) {
        fun logSummary(): String =
            "imgOrig=${origW}x${origH} imgScaled=${targetW}x${targetH} rawBytes=$origBytes imgBytes=${bytes.size} preMs=$preMs"
    }

    fun preprocess(
        rawBytes: ByteArray,
        minPixels: Int = HybridImageTiles.DEFAULT_MIN_PIXELS,
        maxPixels: Int = HybridImageTiles.DEFAULT_MAX_PIXELS,
        patchAlign: Int = HybridImageTiles.DEFAULT_PATCH_ALIGN,
        jpegQuality: Int = HybridImageTiles.DEFAULT_JPEG_QUALITY,
    ): Result {
        val t0 = System.currentTimeMillis()
        if (rawBytes.isEmpty()) {
            return Result(rawBytes, 0L, 0, 0, 0, 0, 0, false)
        }
        return runCatching {
            val decoded = BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.size)
                ?: return Result(rawBytes, System.currentTimeMillis() - t0, 0, 0, 0, 0, rawBytes.size, false)
            val origW = decoded.width
            val origH = decoded.height
            val (targetW, targetH) = HybridImageTiles.computeTileTarget(
                width = origW,
                height = origH,
                minPixels = minPixels,
                maxPixels = maxPixels,
                patchAlign = patchAlign,
            )
            val wasScaled = targetW != origW || targetH != origH
            val outBitmap = if (wasScaled) {
                Bitmap.createScaledBitmap(decoded, targetW, targetH, true)
            } else {
                decoded
            }
            val buf = ByteArrayOutputStream(rawBytes.size / 2 + 1024)
            outBitmap.compress(Bitmap.CompressFormat.JPEG, jpegQuality, buf)
            if (outBitmap !== decoded) outBitmap.recycle()
            decoded.recycle()
            Result(
                bytes = buf.toByteArray(),
                preMs = System.currentTimeMillis() - t0,
                origW = origW,
                origH = origH,
                targetW = targetW,
                targetH = targetH,
                origBytes = rawBytes.size,
                scaled = wasScaled,
            )
        }.getOrElse {
            Result(rawBytes, System.currentTimeMillis() - t0, 0, 0, 0, 0, rawBytes.size, false)
        }
    }
}
