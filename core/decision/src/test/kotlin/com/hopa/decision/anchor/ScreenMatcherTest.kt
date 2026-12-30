package com.hopa.decision.anchor

import com.hopa.contracts.wire.ObservationNode
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** Selector match modes shared by every anchor graph. */
class ScreenMatcherTest {
    @Test
    fun `text_prefix_exact keeps trailing newlines in the prefix`() {
        val nodes = ScreenMatcher.flatten(
            ObservationNode(
                ref = "root",
                type = "root",
                children = listOf(
                    ObservationNode(ref = "good", text = "Header\n\nBody"),
                    ObservationNode(ref = "wrong", text = "Header\nBody"),
                ),
            ),
        )
        val good = Condition(kind = "text_prefix_exact", values = listOf("Header\n\n"))
        assertTrue(ScreenMatcher.holds(listOf(good), nodes, emptyMap()))

        val wrong = Condition(kind = "text_prefix_exact", values = listOf("Header\n\n"), id = "wrong")
        assertFalse(ScreenMatcher.holds(listOf(wrong), nodes, emptyMap()))
    }
    private fun selector(match: String) = Selector(by = "text", value = "Meal", match = match)

    private fun nodes() = ScreenMatcher.flatten(
        ObservationNode(
            ref = "root",
            type = "root",
            children = listOf(
                ObservationNode(ref = "a", text = "meal"),
                ObservationNode(ref = "b", text = "Restaurant Meal"),
            ),
        ),
    )

    @Test
    fun `iexact matches only the same text ignoring case`() {
        val (hit, error) = ScreenMatcher.resolve(selector("iexact"), nodes(), emptyMap())
        assertEquals("a", hit?.node?.ref)
        assertEquals(null, error)
    }

    @Test
    fun `endswith matches the suffix-only row`() {
        val (hit, error) = ScreenMatcher.resolve(selector("endswith"), nodes(), emptyMap())
        assertEquals("b", hit?.node?.ref)
        assertEquals(null, error)
    }
}
