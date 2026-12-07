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

    @Test
    fun `a hard reading counts as training`() {
        WatchVitals.beat(142)
        assertEquals(true, WatchVitals.training())
    }

    @Test
    fun `a resting reading is not training`() {
        WatchVitals.beat(88)
        assertEquals(false, WatchVitals.training())
    }

    @Test
    fun `a stale reading stops quieting the phone`() {
        WatchVitals.beat(150)
        val later = System.currentTimeMillis() + 4 * 60_000L
        assertEquals(false, WatchVitals.training(later))
    }
}
