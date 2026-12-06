package com.hopa.stores

import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class DiagnosticsLogTest {
    @AfterEach
    fun reset() {
        DiagnosticsLog.reset()
    }

    @Test
    fun `a turn carries its source, error, time and surface`() {
        DiagnosticsLog.turn(
            source = "MODEL",
            error = "device timed out",
            millis = 1_200,
            tokens = 345,
            surface = "accessibility",
        )

        val snapshot = DiagnosticsLog.snapshot()
        assertEquals("MODEL", snapshot.turnSource)
        assertEquals("device timed out", snapshot.turnError)
        assertEquals(1_200, snapshot.turnMillis)
        assertEquals(345, snapshot.turnTokens)
        assertEquals("accessibility", snapshot.surface)
        assertTrue(snapshot.turnAt > 0)
    }

    @Test
    fun `strict mode keeps a count and the last detail`() {
        DiagnosticsLog.strictMode("DiskReadViolation at A")
        DiagnosticsLog.strictMode("NetworkViolation at B")

        val snapshot = DiagnosticsLog.snapshot()
        assertEquals(2, snapshot.strictCount)
        assertEquals("NetworkViolation at B", snapshot.strictDetail)
    }

    @Test
    fun `reset clears both turn and strict data`() {
        DiagnosticsLog.turn("MODEL", "x", 1, 2, "screen")
        DiagnosticsLog.strictMode("x")
        DiagnosticsLog.reset()

        val snapshot = DiagnosticsLog.snapshot()
        assertEquals("", snapshot.turnSource)
        assertEquals(0, snapshot.strictCount)
        assertEquals(0, snapshot.turnTokens)
    }
}
