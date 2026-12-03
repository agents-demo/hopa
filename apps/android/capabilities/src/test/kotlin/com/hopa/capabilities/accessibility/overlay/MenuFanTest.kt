package com.hopa.capabilities.accessibility.overlay

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class MenuFanTest {
    // Production uses margin 8dp; 24px here is just a test value.
    private fun corners(x: Int, y: Int, w: Int = 1280, h: Int = 2772) =
        MenuFan.corners(x, y, 191, 164, w, h, 355, 24)

    @Test
    fun `a right-edge mascot fans left`() {
        val points = corners(1089, 2008)
        assertEquals(4, points.size)
        assertTrue(points.all { it.first + 164 / 2 < 1089 + 191 / 2 })
    }

    @Test
    fun `a top-edge mascot fans down`() {
        val points = corners(600, 20)
        assertTrue(points.all { it.second >= 24 })
        assertTrue(points.any { it.second > 20 + 191 })
    }

    @Test
    fun `every circle stays on a small screen with its margin`() {
        val points = corners(400, 300, w = 320, h = 480)
        assertTrue(points.all { it.first >= 24 && it.first + 164 <= 320 - 24 })
        assertTrue(points.all { it.second >= 24 && it.second + 164 <= 480 - 24 })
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
