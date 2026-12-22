package com.hopa.agent.plan

import com.hopa.contracts.error.HopaError
import com.hopa.contracts.wire.RunRecord

/**
 * One anchor mission in a scenario step: the app it runs in, the filled
 * mission string the anchor parses (the app's template with its slots
 * filled), and what the step sends out or needs from earlier steps.
 * The model plans these (ADR-0037); the anchor executes them through the
 * gate.
 */
data class MissionPlanStep(
    /** The anchor app id ("maps", "gmail"); the runner resolves its data. */
    val app: String,
    /** The mission kind of the template the step fills ("navigate", "send"). */
    val kind: String,
    /** The filled mission string; `<result:...>` slots are resolved at run time. */
    val mission: String,
    /** `<app>.<slot>` values the step requires from earlier steps. */
    val needs: List<String> = emptyList(),
    /** The step sends something out (Gmail Send): the person is asked first. */
    val outward: Boolean = false,
)

/** A sequence of anchor missions the person approved (or a benign one). */
data class MissionPlan(
    val goal: String,
    val steps: List<MissionPlanStep>,
    val state: PlanState = PlanState.PROPOSED,
    val stopOnAppFailure: Boolean = true,
) {
    /** True when any step sends something out (a plan the person must approve). */
    val hasOutward: Boolean get() = steps.any { it.outward }

    fun approve(): MissionPlan = copy(state = PlanState.APPROVED)
}

/** What one scenario step produced. */
data class MissionResult(
    val step: Int,
    val app: String,
    /** SUCCESS, or an honest status: NEEDS_MODEL, NEEDS_USER, UNCONFIRMED, FAILED. */
    val status: String,
    val answer: String = "",
    /** The formalized mission this step ran; empty for a general-loop step. */
    val mission: String = "",
    /** The values the finished screen carried (e.g. maps' ETA). */
    val collected: Map<String, String> = emptyMap(),
    val records: List<RunRecord> = emptyList(),
    val error: HopaError? = null,
)
