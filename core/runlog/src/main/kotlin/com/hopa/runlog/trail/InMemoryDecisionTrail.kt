package com.hopa.runlog.trail

/** A trail kept in memory, in the order the decisions were taken. */
class InMemoryDecisionTrail : DecisionTrail {
    private val entries = mutableListOf<DecisionEntry>()

    override suspend fun note(entry: DecisionEntry) {
        synchronized(entries) { entries += entry }
    }

    fun of(runId: String): List<DecisionEntry> = synchronized(entries) { entries.filter { it.runId == runId } }

    fun all(): List<DecisionEntry> = synchronized(entries) { entries.toList() }
}
