package com.hopa.feature.history

import com.hopa.contracts.wire.Action
import com.hopa.contracts.wire.RunRecord
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class ActivitySummaryTest {

    private fun record(
        runId: String = "run-1",
        kind: String = "ui.tap",
        classification: String = "safe",
        executed: Boolean = true,
    ): RunRecord = RunRecord(
        runId = runId,
        step = 0,
        traceId = "trace-$runId",
        action = Action(kind = kind),
        classification = classification,
        observationHash = "obs",
        verified = executed,
        executed = executed,
        prevHash = "",
        hash = "",
    )

    @Test
    fun `a guided step is not counted as an action`() {
        val records = listOf(
            record(runId = "act", kind = "ui.tap"),
            record(runId = "guide", kind = "ui.tap", classification = "guided", executed = false),
        )

        assertEquals(listOf("act"), ActivitySummary.actions(records).map { it.runId })
    }

    @Test
    fun `a guided run gets a guided chip instead of naming a tap`() {
        val records = listOf(
            record(runId = "guide", kind = "ui.tap", classification = "guided", executed = false),
            record(runId = "guide", kind = "ui.scroll", classification = "guided", executed = false),
        )

        assertEquals(listOf("guided"), ActivitySummary.lastStepKinds(records))
    }

    @Test
    fun `an acted run still lists its own step kinds`() {
        val records = listOf(
            record(runId = "act", kind = "ui.launch"),
            record(runId = "act", kind = "ui.tap"),
            record(runId = "act", kind = "ui.tap"),
        )

        assertEquals(listOf("ui.launch", "ui.tap"), ActivitySummary.lastStepKinds(records))
    }

    @Test
    fun `a guided record is named instead of its proposed action`() {
        val guided = record(kind = "ui.tap", classification = "guided", executed = false)
        val acted = record(kind = "ui.tap")

        assertEquals("guided", ActivitySummary.kind(guided))
        assertEquals("ui.tap", ActivitySummary.kind(acted))
    }

    @Test
    fun `an empty history has no steps and no actions`() {
        assertEquals(emptyList<String>(), ActivitySummary.lastStepKinds(emptyList()))
        assertEquals(0, ActivitySummary.actions(emptyList()).size)
    }
}
