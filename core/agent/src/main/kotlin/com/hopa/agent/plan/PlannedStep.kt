package com.hopa.agent.plan

/**
 * One decision of the step planner (ADR-0037, revised): the model interpreted
 * the goal and picked the next app. Either the app is anchor-supported and the
 * planner formalized a mission for it (validated against the app's own
 * patterns before anything runs), or the app is not anchor-supported and the
 * general loop drives it completely (external app + the device interface), or
 * the goal is already answered.
 */
sealed class PlannedStep {
    /** The anchor executes this formalized mission; the app was decided here. */
    data class Anchor(
        val app: String,
        val mission: String,
        /** `<app>.<slot>` values the step requires from earlier steps. */
        val needs: List<String> = emptyList(),
    ) : PlannedStep()

    /** No anchor covers this app: the general agent loop runs the goal. */
    data class Model(val goal: String) : PlannedStep()

    /** The goal is answered; [answer] is what the person reads. */
    data class Done(val answer: String = "") : PlannedStep()
}
