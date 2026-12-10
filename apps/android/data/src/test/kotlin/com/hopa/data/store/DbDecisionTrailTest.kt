package com.hopa.data.store

import com.hopa.contracts.ports.Clock
import com.hopa.data.database.dao.DecisionTrailDao
import com.hopa.data.database.dao.TrailCount
import com.hopa.data.database.entity.DecisionTrailEntity
import com.hopa.runlog.trail.DecisionEntry
import com.hopa.runlog.trail.DecisionPoint
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class DbDecisionTrailTest {
    @Test
    fun `the card reads how the turn was answered first, then the steps`() = runBlocking {
        val dao = FakeDao()
        val trail = DbDecisionTrail(dao, FixedClock)
        trail.note(entry(0, DecisionPoint.PROPOSE, "proposed"))
        trail.note(entry(0, DecisionPoint.GUARD, "repeated_action", listOf("ui.tap Send: tried 3 times")))
        trail.note(entry(DecisionEntry.TURN_LEVEL, DecisionPoint.SOURCE, "source_model"))

        val rows = trail.forRun("run-1")

        assertEquals(
            listOf(DecisionPoint.SOURCE, DecisionPoint.PROPOSE, DecisionPoint.GUARD),
            rows.map { it.point },
        )
        assertEquals(listOf("ui.tap Send: tried 3 times"), rows.last().alternativeList)
        assertEquals(mapOf("run-1" to 3), trail.counts(listOf("run-1", "")))
    }

    @Test
    fun `a failed write never reaches the turn`() = runBlocking {
        val dao = FakeDao(failing = true)
        DbDecisionTrail(dao, FixedClock).note(entry(0, DecisionPoint.PROPOSE, "proposed"))
        assertTrue(dao.rows.isEmpty())
    }

    private fun entry(step: Int, point: String, reason: String, alternatives: List<String> = emptyList()) =
        DecisionEntry.of("run-1", step, point, "model", "ui.tap Send", reason, "why", alternatives)

    private object FixedClock : Clock {
        override fun nowMillis(): Long = 1_000
        override suspend fun sleep(millis: Long) = Unit
    }

    private class FakeDao(private val failing: Boolean = false) : DecisionTrailDao {
        val rows = mutableListOf<DecisionTrailEntity>()

        override suspend fun insert(row: DecisionTrailEntity) {
            if (failing) throw IllegalStateException("disk full")
            rows += row.copy(id = rows.size + 1L)
        }

        override suspend fun forRun(runId: String) = rows.filter { it.runId == runId }

        override suspend fun counts(runIds: List<String>) =
            rows.filter { it.runId in runIds }.groupBy { it.runId }.map { (id, list) -> TrailCount(id, list.size) }

        override suspend fun prune(keep: Int) = Unit

        override suspend fun clearAll() = rows.clear()
    }
}
