package com.hopa.agent.action

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import java.time.LocalDateTime
import java.time.ZoneId

class CalendarEventTimeTest {

    private val now = LocalDateTime.of(2026, 12, 1, 10, 28)
    private val zone = ZoneId.of("Asia/Jerusalem")

    @Test
    fun `tomorrow at ten means ten o'clock, not the current minutes`() {
        val millis = CalendarEventTime.parse(
            "Find a coffee shop near me in Google Maps, then add it to my calendar tomorrow at 10",
            now,
            zone,
        )

        assertEquals(
            LocalDateTime.of(2026, 12, 2, 10, 0).atZone(zone).toInstant().toEpochMilli(),
            millis,
        )
    }

    @Test
    fun `an explicit minute and pm are kept`() {
        val millis = CalendarEventTime.parse("Coffee tomorrow at 10:30 pm", now, zone)

        assertEquals(
            LocalDateTime.of(2026, 12, 2, 22, 30).atZone(zone).toInstant().toEpochMilli(),
            millis,
        )
    }

    @Test
    fun `today stays today`() {
        val millis = CalendarEventTime.parse("Coffee today at 3pm", now, zone)

        assertEquals(
            LocalDateTime.of(2026, 12, 1, 15, 0).atZone(zone).toInstant().toEpochMilli(),
            millis,
        )
    }

    @Test
    fun `an ISO local time is accepted`() {
        val millis = CalendarEventTime.parse("Coffee on 2026-12-05T09:15", now, zone)

        assertEquals(
            LocalDateTime.of(2026, 12, 5, 9, 15).atZone(zone).toInstant().toEpochMilli(),
            millis,
        )
    }

    @Test
    fun `a bare time means today at that clock time`() {
        val millis = CalendarEventTime.parse(
            "Open Calendar and set meeting for 16:30 - choose anything for details",
            now,
            zone,
        )

        assertEquals(
            LocalDateTime.of(2026, 12, 1, 16, 30).atZone(zone).toInstant().toEpochMilli(),
            millis,
        )
    }

    @Test
    fun `a goal without a day word has no time`() {
        assertNull(CalendarEventTime.parse("Add a coffee shop to my calendar", now, zone))
    }
}
