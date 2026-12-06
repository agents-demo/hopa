package com.hopa.capabilities.accessibility.overlay

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.view.View
import com.hopa.capabilities.R

/**
 * A full-screen, never-touchable tint that frames the current guide step's
 * target. It lives in its own `WindowManager` window behind the card and draws
 * a 3 dp rounded stroke plus a translucent fill over [bounds] in absolute
 * screen pixels, so a tap meant for the app underneath passes straight through.
 */
class GuideHighlightView(context: Context) : View(context) {
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(3).toFloat()
        color = context.getColor(R.color.hopa_highlight_stroke)
    }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = context.getColor(R.color.hopa_highlight_fill)
    }

    private var rect: RectF? = null

    /**
     * Set the target bounds in screen pixels as `[left, top, right, bottom]`.
     * Anything but exactly four values draws nothing.
     */
    fun setBounds(bounds: List<Int>?) {
        rect = if (bounds != null && bounds.size == 4) {
            RectF(
                bounds[0].toFloat(),
                bounds[1].toFloat(),
                bounds[2].toFloat(),
                bounds[3].toFloat(),
            )
        } else {
            null
        }
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        val target = rect ?: return
        // The bounds come from the accessibility tree and are absolute screen
        // pixels, but this window can start below the status bar (a full-screen
        // accessibility overlay is still inset by system bars on some builds).
        // Shift by where the view really is so the frame sits on the target on
        // every device; at (0, 0) this is a no-op.
        val location = IntArray(2)
        getLocationOnScreen(location)
        canvas.save()
        canvas.translate(-location[0].toFloat(), -location[1].toFloat())
        val radius = dp(3).toFloat()
        canvas.drawRoundRect(target, radius, radius, fill)
        canvas.drawRoundRect(target, radius, radius, stroke)
        canvas.restore()
    }

    private fun dp(value: Int): Int =
        (value * context.resources.displayMetrics.density).toInt()
}
