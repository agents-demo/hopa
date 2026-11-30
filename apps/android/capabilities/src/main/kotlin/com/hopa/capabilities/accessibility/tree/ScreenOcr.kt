package com.hopa.capabilities.accessibility.tree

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
 * locally, so the pixels never leave the phone; the caller redacts the result
 * with the same rules the tree uses.
 */
object ScreenOcr {

    private val recognizer by lazy {
        TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
    }

    /** Recognised text, capped, or an empty string when there is nothing. */
    suspend fun recognize(jpeg: ByteArray, maxChars: Int = 2_000): String =
        withContext(Dispatchers.Default) {
            val bitmap = BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size)
                ?: return@withContext ""
            try {
                suspendCancellableCoroutine { continuation ->
                    recognizer.process(InputImage.fromBitmap(bitmap, 0))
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
                bitmap.recycle()
            }
        }
}
