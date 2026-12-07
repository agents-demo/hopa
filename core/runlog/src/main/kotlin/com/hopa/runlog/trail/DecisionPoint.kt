package com.hopa.runlog.trail

/** Where in a turn a decision was taken. Kept small on purpose. */
object DecisionPoint {
    /** Answer with a plan to approve, or run now. */
    const val PLAN: String = "turn.plan"

    /** Which rung answered the turn: recipe, graph, command, tree or model. */
    const val SOURCE: String = "turn.source"

    /** The next action a policy proposed for this step. */
    const val PROPOSE: String = "step.propose"

    /** A decision layer changed or held the step. */
    const val LAYER: String = "step.layer"

    /** Code replaced the proposed action with another one. */
    const val REWRITE: String = "step.rewrite"

    /** A loop rule redirected or stopped the step. */
    const val GUARD: String = "step.guard"

    /** The person (or a rule) allowed or refused the action. */
    const val APPROVAL: String = "step.approval"

    /** How the turn ended: done, asked, stopped or failed. */
    const val END: String = "turn.end"
}
