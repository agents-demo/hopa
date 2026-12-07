package com.hopa.app.service

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test

class WatchVitalsTest {
    @BeforeEach
    fun reset() {
        WatchVitals.clear()
    }

    @Test
    fun `no reading means no line`() {
        assertEquals("", WatchVitals.promptText())
    }

    @Test
    fun `a fresh reading is right now`() {
        WatchVitals.beat(142)
        val line = WatchVitals.promptText(System.currentTimeMillis())
        assertEquals("The person's heart rate right now: 142 bpm.", line)
    }

    @Test
    fun `an old reading is dropped`() {
        WatchVitals.beat(88)
        val later = System.currentTimeMillis() + 11 * 60_000L
        assertEquals("", WatchVitals.promptText(later))
    }

    @Test
    fun `an impossible reading is ignored`() {
        WatchVitals.beat(0)
        WatchVitals.beat(400)
        assertEquals("", WatchVitals.promptText())
    }
}
