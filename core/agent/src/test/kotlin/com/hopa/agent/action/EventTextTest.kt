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
    fun `duration and description are carried into the draft`() {
        val event = EventText.parse(
            "Call with the Team|2023-10-29T13:00|60m|We will understand upcoming project milestones.",
            now,
        )!!

        assertEquals("Call with the Team", event.title)
        assertEquals("We will understand upcoming project milestones.", event.description)
        assertEquals(
            LocalDateTime.of(2023, 10, 29, 13, 0)
                .atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli(),
            event.startMillis,
        )
        assertEquals(event.startMillis + 3_600_000L, event.endMillis)
    }

    @Test
    fun `duration formats and an optional description are accepted`() {
        val short = EventText.parse("Sync|2023-10-29T13:00|30m", now)!!
        val long = EventText.parse("Planning|2023-10-29 13:00|1h30m|Q4 roadmap", now)!!
        val described = EventText.parse("Lunch|2023-10-29T13:00|with the team", now)!!

        assertEquals(short.startMillis + 30 * 60_000L, short.endMillis)
        assertEquals(long.startMillis + 90 * 60_000L, long.endMillis)
        assertEquals("Q4 roadmap", long.description)
        assertEquals("with the team", described.description)
        assertEquals(described.startMillis + 3_600_000L, described.endMillis)
    }

    @Test
    fun `a bare clock time means today`() {
        val event = EventText.parse("Meeting|16:30|1h|details", now)!!

        assertEquals(
            LocalDateTime.of(2026, 12, 1, 16, 30)
                .atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli(),
            event.startMillis,
        )
        assertEquals("details", event.description)
    }

    @Test
    fun `a missing separator or time is refused`() {
        assertNull(EventText.parse("Coffee", now))
        assertNull(EventText.parse("|tomorrow 10:00", now))
        assertNull(EventText.parse("Coffee|tomorrow", now))
    }
}
