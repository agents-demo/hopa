package com.hopa.capabilities.accessibility.overlay

import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Where the four action circles sit when the floating menu opens.
 *
 * The fan opens towards the middle of the screen, away from whichever edge the
 * mascot was dropped on. Instead of clamping each circle into the margin box
 * (which stacked circles at the default top-right spot), the arc is compressed
 * and rotated into the contiguous run of angles whose circle stays on screen,
 * so clamping never has to move a circle. Only a screen smaller than the fan
 * falls back to per-circle clamping. Coordinates are the corner window's
 * top-left in screen pixels, ordered Ask, Guide, Voice, Hide.
 */
object MenuFan {

    // Full fan spread across the four circles.
    private const val FULL_SPAN_DEG = 135.0

    // Ceiling on the angle floor: a screen too small for even a wide fan must
    // still terminate in the clamp fallback rather than shrink forever.
    private const val MAX_FLOOR_DEG = 90.0

    // Angular sampling step used to locate the feasible run.
    private const val STEP_DEG = 0.25

    // Radius shrinkage per fallback attempt, in pixels.
    private const val RADIUS_STEP_PX = 8.0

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
        val centreX = anchorX + anchorSize / 2.0
        val centreY = anchorY + anchorSize / 2.0
        // Screen y grows downwards, so atan2(dy, dx) already points away from
        // the nearest edge without a sign flip.
        val outward = atan2(
            screenHeight / 2.0 - centreY,
            screenWidth / 2.0 - centreX,
        )
        val half = circleSize / 2.0
        val lowX = margin + half
        val highX = screenWidth - margin - half
        val lowY = margin + half
        val highY = screenHeight - margin - half
        val outwardDeg = Math.toDegrees(outward)
        val minRadius = 2.2 * half

        var r = radius.toDouble()
        while (true) {
            val run = feasibleRun(outwardDeg, centreX, centreY, r, lowX, highX, lowY, highY)
            val floor = minSpanFor(circleSize.toDouble(), r)
            if (run != null && run.spanDeg >= floor) {
                return place(centreX, centreY, r, half, outwardDeg, run)
            }
            if (r <= minRadius) break
            r = maxOf(minRadius, r - RADIUS_STEP_PX)
        }
        return clampFallback(centreX, centreY, radius.toDouble(), half, outwardDeg, lowX, highX, lowY, highY)
    }

    // A contiguous run of feasible angles. fullCircle marks the whole 360
    // degrees on screen, which has no boundary to shift against.
    private class Run(val startDeg: Double, val spanDeg: Double, val fullCircle: Boolean) {
        val endDeg: Double get() = startDeg + spanDeg
    }

    // Smallest fan we accept at a given radius: just wide enough that adjacent
    // circles stay a full circle width apart. The chord between neighbours is
    // 2*r*sin(span/6), so require it to reach circleSize; the 1.05 slack
    // absorbs the 0.25-degree sampling rounding. Capped at MAX_FLOOR_DEG so a
    // screen too small for any reasonable fan still falls back to clamping.
    private fun minSpanFor(circleSize: Double, r: Double): Double {
        val ratio = circleSize * 1.05 / (2.0 * r)
        val bounded = minOf(1.0, ratio)
        val derived = Math.ceil(Math.toDegrees(6.0 * Math.asin(bounded)))
        return minOf(MAX_FLOOR_DEG, derived)
    }

    private fun feasibleRun(
        outwardDeg: Double,
        centreX: Double,
        centreY: Double,
        r: Double,
        lowX: Double,
        highX: Double,
        lowY: Double,
        highY: Double,
    ): Run? {
        val n = Math.round(360.0 / STEP_DEG).toInt()
        val feasible = BooleanArray(n)
        for (i in 0 until n) {
            val rad = Math.toRadians(i * STEP_DEG)
            val px = centreX + r * cos(rad)
            val py = centreY + r * sin(rad)
            feasible[i] = px >= lowX && px <= highX && py >= lowY && py <= highY
        }
        if (feasible.all { it }) {
            return Run(outwardDeg - 180.0, 360.0, true)
        }

        val raw = Math.round(outwardDeg / STEP_DEG).toInt()
        val startIdx = ((raw % n) + n) % n
        if (!feasible[startIdx]) return null

        var first = startIdx
        while (feasible[(first - 1 + n) % n] && (startIdx - first + 1) < n) {
            first = (first - 1 + n) % n
        }
        var last = startIdx
        while (feasible[(last + 1) % n] && (last - startIdx + 1) < n) {
            last = (last + 1) % n
        }
        // Angular extent from the first to the last feasible sample; the last
        // sample's own angle is the farthest a circle may sit and stay inside.
        val spanDeg = (if (last >= first) last - first else last + n - first) * STEP_DEG

        var startDeg = first * STEP_DEG
        while (startDeg > outwardDeg) startDeg -= 360.0
        while (startDeg <= outwardDeg - 360.0) startDeg += 360.0
        return Run(startDeg, spanDeg, false)
    }

    private fun place(
        centreX: Double,
        centreY: Double,
        r: Double,
        half: Double,
        outwardDeg: Double,
        run: Run,
    ): List<Pair<Int, Int>> {
        val span = minOf(FULL_SPAN_DEG, run.spanDeg)
        val centred = outwardDeg - span / 2.0
        val arcStart = if (run.fullCircle) {
            centred
        } else {
            maxOf(run.startDeg, minOf(centred, run.endDeg - span))
        }
        val step = span / 3.0
        return (0..3).map { i ->
            val phi = Math.toRadians(arcStart + i * step)
            Pair(
                (centreX + r * cos(phi) - half).roundToInt(),
                (centreY + r * sin(phi) - half).roundToInt(),
            )
        }
    }

    // Fallback for screens smaller than the fan: clamp each ideal centre into
    // the margin box, as before. A screen narrower than circle plus margin
    // inverts the range; keep the circle on screen instead of letting coerceIn
    // throw.
    private fun clampFallback(
        centreX: Double,
        centreY: Double,
        radius: Double,
        half: Double,
        outwardDeg: Double,
        lowX: Double,
        highX: Double,
        lowY: Double,
        highY: Double,
    ): List<Pair<Int, Int>> {
        val offsets = doubleArrayOf(-67.5, -22.5, 22.5, 67.5)
        return offsets.map { offset ->
            val angle = Math.toRadians(outwardDeg + offset)
            val px = (centreX + radius * cos(angle)).coerceAtMost(highX).coerceAtLeast(lowX)
            val py = (centreY + radius * sin(angle)).coerceAtMost(highY).coerceAtLeast(lowY)
            Pair((px - half).roundToInt(), (py - half).roundToInt())
        }
    }
}
