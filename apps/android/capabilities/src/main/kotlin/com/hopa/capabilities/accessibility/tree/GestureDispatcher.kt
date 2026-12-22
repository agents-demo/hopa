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
        // Keep the pointer completely still while held. Some list items
        // (DocumentsUI's file cards) treat even a one-pixel move as a drag and
        // cancel the long press before it fires.
        val still = Path().apply {
            moveTo(x.toFloat(), y.toFloat())
            lineTo(x.toFloat(), y.toFloat())
        }
        val stillOk = dispatch(still, 1_000)
        android.util.Log.i("HopaGesture", "longPress x=$x y=$y still=$stillOk")
        if (stillOk) return true
        // Older gesture parsers reject a zero-length path; a sub-pixel move
        // stays below the touch slop while giving the path a real segment.
        val nearlyStill = Path().apply {
            moveTo(x.toFloat(), y.toFloat())
            lineTo(x + 0.1f, y.toFloat())
        }
        val nearOk = dispatch(nearlyStill, 1_000)
        android.util.Log.i("HopaGesture", "longPress x=$x y=$y near=$nearOk")
        return nearOk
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
