package com.hopa.capabilities.creative

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.exifinterface.media.ExifInterface
import com.google.android.gms.tasks.Task
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.segmentation.subject.SubjectSegmentation
import com.google.mlkit.vision.segmentation.subject.SubjectSegmenterOptions
import java.io.File
import java.io.FileOutputStream
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.coroutines.suspendCoroutine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Turns a photo of an object into a clean square shot on a plain plate. The
 * cut-out comes from the on-device subject segmenter, which is why nothing
 * here needs a network.
 *
 * The engine is the whole pipeline minus the UI: orient → correct → cut out →
 * compose → write. Style, shadow and colour come in as arguments so a recipe
 * can drive them later without touching this class.
 */
class CreativeEngine(private val context: Context) {

    suspend fun clean(
        uri: Uri,
        style: CreativeStyle,
        shadow: Boolean = true,
        whiteBalance: Float = 0f,
        exposure: Float = 0f,
        maxEdge: Int = 2048,
    ): Result<File> = runCatching {
        withContext(Dispatchers.IO) {
            val source = decode(uri, maxEdge)
            val corrected = ColourFix.apply(source, whiteBalance, exposure)
            val cutout = matte(corrected) ?: error("Nothing to cut out in this photo")
            val polished = MattePolish.polish(cutout)
            check(MattePolish.hasOpaque(polished)) { "Nothing to cut out in this photo" }
            val plate = PlateComposer.compose(polished, style, shadow = shadow)
            downscale(plate, maxEdge)
        }
    }.mapCatching { bitmap -> write(bitmap, style) }

    /** Applies an existing recipe to the same original. */
    suspend fun render(uri: Uri, recipe: CreativeRecipe): Result<File> = clean(
        uri = uri,
        style = recipe.style,
        shadow = recipe.shadow,
        whiteBalance = recipe.whiteBalance,
        exposure = recipe.exposure,
        maxEdge = recipe.export.maxEdge,
    )

    /** Keeps the export inside the budget: a plate built from a 12 MP shot is huge. */
    private fun downscale(bitmap: Bitmap, maxEdge: Int): Bitmap {
        val longest = maxOf(bitmap.width, bitmap.height)
        if (longest <= maxEdge) return bitmap
        val scale = maxEdge.toFloat() / longest
        return Bitmap.createScaledBitmap(
            bitmap,
            (bitmap.width * scale).toInt().coerceAtLeast(1),
            (bitmap.height * scale).toInt().coerceAtLeast(1),
            true,
        )
    }

    /**
     * JPEG for the opaque plates (a photo compresses ten times smaller than a
     * PNG of the same pixels), PNG only when the background must stay clear.
     */
    private fun write(bitmap: Bitmap, style: CreativeStyle): File {
        val clear = style == CreativeStyle.CLEAR
        val dir = File(context.cacheDir, "creative").apply { mkdirs() }
        val out = File(dir, "shot-${System.currentTimeMillis()}.${if (clear) "png" else "jpg"}")
        FileOutputStream(out).use { stream ->
            val format = if (clear) Bitmap.CompressFormat.PNG else Bitmap.CompressFormat.JPEG
            check(bitmap.compress(format, if (clear) 100 else 92, stream)) {
                "Could not write the render"
            }
        }
        return out
    }

    /** Decodes and applies the EXIF rotation, so a portrait shot stays upright. */
    private fun decode(uri: Uri, maxEdge: Int): Bitmap {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.contentResolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, bounds)
        }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) error("This file is not an image")
        var sample = 1
        while (bounds.outWidth / sample > maxEdge * 2 || bounds.outHeight / sample > maxEdge * 2) {
            sample *= 2
        }
        val raw = context.contentResolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample })
        } ?: error("Could not read the photo")
        val rotation = runCatching {
            context.contentResolver.openInputStream(uri)?.use { stream ->
                when (ExifInterface(stream).getAttributeInt(
                    ExifInterface.TAG_ORIENTATION,
                    ExifInterface.ORIENTATION_NORMAL,
                )) {
                    ExifInterface.ORIENTATION_ROTATE_90 -> 90f
                    ExifInterface.ORIENTATION_ROTATE_180 -> 180f
                    ExifInterface.ORIENTATION_ROTATE_270 -> 270f
                    else -> 0f
                }
            } ?: 0f
        }.getOrDefault(0f)
        if (rotation == 0f) return raw
        val matrix = android.graphics.Matrix().apply { postRotate(rotation) }
        return Bitmap.createBitmap(raw, 0, 0, raw.width, raw.height, matrix, true)
    }

    /** The subject with a transparent background, or null when nothing was found. */
    private suspend fun matte(source: Bitmap): Bitmap? {
        val options = SubjectSegmenterOptions.Builder()
            .enableForegroundBitmap()
            .build()
        val segmenter = SubjectSegmentation.getClient(options)
        return try {
            segmenter.process(InputImage.fromBitmap(source, 0)).await().foregroundBitmap
        } finally {
            runCatching { segmenter.close() }
        }
    }
}

/** Bridges a Play services Task into a coroutine without another dependency. */
private suspend fun <T> Task<T>.await(): T = suspendCoroutine { continuation ->
    addOnSuccessListener { continuation.resume(it) }
    addOnFailureListener { continuation.resumeWithException(it) }
}
