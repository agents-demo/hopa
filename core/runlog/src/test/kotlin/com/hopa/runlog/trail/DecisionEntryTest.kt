package com.hopa.runlog.trail

import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

class DecisionEntryTest {
    @Test
    fun reason_must_be_a_code() {
        assertThrows<IllegalArgumentException> {
            DecisionEntry.of("run-1", 0, DecisionPoint.GUARD, "code:Loop", "stop", "Repeated step", "why")
        }
    }

    @Test
    fun free_text_is_trimmed_and_alternatives_are_capped() {
        val entry = DecisionEntry.of(
            runId = "run-1",
            step = DecisionEntry.TURN_LEVEL,
            point = DecisionPoint.SOURCE,
            by = "",
            chosen = "model",
            reason = "first_rung_with_a_path",
            why = "x".repeat(1_000),
            alternatives = List(20) { "rung$it: no path" },
        )
        assertEquals(DecisionEntry.MAX_TEXT, entry.why.length)
        assertEquals(8, entry.alternatives.size)
        assertEquals("unknown", entry.by)
    }

    @Test
    fun padded_text_fields_are_trimmed_and_a_blank_author_falls_back_to_unknown() {
        val entry = DecisionEntry.of(
            runId = "run-1",
            step = DecisionEntry.TURN_LEVEL,
            point = DecisionPoint.PROPOSE,
            by = "  model  ",
            chosen = "  ui.tap Send  ",
            reason = "proposed",
            why = "  it matches the goal  ",
            alternatives = listOf("  ui.tap Back: replaced  "),
        )
        assertEquals("model", entry.by)
        assertEquals("ui.tap Send", entry.chosen)
        assertEquals("it matches the goal", entry.why)
        assertEquals(listOf("ui.tap Back: replaced"), entry.alternatives)

        val blankAuthor = DecisionEntry.of(
            runId = "run-1",
            step = DecisionEntry.TURN_LEVEL,
            point = DecisionPoint.PROPOSE,
            by = "   ",
            chosen = "ui.tap",
            reason = "proposed",
            why = "why",
        )
        assertEquals("unknown", blankAuthor.by)
    }

    @Test
    fun memory_trail_keeps_order_per_run() = runBlocking {
        val trail = InMemoryDecisionTrail()
        trail.note(DecisionEntry.of("a", 0, DecisionPoint.PROPOSE, "model", "ui.tap Send", "proposed", "one"))
        trail.note(DecisionEntry.of("b", 0, DecisionPoint.PROPOSE, "model", "ui.tap Back", "proposed", "other"))
        trail.note(DecisionEntry.of("a", 1, DecisionPoint.END, "model", "done", "done", "two"))
        assertEquals(listOf("one", "two"), trail.of("a").map { it.why })
        assertTrue(trail.of("c").isEmpty())
    }
}
