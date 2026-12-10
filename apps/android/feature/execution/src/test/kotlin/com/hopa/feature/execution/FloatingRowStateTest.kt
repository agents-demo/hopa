package com.hopa.feature.execution

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class FloatingRowStateTest {
    @Test
    fun shown_with_screen_access_is_enabled() {
        val row = FloatingRowState.of(phoneAccess = true, hidden = false)

        assertTrue(row.enabled)
        assertNull(row.action)
        assertEquals("Show HOPA's button over other apps.", row.subtitle)
    }

    @Test
    fun hidden_with_screen_access_can_be_turned_on() {
        val row = FloatingRowState.of(phoneAccess = true, hidden = true)

        assertTrue(row.enabled)
        assertEquals("Hidden. Turn it on to show HOPA over other apps.", row.subtitle)
    }

    @Test
    fun shown_without_screen_access_offers_the_system_toggle() {
        val row = FloatingRowState.of(phoneAccess = false, hidden = false)

        assertFalse(row.enabled)
        assertEquals("On, but Android needs HOPA's accessibility service.", row.subtitle)
        assertEquals("Turn on", row.action)
    }

    @Test
    fun hidden_without_screen_access_stays_disabled() {
        val row = FloatingRowState.of(phoneAccess = false, hidden = true)

        assertFalse(row.enabled)
        assertEquals("Off. Android needs HOPA's accessibility service.", row.subtitle)
        assertEquals("Turn on", row.action)
    }
}
