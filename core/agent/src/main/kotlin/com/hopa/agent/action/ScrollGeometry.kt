package com.hopa.agent.action

import com.hopa.contracts.wire.ScreenSize

/**
 * Turns a scroll direction, optionally anchored at a list point, into one
 * swipe. The swipe keeps clear of the bottom system-gesture inset: a model
 * often anchors at the middle of a list near the bottom, and starting a swipe
 * on the navigation handle would open Home instead of scrolling.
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
        val longY = (height * 0.32f).toInt().coerceAtLeast(1)
        val longX = (width / 5).coerceAtLeast(1)
        val bottomInset = (height * 0.10f).toInt().coerceAtLeast(24)
        val safeBottom = (height - bottomInset).coerceAtLeast(longY)
        return when (direction.lowercase()) {
            "up" -> intArrayOf(
                midX,
                (midY - longY).coerceAtLeast(0),
                midX,
                (midY + longY).coerceAtMost(safeBottom),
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
                (midY + longY).coerceAtMost(safeBottom),
                midX,
                (midY - longY).coerceAtLeast(0),
            )
        }
    }
}
