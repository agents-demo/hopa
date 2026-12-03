package com.hopa.capabilities.accessibility.overlay

import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class EntryStateTest {

    @Test
    fun `a typed ask wants the keyboard`() {
        assertTrue(EntryState.Input(InputMode.ASK).wantsKeyboard)
    }

    @Test
    fun `a voice ask leaves the keyboard down`() {
        assertFalse(EntryState.Input(InputMode.ASK, voice = true).wantsKeyboard)
    }

    @Test
    fun `a typed guide wants the keyboard`() {
        assertTrue(EntryState.Input(InputMode.GUIDE).wantsKeyboard)
    }

    @Test
    fun `a voice guide leaves the keyboard down`() {
        assertFalse(EntryState.Input(InputMode.GUIDE, voice = true).wantsKeyboard)
    }
}
