package com.hopa.embed.overlay

/** The list-facing record of a floating run. `finishedAt` is null while it runs. */
data class FloatingRunSummary(
    val runId: String,
    val startedAt: Long,
    val finishedAt: Long? = null,
    val goal: String,
    val lane: RunLane,
    val engine: RunEngine,
    val appPackage: String? = null,
    val appLabel: String? = null,
    val outcome: RunOutcome = RunOutcome.DONE,
    val appended: Boolean = false,
)
