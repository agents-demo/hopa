package com.hopa.capabilities.accessibility.overlay

import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Where the four action circles sit when the floating menu opens.
 *
 * The fan opens towards the middle of the screen, away from whichever edge the
 * mascot was dropped on, so the circles never run off the glass. Coordinates are
 * the corner window's top-left in screen pixels, ordered Ask, Guide, Voice, Hide.
 */
object MenuFan {

    // Even sweep either side of the outward direction: a 135 degree fan.
    private val OFFSETS = doubleArrayOf(-67.5, -22.5, 22.5, 67.5)

    fun corners(
        anchorX: Int,
        anchorY: Int,
        anchorSize: Int,
        circleSize: Int,
        screenWidth: Int,
        screenHeight: Int,
        radius: Int,
        margin: Int,
    ): List<Pair<Int, Int>> {
        val anchorCentreX = anchorX + anchorSize / 2.0
        val anchorCentreY = anchorY + anchorSize / 2.0
        // Screen y grows downwards, so this angle already points away from the
        // nearest edge without a sign flip.
        val outward = atan2(screenHeight / 2.0 - anchorCentreY, screenWidth / 2.0 - anchorCentreX)
        val half = circleSize / 2.0
        val lowX = margin + half
        val highX = screenWidth - margin - half
        val lowY = margin + half
        val highY = screenHeight - margin - half

        return OFFSETS.map { offset ->
            val angle = outward + Math.toRadians(offset)
            val centreX = clamp(anchorCentreX + radius * cos(angle), lowX, highX)
            val centreY = clamp(anchorCentreY + radius * sin(angle), lowY, highY)
            Pair((centreX - half).roundToInt(), (centreY - half).roundToInt())
        }
    }

    // A screen narrower than circle plus margin inverts the range; keep the
    // circle on screen instead of letting coerceIn throw.
    private fun clamp(value: Double, low: Double, high: Double): Double =
        value.coerceAtMost(high).coerceAtLeast(low)
}
