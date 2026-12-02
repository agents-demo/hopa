package com.hopa.agent.turn

import com.hopa.contracts.wire.RunRecord

/**
 * One app in a multi-app turn: how many steps it took and whether any failed.
 * The receipt lists these so a three-app task ends with one line per app instead
 * of an unlabelled pile of steps.
 */
data class AppRunSummary(
    val app: String,
    val steps: Int,
    val failed: Int,
) {
    val line: String get() = "$app: $steps ${if (steps == 1) "step" else "steps"}" +
        if (failed == 0) "" else ", $failed failed"

    companion object {
        /** Group the records by the app field; actions without an app are left out. */
        fun of(records: List<RunRecord>): List<AppRunSummary> {
            return records
                .filter { !it.action.app.isNullOrBlank() }
                .groupBy { it.action.app!! }
                .map { (app, rows) ->
                    AppRunSummary(
                        app = app,
                        steps = rows.size,
                        failed = rows.count { !it.executed },
                    )
                }
                .sortedWith(compareByDescending<AppRunSummary> { it.steps }.thenBy { it.app })
        }
    }
}
