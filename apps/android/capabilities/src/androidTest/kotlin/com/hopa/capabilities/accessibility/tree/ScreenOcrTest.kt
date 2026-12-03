package com.hopa.capabilities.accessibility.tree

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.io.ByteArrayOutputStream
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Proves the bundled ML Kit model actually runs on the phone. No app screen is
 * needed: draw text on a bitmap and read it back through the same entry point
 * the observation uses.
 */
@RunWith(AndroidJUnit4::class)
class ScreenOcrTest {

    @Test
    fun reads_text_from_a_bitmap_on_device() = runBlocking {
        val bitmap = Bitmap.createBitmap(900, 300, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(Color.WHITE)
        canvas.drawText(
            "HOPA OCR 123",
            40f,
            180f,
            Paint().apply {
                color = Color.BLACK
                textSize = 80f
                isAntiAlias = true
            },
        )
        val jpeg = ByteArrayOutputStream().also {
            bitmap.compress(Bitmap.CompressFormat.JPEG, 95, it)
        }.toByteArray()
        bitmap.recycle()

        val text = ScreenOcr.recognize(jpeg)

        assertTrue("OCR returned: $text", text.contains("HOPA", ignoreCase = true))
        assertTrue("OCR returned: $text", text.contains("123", ignoreCase = true))
    }
}
