package com.hopa.runlog.trail

/**
 * Where decision entries go. The app writes them to its database; tests keep
 * them in memory. An implementation must never fail the turn: an entry is data
 * about a step, not the step itself.
 */
fun interface DecisionTrail {
    suspend fun note(entry: DecisionEntry)

    companion object {
        /** Keeps nothing; the default for a client that shows no trail. */
        val NONE: DecisionTrail = DecisionTrail { }
    }
}
