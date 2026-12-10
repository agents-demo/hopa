package com.hopa.capabilities.accessibility.overlay

import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class EntryGesturesTest {
    @Test
    fun `a quick stationary press is a tap`() {
        assertTrue(EntryGestures.isTap(dragging = false, pressDurationMs = 120, longPressTimeoutMs = 400))
    }

    @Test
    fun `a drag is never a tap`() {
        assertFalse(EntryGestures.isTap(dragging = true, pressDurationMs = 50, longPressTimeoutMs = 400))
    }

    @Test
    fun `a hold at or past the timeout is not a tap`() {
        assertFalse(EntryGestures.isTap(dragging = false, pressDurationMs = 400, longPressTimeoutMs = 400))
        assertFalse(EntryGestures.isTap(dragging = false, pressDurationMs = 900, longPressTimeoutMs = 400))
    }

    @Test
    fun `a stationary hold past the timeout is a long press`() {
        assertTrue(EntryGestures.isLongPress(dragging = false, pressDurationMs = 501, longPressTimeoutMs = 500))
    }

    @Test
    fun `the timeout boundary is a long press`() {
        assertTrue(EntryGestures.isLongPress(dragging = false, pressDurationMs = 500, longPressTimeoutMs = 500))
    }

    @Test
    fun `a hold just under the timeout is not a long press`() {
        assertFalse(EntryGestures.isLongPress(dragging = false, pressDurationMs = 499, longPressTimeoutMs = 500))
    }

    @Test
    fun `a drag is never a long press`() {
        assertFalse(EntryGestures.isLongPress(dragging = true, pressDurationMs = 5_000, longPressTimeoutMs = 500))
    }
}
