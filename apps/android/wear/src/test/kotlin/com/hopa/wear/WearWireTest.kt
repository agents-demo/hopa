package com.hopa.wear

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/** The wire format is the only contract between the two installs. */
class WearWireTest {
    @Test
    fun `parses a full payload`() {
        val status = WearWire.parse("working|1700000000000|Filling the form|Ozon")

        assertEquals(WearWire.WORKING, status.state)
        assertEquals(1700000000000L, status.startedAt)
        assertEquals("Filling the form", status.line)
        assertEquals("Ozon", status.detail)
    }

    @Test
    fun `parses a short payload without a detail`() {
        val status = WearWire.parse("idle|0|")

        assertEquals(WearWire.IDLE, status.state)
        assertEquals(0L, status.startedAt)
        assertEquals("", status.line)
        assertEquals("", status.detail)
    }

    @Test
    fun `survives a broken stamp`() {
        val status = WearWire.parse("working|oops|Still going")

        assertEquals(0L, status.startedAt)
        assertEquals("Still going", status.line)
    }

    @Test
    fun `elapsed counts from the stamp`() {
        assertEquals("0:42", WatchFormat.elapsed(1_000_000L, 1_042_000L))
        assertEquals("1:05", WatchFormat.elapsed(1L, 65_001L))
    }

    @Test
    fun `elapsed without a stamp is zero`() {
        assertEquals("0:00", WatchFormat.elapsed(0L, 5_000L))
    }
}
