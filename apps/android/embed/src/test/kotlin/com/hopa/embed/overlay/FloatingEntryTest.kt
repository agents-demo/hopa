package com.hopa.embed.overlay

import java.io.File
import java.nio.file.Path
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

class FloatingEntryTest {
    @TempDir
    lateinit var tempDir: Path

    private val now = 1_700_000_000_000L

    private fun summary(
        runId: String,
        startedAt: Long,
        finishedAt: Long?,
        appended: Boolean = false,
    ) = FloatingRunSummary(
        runId = runId,
        startedAt = startedAt,
        finishedAt = finishedAt,
        goal = "goal-$runId",
        lane = RunLane.ASK,
        engine = RunEngine.PHONE,
        outcome = RunOutcome.DONE,
        appended = appended,
    )

    @Test
    fun `pendingRuns returns finished runs not yet appended and markAppended retires them`() {
        val store = FloatingChatStore(File(tempDir.toFile(), "floating"), nowMillis = { now })
        store.save(FloatingRun(summary("running", now - 3_000L, null), emptyList()))
        store.save(FloatingRun(summary("finished", now - 2_000L, now - 1_000L), emptyList()))
        store.save(FloatingRun(summary("appended", now - 1_000L, now, appended = true), emptyList()))
        val entry = FloatingEntry(null, store)

        assertEquals(listOf("finished"), entry.pendingRuns().map { it.runId })
        assertEquals(listOf("appended", "finished", "running"), entry.recentRuns().map { it.runId })
        assertEquals("goal-finished", entry.readRun("finished")?.summary?.goal)

        entry.markAppended(listOf("finished"))

        assertTrue(entry.pendingRuns().isEmpty())
        assertTrue(entry.readRun("finished")!!.summary.appended)
        assertNull(entry.readRun("missing"))
    }
}
