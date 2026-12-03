package com.hopa.app.debug

import android.app.Activity
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.os.Bundle
import android.view.View
import android.view.WindowManager

/**
 * Debug-only window that asks Android to hide its pixels, like a banking app.
 *
 * The text is drawn on a canvas, so the accessibility tree carries nothing and
 * only a screenshot could reveal it. Used by the 8.2.1 device check; the
 * activity is absent from a release build.
 */
class SecureTestActivity : Activity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.setFlags(
            WindowManager.LayoutParams.FLAG_SECURE,
            WindowManager.LayoutParams.FLAG_SECURE,
        )
        setContentView(
            object : View(this) {
                override fun onDraw(canvas: Canvas) {
                    canvas.drawColor(Color.WHITE)
                    val paint = Paint().apply {
                        color = Color.BLACK
                        textSize = 64f
                        isAntiAlias = true
                    }
                    canvas.drawText("Balance 42,000", 60f, 200f, paint)
                    canvas.drawText("Code 884213", 60f, 300f, paint)
                }
            },
        )
    }
}
