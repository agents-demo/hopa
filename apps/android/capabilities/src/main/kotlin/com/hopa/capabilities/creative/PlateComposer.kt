package com.hopa.capabilities.creative

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import kotlin.math.max

/**
 * Puts the cut-out on a plate: background, margin, and a contact shadow that
 * makes the object sit on the surface instead of floating.
 *
 * Everything is Bitmap/Canvas work on purpose — no ML — so the look is
 * deterministic and the same recipe always produces the same pixels.
 */
object PlateComposer {
    /** Share of the plate kept free around the subject. */
    const val DEFAULT_MARGIN = 0.07f

    fun compose(
        cutout: Bitmap,
        style: CreativeStyle,
        shadow: Boolean = true,
        margin: Float = DEFAULT_MARGIN,
    ): Bitmap {
        val side = (max(cutout.width, cutout.height) / (1f - 2 * margin)).toInt()
            .coerceAtLeast(64)
        val plate = Bitmap.createBitmap(side, side, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(plate)
        paintBackground(canvas, style, side)

        val left = (side - cutout.width) / 2f
        val top = (side - cutout.height) / 2f
        if (shadow) {
            drawShadow(canvas, cutout, left, top, side)
        }
        canvas.drawBitmap(
            cutout,
            Rect(0, 0, cutout.width, cutout.height),
            RectF(left, top, left + cutout.width, top + cutout.height),
            Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG),
        )
        return plate
    }

    private fun paintBackground(canvas: Canvas, style: CreativeStyle, side: Int) {
        when (style) {
            CreativeStyle.WHITE -> canvas.drawColor(Color.WHITE)
            CreativeStyle.PAPER -> canvas.drawColor(Color.rgb(247, 241, 230))
            CreativeStyle.CLEAR -> Unit
            CreativeStyle.GRADIENT -> {
                val paint = Paint().apply {
                    shader = LinearGradient(
                        0f,
                        0f,
                        0f,
                        side.toFloat(),
                        Color.rgb(251, 251, 249),
                        Color.rgb(224, 222, 216),
                        Shader.TileMode.CLAMP,
                    )
                }
                canvas.drawRect(0f, 0f, side.toFloat(), side.toFloat(), paint)
            }
        }
    }

    /**
     * The shadow is the subject squeezed to a soft ellipse under it, not a
     * blurred copy: a blurred copy reads as a second object at small sizes.
     */
    private fun drawShadow(
        canvas: Canvas,
        cutout: Bitmap,
        left: Float,
        top: Float,
        side: Int,
    ) {
        val shadowHeight = (cutout.height * 0.16f).toInt().coerceAtLeast(8)
        val shadowWidth = (cutout.width * 0.78f).toInt().coerceAtLeast(8)
        val soft = Bitmap.createBitmap(shadowWidth, shadowHeight, Bitmap.Config.ARGB_8888)
        val softCanvas = Canvas(soft)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.BLACK
            alpha = 46
        }
        softCanvas.drawOval(
            RectF(0f, 0f, shadowWidth.toFloat(), shadowHeight.toFloat()),
            paint,
        )
        // Downscale and upscale to fake a blur without RenderScript.
        val small = Bitmap.createScaledBitmap(
            soft,
            (shadowWidth / 6).coerceAtLeast(2),
            (shadowHeight / 6).coerceAtLeast(2),
            true,
        )
        val blurred = Bitmap.createScaledBitmap(small, shadowWidth, shadowHeight, true)
        val destination = RectF(
            left + (cutout.width - shadowWidth) / 2f,
            top + cutout.height - shadowHeight * 0.55f,
            left + (cutout.width + shadowWidth) / 2f,
            top + cutout.height + shadowHeight * 0.45f,
        )
        canvas.drawBitmap(
            blurred,
            Rect(0, 0, blurred.width, blurred.height),
            destination,
            Paint(Paint.FILTER_BITMAP_FLAG),
        )
        soft.recycle()
        small.recycle()
        blurred.recycle()
    }

    /** Tints a cut-out; used by the editor's "silhouette" preview. */
    fun silhouette(cutout: Bitmap, color: Int = Color.BLACK): Bitmap {
        val out = Bitmap.createBitmap(cutout.width, cutout.height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            colorFilter = PorterDuffColorFilter(color, PorterDuff.Mode.SRC_IN)
        }
        canvas.drawBitmap(cutout, 0f, 0f, paint)
        return out
    }
}
