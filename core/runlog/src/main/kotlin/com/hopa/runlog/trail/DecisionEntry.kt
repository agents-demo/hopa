package com.hopa.runlog.trail

/**
 * One decision taken while answering a prompt: who made it, what it chose,
 * what it passed over, and one sentence a person can read.
 *
 * A run record says what was executed. An entry says why, and it is written
 * for decisions that executed nothing too: a guard that stopped the turn, a
 * rewrite that replaced the proposed action, a rung of the ladder that had no
 * path. [step] is [TURN_LEVEL] for decisions made before or after the loop.
 */
data class DecisionEntry(
    val runId: String,
    val step: Int,
    /** Where in the turn this was decided; one of [DecisionPoint]. */
    val point: String,
    /** Who decided: a policy name, a layer id, or `code:<Name>` for a rule in the loop. */
    val by: String,
    /** What was chosen, as a short label (`ui.tap Send`, `model`, `stop`). */
    val chosen: String,
    /** A stable code, so entries can be grouped without reading prose. */
    val reason: String,
    /** One sentence for the person. Never chain-of-thought, never screen text dumps. */
    val why: String,
    /** What else was on the table, each as `label: why it lost`. */
    val alternatives: List<String> = emptyList(),
) {
    init {
        require(runId.isNotBlank()) { "an entry needs a run id" }
        require(step >= TURN_LEVEL) { "step cannot be below $TURN_LEVEL: $step" }
        require(point.isNotBlank()) { "an entry needs a point" }
        require(by.isNotBlank()) { "an entry needs an author" }
        require(CODE.matches(reason)) { "reason must be a code, got: $reason" }
    }

    companion object {
        const val TURN_LEVEL: Int = -1

        /** Longest [why] or alternative kept; a trail is a summary, not a transcript. */
        const val MAX_TEXT: Int = 240

        private val CODE = Regex("[a-z][a-z0-9_]*(\\.[a-z0-9_]+)*")

        /** Builds an entry with its free text trimmed to [MAX_TEXT]. */
        fun of(
            runId: String,
            step: Int,
            point: String,
            by: String,
            chosen: String,
            reason: String,
            why: String,
            alternatives: List<String> = emptyList(),
        ): DecisionEntry = DecisionEntry(
            runId = runId,
            step = step,
            point = point,
            by = by.trim().ifBlank { "unknown" },
            chosen = chosen.trim().take(MAX_TEXT),
            reason = reason,
            why = why.trim().take(MAX_TEXT),
            alternatives = alternatives.map { it.trim().take(MAX_TEXT) }.take(MAX_ALTERNATIVES),
        )

        private const val MAX_ALTERNATIVES: Int = 8
    }
}
