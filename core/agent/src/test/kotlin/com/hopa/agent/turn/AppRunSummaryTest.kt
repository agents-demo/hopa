package com.hopa.agent.turn

import com.hopa.contracts.wire.Action
import com.hopa.contracts.wire.RunRecord
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class AppRunSummaryTest {

    private fun record(step: Int, app: String, executed: Boolean = true) = RunRecord(
        runId = "r1",
        step = step,
        traceId = "t1",
        action = Action(kind = "ui.launch", app = app),
        classification = "read",
        observationHash = "obs-$step",
        verified = executed,
        executed = executed,
        prevHash = "prev-$step",
        hash = "hash-$step",
    )

    @Test
    fun `records are grouped by app with a failed count`() {
        val summaries = AppRunSummary.of(
            listOf(
                record(0, "com.ubercab"),
                record(1, "com.ubercab", executed = false),
                record(2, "com.google.android.apps.maps"),
            ),
        )

        assertEquals(2, summaries.size)
        assertEquals("com.ubercab: 2 steps, 1 failed", summaries[0].line)
        assertEquals("com.google.android.apps.maps: 1 step", summaries[1].line)
    }

    @Test
    fun `records without an app are ignored`() {
        val summaries = AppRunSummary.of(
            listOf(
                record(0, "com.ubercab"),
                RunRecord(
                    runId = "r1",
                    step = 1,
                    traceId = "t1",
                    action = Action(kind = "ui.tap", ref = "e1"),
                    classification = "read",
                    observationHash = "obs",
                    verified = true,
                    executed = true,
                    prevHash = "prev",
                    hash = "hash",
                ),
            ),
        )

        assertEquals(1, summaries.size)
        assertEquals("com.ubercab: 1 step", summaries.single().line)
    }
}
