package com.hopa.agent.action

import com.hopa.contracts.wire.ScreenSize

/**
 * Where a scroll gesture starts and ends. The screen decides the distance, so a
 * tall phone scrolls further than a small one, and the direction is honoured
 * instead of always swiping the same way.
 */
class ScrollGeometry {
    fun swipe(
        screen: ScreenSize,
        direction: String,
        anchorX: Int? = null,
        anchorY: Int? = null,
    ): IntArray {
        val width = if (screen.width > 0) screen.width else 1080
        val height = if (screen.height > 0) screen.height else 2400
        val midX = (anchorX ?: (width / 2)).coerceIn(0, width)
        val midY = (anchorY ?: (height / 2)).coerceIn(0, height)
        val longY = (height * 0.32f).toInt()
        val longX = width / 5
        return when (direction.lowercase()) {
            "up" -> intArrayOf(
                midX,
                (midY - longY).coerceAtLeast(0),
                midX,
                (midY + longY).coerceAtMost(height),
            )
            "left" -> intArrayOf(
                (midX + longX).coerceAtMost(width),
                midY,
                (midX - longX).coerceAtLeast(0),
                midY,
            )
            "right" -> intArrayOf(
                (midX - longX).coerceAtLeast(0),
                midY,
                (midX + longX).coerceAtMost(width),
                midY,
            )
            else -> intArrayOf(
                midX,
                (midY + longY).coerceAtMost(height),
                midX,
                (midY - longY).coerceAtLeast(0),
            )
        }
    }
}
