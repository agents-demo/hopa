package com.hopa.feature.execution

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class FloatingRowStateTest {
    @Test
    fun shown_with_screen_access_is_enabled() {
        val row = FloatingRowState.of(phoneAccess = true, hidden = false)

        assertTrue(row.enabled)
        assertEquals("Show HOPA's button over other apps.", row.subtitle)
    }

    @Test
    fun hidden_with_screen_access_can_be_turned_on() {
        val row = FloatingRowState.of(phoneAccess = true, hidden = true)

        assertTrue(row.enabled)
        assertEquals("Hidden. Turn it on to show HOPA over other apps.", row.subtitle)
    }

    @Test
    fun shown_without_screen_access_says_why_it_is_missing() {
        val row = FloatingRowState.of(phoneAccess = false, hidden = false)

        assertFalse(row.enabled)
        assertEquals("On. Turn on screen access to see it.", row.subtitle)
    }

    @Test
    fun hidden_without_screen_access_stays_disabled() {
        val row = FloatingRowState.of(phoneAccess = false, hidden = true)

        assertFalse(row.enabled)
        assertEquals("Hidden. Screen access is off.", row.subtitle)
    }
}
