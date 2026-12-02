package com.hopa.catalog.share

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class SharedTextTest {

    @Test
    fun `a link offers one open action`() {
        val actions = SharedText.actions("Look at https://example.com/menu?day=1.")

        assertEquals(listOf("Open link"), actions.map { it.label })
        assertEquals("Open https://example.com/menu?day=1", actions.single().prompt)
    }

    @Test
    fun `a street address offers navigation`() {
        val actions = SharedText.actions("1600 Amphitheatre Parkway, Mountain View")

        assertEquals(listOf("Navigate"), actions.map { it.label })
        assertTrue(actions.single().prompt.startsWith("Navigate to 1600 Amphitheatre Parkway"))
    }

    @Test
    fun `coordinates offer navigation`() {
        val actions = SharedText.actions("Meet at 37.4220, -122.0841")

        assertEquals("Navigate to 37.4220, -122.0841", actions.single().prompt)
    }

    @Test
    fun `a phone number offers a call`() {
        val actions = SharedText.actions("Call me on +1 (415) 555-0132")

        assertEquals(listOf("Call"), actions.map { it.label })
        assertTrue(actions.single().prompt.startsWith("Call +1 (415) 555-0132"))
    }

    @Test
    fun `a date and time offer an event`() {
        val actions = SharedText.actions("Dinner on 2026-12-03 at 19:30")

        assertEquals(listOf("Add event"), actions.map { it.label })
        assertEquals("Add an event on 2026-12-03 at 19:30", actions.single().prompt)
    }

    @Test
    fun `a weekday offers an event`() {
        val actions = SharedText.actions("Lunch tomorrow at 13:00")

        assertEquals("Add an event on tomorrow at 13:00", actions.single().prompt)
    }

    @Test
    fun `a plain sentence keeps the share sheet`() {
        assertTrue(SharedText.actions("remember the blue folder").isEmpty())
    }

    @Test
    fun `a short order number is not a phone`() {
        assertTrue(SharedText.actions("order 12345678").isEmpty())
    }

    @Test
    fun `a link and a date keep the link first and at most two actions`() {
        val actions = SharedText.actions("Read https://example.com and meet on 2026-12-03 at 10:00")

        assertEquals(listOf("Open link", "Add event"), actions.map { it.label })
    }
}
