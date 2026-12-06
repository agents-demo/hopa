package com.hopa.feature.history

import com.hopa.contracts.wire.RunRecord

/**
 * What the Activity page says a run did.
 *
 * A guide step is recorded with `executed = false` and classification `guided`:
 * HOPA read the screen and told the person what to tap, it did not act. Counting
 * those as actions inflates the week, and calling each one "Tapped the screen"
 * says the opposite of what happened, so they are kept out of the action counts
 * and named for what they are.
 */
internal object ActivitySummary {
    /** The classification the guide session records instead of acting. */
    const val GUIDED = "guided"

    /** The chip the last-run card shows for a guided run, in place of action kinds. */
    const val GUIDED_KIND = "guided"

    /** The week's records that were actual actions, not advice. */
    fun actions(records: List<RunRecord>): List<RunRecord> =
        records.filterNot { it.classification == GUIDED }

    /**
     * The kind to show for one record: a guided step is advice, whatever action
     * the model proposed, so it is named instead of "Tapped the screen".
     */
    fun kind(record: RunRecord): String =
        if (record.classification == GUIDED) GUIDED_KIND else record.action.kind

    /** The last run's step kinds, or one guided chip when HOPA only advised. */
    fun lastStepKinds(records: List<RunRecord>): List<String> {
        val last = records.lastOrNull() ?: return emptyList()
        val run = records.filter { it.runId == last.runId }
        return run.map(::kind).distinct().takeLast(3)
    }
}
