package com.hopa.agent.plan

import com.hopa.contracts.ports.InstalledApp

/** Where an approved plan is in its life, independent of the model loop. */
enum class PlanState { PROPOSED, APPROVED, RUNNING, DONE, FAILED }

/**
 * One plan step, scoped to the app it talks about when a plan line names an
 * installed app. The app is a hint for the receipt and progress UI; the model
 * still decides each action inside the loop.
 */
data class AppPlanStep(
    val goal: String,
    val app: String = "",
)

/**
 * The app-scoped plan the person approves. [lines] keeps the exact text the
 * plan card already shows; [state] is the one field that moves from proposed to
 * approved and, when a run is tracked, to running/done/failed.
 */
data class AppPlan(
    val goal: String,
    val steps: List<AppPlanStep>,
    val state: PlanState = PlanState.PROPOSED,
) {
    val lines: List<String> get() = steps.map { it.goal }

    fun approve(): AppPlan = copy(state = PlanState.APPROVED)

    fun start(): AppPlan = copy(state = PlanState.RUNNING)

    fun finish(failed: Boolean): AppPlan = copy(
        state = if (failed) PlanState.FAILED else PlanState.DONE,
    )

    companion object {
        /** Attach an installed package when the line names the app's label. */
        fun of(goal: String, lines: List<String>, installed: List<InstalledApp>): AppPlan = AppPlan(
            goal = goal,
            steps = lines.map { line ->
                val app = installed.firstOrNull { candidate ->
                    val label = candidate.label.trim()
                    label.length >= 3 && line.contains(label, ignoreCase = true)
                }?.packageName.orEmpty()
                AppPlanStep(goal = line, app = app)
            },
        )
    }
}
