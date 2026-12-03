package com.hopa.capabilities.accessibility.overlay

import kotlin.math.sqrt
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class MenuFanTest {

    // Production uses margin 8dp; 27px here matches the device (546 density).
    private fun corners(x: Int, y: Int, w: Int = 1280, h: Int = 2772) =
        MenuFan.corners(x, y, 191, 164, w, h, 355, 27)

    private fun distance(a: Pair<Int, Int>, b: Pair<Int, Int>): Double {
        val dx = (a.first - b.first).toDouble()
        val dy = (a.second - b.second).toDouble()
        return sqrt(dx * dx + dy * dy)
    }

    @Test
    fun `the default top-right corner does not stack circles`() {
        val points = MenuFan.corners(1034, 55, 191, 164, 1280, 2772, 355, 27)
        assertEquals(4, points.size)
        // Every circle's centre stays inside the margin box.
        assertTrue(points.all { it.first >= 27 && it.first + 164 <= 1280 - 27 })
        assertTrue(points.all { it.second >= 27 && it.second + 164 <= 2772 - 27 })
        // And no two circles come closer than a full circle width.
        for (i in 0 until points.size) {
            for (j in i + 1 until points.size) {
                assertTrue(
                    distance(points[i], points[j]) >= 164.0,
                    "circles $i and $j overlap: ${points[i]} vs ${points[j]}",
                )
            }
        }
    }

    @Test
    fun `a tight corner fans in without stacking circles`() {
        val points = MenuFan.corners(1075, 10, 191, 164, 1280, 2772, 355, 27)
        assertEquals(4, points.size)
        assertTrue(points.all { it.first >= 27 && it.first + 164 <= 1280 - 27 })
        assertTrue(points.all { it.second >= 27 && it.second + 164 <= 2772 - 27 })
        for (i in 0 until points.size) {
            for (j in i + 1 until points.size) {
                assertTrue(
                    distance(points[i], points[j]) >= 164.0,
                    "circles $i and $j overlap: ${points[i]} vs ${points[j]}",
                )
            }
        }
    }

    @Test
    fun `the screen centre still uses the full fan`() {
        val points = corners(544, 1290)
        var minAdjacent = Double.MAX_VALUE
        for (i in 0 until 3) {
            minAdjacent = minOf(minAdjacent, distance(points[i], points[i + 1]))
        }
        assertTrue(minAdjacent >= 0.75 * 355)
    }

    @Test
    fun `a right-edge mascot fans left`() {
        val points = corners(1089, 2008)
        assertEquals(4, points.size)
        assertTrue(points.all { it.first + 164 / 2.0 < 1089 + 191 / 2.0 })
    }

    @Test
    fun `a top-edge mascot fans down`() {
        val points = corners(600, 20)
        assertTrue(points.all { it.second >= 27 })
        assertTrue(points.any { it.second > 20 + 191 })
    }

    @Test
    fun `every circle stays on a small screen with its margin`() {
        val points = corners(400, 300, w = 320, h = 480)
        assertTrue(points.all { it.first >= 27 && it.first + 164 <= 320 - 27 })
        assertTrue(points.all { it.second >= 27 && it.second + 164 <= 480 - 27 })
    }

    @Test
    fun `order is ask guide voice hide`() {
        // Right edge, vertically centred, so the fan points straight left.
        val points = corners(1089, 1290)
        assertTrue(points[0].second > points[1].second)
        assertTrue(points[1].second > points[2].second)
        assertTrue(points[2].second > points[3].second)
    }
}
