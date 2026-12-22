package com.hopa.capabilities.accessibility.tree

import android.accessibilityservice.GestureDescription
import android.graphics.Path
import com.hopa.capabilities.accessibility.state.HopaAccessibilityService

class GestureDispatcher(
    private val service: HopaAccessibilityService,
) {
    fun tap(x: Int, y: Int) {
        val path = Path().apply { moveTo(x.toFloat(), y.toFloat()) }
        dispatch(path, 40)
    }

    fun swipe(fromX: Int, fromY: Int, toX: Int, toY: Int, durationMs: Long = 300): Boolean {
        val path = Path().apply {
            moveTo(fromX.toFloat(), fromY.toFloat())
            lineTo(toX.toFloat(), toY.toFloat())
        }
        return dispatch(path, durationMs)
    }

    fun longPress(x: Int, y: Int): Boolean {
        // Keep the movement inside the touch slop but give the gesture path a
        // real (non-zero) segment so the input pipeline holds it for the full
        // duration instead of treating it as an instant tap.
        val path = Path().apply {
            moveTo(x.toFloat(), y.toFloat())
            lineTo(x + 4f, y.toFloat())
        }
        val ok = dispatch(path, 1_000)
        android.util.Log.i("HopaGesture", "longPress x=$x y=$y ok=$ok")
        return ok
    }

    fun doubleTap(x: Int, y: Int) {
        val first = Path().apply { moveTo(x.toFloat(), y.toFloat()) }
        val second = Path().apply { moveTo(x.toFloat(), y.toFloat()) }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(first, 0, 40))
            .addStroke(GestureDescription.StrokeDescription(second, 120, 40))
            .build()
        service.dispatchGesture(gesture, null, null)
    }

    private fun dispatch(path: Path, durationMs: Long): Boolean {
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0, durationMs))
            .build()
        return runCatching { service.dispatchGesture(gesture, null, null) }.getOrDefault(false)
    }
}
