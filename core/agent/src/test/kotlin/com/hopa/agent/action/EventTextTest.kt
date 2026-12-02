package com.hopa.agent.action

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import java.time.LocalDateTime

class EventTextTest {

    private val now = LocalDateTime.of(2026, 12, 1, 9, 0)

    @Test
    fun `tomorrow at a time becomes an hour-long event`() {
        val event = EventText.parse("Blue Bottle coffee|tomorrow at 10:00", now)!!

        assertEquals("Blue Bottle coffee", event.title)
        assertEquals(
            LocalDateTime.of(2026, 12, 2, 10, 0)
                .atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli(),
            event.startMillis,
        )
        assertEquals(event.startMillis + 3_600_000L, event.endMillis)
    }

    @Test
    fun `an ISO local date-time is accepted`() {
        val event = EventText.parse("Coffee|2026-12-02T10:30", now)!!

        assertEquals(
            LocalDateTime.of(2026, 12, 2, 10, 30)
                .atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli(),
            event.startMillis,
        )
    }

    @Test
    fun `a missing separator or time is refused`() {
        assertNull(EventText.parse("Coffee", now))
        assertNull(EventText.parse("|tomorrow 10:00", now))
        assertNull(EventText.parse("Coffee|tomorrow", now))
    }
}
