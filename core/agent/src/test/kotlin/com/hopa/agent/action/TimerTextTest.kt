package com.hopa.agent.action

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class TimerTextTest {

    @Test
    fun minutes_and_a_label_are_parsed() {
        val timer = TimerText.parse("20m Tea")
        assertEquals(1200, timer?.seconds)
        assertEquals("Tea", timer?.label)
    }

    @Test
    fun seconds_and_hours_are_parsed() {
        assertEquals(90, TimerText.parse("90s")?.seconds)
        assertEquals(3600, TimerText.parse("1h")?.seconds)
        assertEquals("", TimerText.parse("1h")?.label)
    }

    @Test
    fun text_without_a_duration_is_refused() {
        assertNull(TimerText.parse(""))
        assertNull(TimerText.parse("soon"))
        assertNull(TimerText.parse("0m"))
    }
}
