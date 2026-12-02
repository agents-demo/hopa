package com.hopa.capabilities.accessibility.tree

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream

/** Pixels of a card/OTP never reach the vision model. */
@RunWith(AndroidJUnit4::class)
class PixelRedactionTest {

    private fun image(text: String): ByteArray {
        val bitmap = Bitmap.createBitmap(1_000, 240, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(Color.WHITE)
        val paint = Paint().apply {
            color = Color.BLACK
            textSize = 64f
            isAntiAlias = true
        }
        canvas.drawText(text, 30f, 140f, paint)
        val bytes = ByteArrayOutputStream().also {
            bitmap.compress(Bitmap.CompressFormat.JPEG, 95, it)
        }.toByteArray()
        bitmap.recycle()
        return bytes
    }

    private fun maskCards(text: String): String =
        if (text.contains("4111")) "[card]" else text

    @Test
    fun a_card_number_is_blacked_out() = runBlocking {
        val redacted = ScreenOcr.redact(image("Card 4111 1111 1111 1111"), ::maskCards)

        assertNotNull(redacted)
        val text = ScreenOcr.recognize(redacted!!)
        assertFalse(text.contains("4111"))
    }

    @Test
    fun a_normal_screen_is_left_readable() = runBlocking {
        val redacted = ScreenOcr.redact(image("TRAIN TL 2048 platform 3"), ::maskCards)

        assertNotNull(redacted)
        val text = ScreenOcr.recognize(redacted!!)
        assertTrue(text.contains("2048"))
    }

    @Test
    fun a_black_frame_is_blank() {
        val bitmap = Bitmap.createBitmap(600, 1_200, Bitmap.Config.ARGB_8888)
        Canvas(bitmap).drawColor(Color.BLACK)
        val bytes = ByteArrayOutputStream().also {
            bitmap.compress(Bitmap.CompressFormat.JPEG, 90, it)
        }.toByteArray()
        bitmap.recycle()

        assertTrue(ScreenOcr.isBlank(bytes))
    }

    @Test
    fun a_text_frame_is_not_blank() {
        assertFalse(ScreenOcr.isBlank(image("TRAIN TL 2048 platform 3")))
    }
}
