package com.hopa.embed.overlay

import java.io.File
import java.nio.file.Path
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

class FloatingChatStoreTest {
    @TempDir
    lateinit var tempDir: Path

    private val now = 1_000_000_000_000L

    private fun summary(
        runId: String,
        startedAt: Long = now,
        finishedAt: Long? = startedAt + 1_000L,
        goal: String = "open settings",
        appended: Boolean = false,
    ) = FloatingRunSummary(
        runId = runId,
        startedAt = startedAt,
        finishedAt = finishedAt,
        goal = goal,
        lane = RunLane.ASK,
        engine = RunEngine.PHONE,
        outcome = RunOutcome.DONE,
        appended = appended,
    )

    private fun run(
        runId: String = "run-1",
        startedAt: Long = now,
        finishedAt: Long? = startedAt + 1_000L,
        goal: String = "open settings",
        appended: Boolean = false,
    ) = FloatingRun(
        summary = summary(runId, startedAt, finishedAt, goal, appended),
        messages = listOf(
            FloatingMessage(fromUser = true, text = goal, at = startedAt),
            FloatingMessage(fromUser = false, text = "Done.", at = startedAt + 500L),
        ),
    )

    @Test
    fun `a save writes through a temp file and leaves one valid run file`() {
        val directory = File(tempDir.toFile(), "floating")
        val store = FloatingChatStore(directory, nowMillis = { now })
        store.save(run(goal = "first"))

        val target = File(directory, "run-1.json")
        var sawTemp = false
        var oldText = ""
        val updater = FloatingChatStore(
            directory,
            nowMillis = { now },
            beforeCommit = {
                sawTemp = File(directory, "run-1.json.tmp").isFile
                oldText = target.readText()
            },
        )
        updater.save(run(goal = "second"))

        assertTrue(sawTemp)
        assertTrue(oldText.contains("first"))
        assertTrue(target.isFile)
        assertFalse(File(directory, "run-1.json.tmp").exists())
        assertEquals(
            listOf("run-1.json"),
            directory.listFiles().orEmpty().map { it.name }.toList(),
        )
        val loaded = updater.readRun("run-1")!!
        assertEquals("second", loaded.summary.goal)
        assertEquals(2, loaded.messages.size)
    }

    @Test
    fun `a corrupt file is moved to corrupt and skipped while valid runs stay`() {
        val directory = File(tempDir.toFile(), "floating")
        directory.mkdirs()
        File(directory, "bad.json").writeText("{not json")
        val store = FloatingChatStore(directory, nowMillis = { now })
        store.save(run(runId = "good"))

        val runs = store.allRuns()

        assertEquals(listOf("good"), runs.map { it.summary.runId })
        assertFalse(File(directory, "bad.json").exists())
        assertTrue(File(directory, "corrupt/bad.json").isFile)
        assertNull(store.readRun("bad"))
        assertEquals(listOf("good"), store.pendingRuns().map { it.runId })
    }

    @Test
    fun `runs older than 30 days are pruned`() {
        val directory = File(tempDir.toFile(), "floating")
        var clock = now - 40L * 24 * 60 * 60 * 1000
        val store = FloatingChatStore(directory, nowMillis = { clock })
        store.save(run(runId = "old", startedAt = clock, finishedAt = clock + 1_000L))

        clock = now
        store.save(run(runId = "fresh", startedAt = now, finishedAt = now + 1_000L))

        assertEquals(listOf("fresh"), store.allRuns().map { it.summary.runId })
        assertFalse(File(directory, "old.json").exists())
    }

    @Test
    fun `more than 200 runs prunes appended runs first`() {
        val directory = File(tempDir.toFile(), "floating")
        val store = FloatingChatStore(directory, nowMillis = { now })
        for (index in 1..200) {
            store.save(
                run(
                    runId = "run-$index",
                    startedAt = now - 300_000L + index,
                    finishedAt = now - 300_000L + index + 1L,
                    appended = false,
                ),
            )
        }

        store.save(
            run(
                runId = "appended-newer",
                startedAt = now,
                finishedAt = now + 1_000L,
                appended = true,
            ),
        )

        val kept = store.allRuns()
        assertEquals(200, kept.size)
        assertFalse(kept.any { it.summary.runId == "appended-newer" })
        assertTrue(kept.any { it.summary.runId == "run-1" })
    }

    @Test
    fun `pending runs are finished and not appended while recent runs include all kept`() {
        val directory = File(tempDir.toFile(), "floating")
        val store = FloatingChatStore(directory, nowMillis = { now })
        store.save(run(runId = "running", startedAt = now - 3_000L, finishedAt = null))
        store.save(run(runId = "finished", startedAt = now - 2_000L))
        store.save(run(runId = "appended", startedAt = now - 1_000L, appended = true))

        assertEquals(listOf("finished"), store.pendingRuns().map { it.runId })
        assertEquals(
            listOf("appended", "finished", "running"),
            store.recentRuns(10).map { it.runId },
        )

        store.markAppended(listOf("finished"))
        assertTrue(store.pendingRuns().isEmpty())
        assertTrue(store.readRun("finished")!!.summary.appended)
    }
}
