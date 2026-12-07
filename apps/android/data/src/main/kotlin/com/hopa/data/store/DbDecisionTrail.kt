package com.hopa.data.store

import com.hopa.contracts.ports.Clock
import com.hopa.data.database.dao.DecisionTrailDao
import com.hopa.data.database.entity.DecisionTrailEntity
import com.hopa.runlog.trail.DecisionEntry
import com.hopa.runlog.trail.DecisionPoint
import com.hopa.runlog.trail.DecisionTrail
import kotlinx.coroutines.CancellationException

/**
 * Writes each decision of a turn to the database, for the Run history card.
 *
 * The trail stays on this phone: it holds goals and app names, so it follows
 * the conversation it came from and is never sent to the backend. A write
 * failure never stops a turn.
 */
class DbDecisionTrail(
    private val dao: DecisionTrailDao,
    private val clock: Clock,
) : DecisionTrail {
    override suspend fun note(entry: DecisionEntry) {
        try {
            dao.insertAndPrune(
                DecisionTrailEntity(
                    runId = entry.runId,
                    step = entry.step,
                    point = entry.point,
                    decidedBy = entry.by,
                    chosen = entry.chosen,
                    reason = entry.reason,
                    why = entry.why,
                    alternatives = entry.alternatives.joinToString("\n") { it.replace('\n', ' ') },
                    at = clock.nowMillis(),
                ),
                KEEP,
            )
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Throwable) {
            // The entry is data about a step, not the step itself.
        }
    }

    /**
     * A run's decisions for the card: how the turn was answered first (it is
     * written last, once the turn knows), then each step in the order taken.
     */
    suspend fun forRun(runId: String): List<DecisionTrailEntity> {
        if (runId.isBlank()) {
            return emptyList()
        }
        val (summary, steps) = dao.forRun(runId).partition { it.point in SUMMARY }
        return summary + steps
    }

    suspend fun counts(runIds: List<String>): Map<String, Int> =
        runIds.filter { it.isNotBlank() }
            .takeIf { it.isNotEmpty() }
            ?.let { ids -> dao.counts(ids).associate { it.runId to it.n } }
            .orEmpty()

    suspend fun clear() = dao.clearAll()

    private companion object {
        /** About 200 runs of 20 decisions, matching the run history's own cap. */
        const val KEEP = 5_000

        val SUMMARY = setOf(DecisionPoint.PLAN, DecisionPoint.SOURCE)
    }
}
