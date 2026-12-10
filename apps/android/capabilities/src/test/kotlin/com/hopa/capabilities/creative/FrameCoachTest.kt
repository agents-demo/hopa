package com.hopa.capabilities.creative

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class FrameCoachTest {
    private fun solid(width: Int, height: Int, value: Int) = IntArray(width * height) { value }

    @Test
    fun `luma of a white pixel is 255`() {
        assertEquals(255, FrameCoach.lumaPlane(intArrayOf(0xFFFFFFFF.toInt()))[0])
    }

    @Test
    fun `luma of a black pixel is zero`() {
        assertEquals(0, FrameCoach.lumaPlane(intArrayOf(0xFF000000.toInt()))[0])
    }

    @Test
    fun `a flat frame has no edge energy`() {
        val score = FrameCoach.analyze(solid(32, 32, 120), 32, 32)
        assertTrue(score.sharpness < 0.05f)
        assertEquals(CoachingHint.HOLD_STILL, FrameCoach.hint(score))
    }

    @Test
    fun `a dark frame is reported as dark`() {
        val score = FrameCoach.analyze(solid(32, 32, 20), 32, 32)
        assertTrue(score.meanLuma < 45)
        assertTrue(score.exposure < 0.6f)
    }

    @Test
    fun `a clipped frame loses its exposure score`() {
        val score = FrameCoach.analyze(solid(32, 32, 253), 32, 32)
        assertTrue(score.exposure < 0.5f)
    }

    @Test
    fun `a checkerboard reads as sharp`() {
        val width = 32
        val height = 32
        val luma = IntArray(width * height) { index ->
            val x = index % width
            val y = index / width
            if ((x + y) % 2 == 0) 100 else 140
        }
        val score = FrameCoach.analyze(luma, width, height)
        assertTrue(score.sharpness > 0.5f, "expected edge energy, got ${score.sharpness}")
    }

    @Test
    fun `a small subject box asks to step closer`() {
        val width = 64
        val height = 64
        val luma = IntArray(width * height) { index ->
            val x = index % width
            val y = index / width
            if ((x + y) % 2 == 0) 110 else 150
        }
        val score = FrameCoach.analyze(
            luma,
            width,
            height,
            subject = IntRect(30, 30, 34, 34),
        )
        assertEquals(CoachingHint.TOO_FAR, FrameCoach.hint(score))
    }

    @Test
    fun `every hint has words`() {
        CoachingHint.entries.forEach { hint ->
            assertTrue(FrameCoach.text(hint).isNotBlank())
        }
    }
}
