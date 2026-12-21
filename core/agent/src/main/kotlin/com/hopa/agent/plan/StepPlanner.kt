package com.hopa.agent.plan

/**
 * Plans the next step of a goal, one app at a time (ADR-0037, revised). Each
 * call reads the results of the steps that already ran and returns the next
 * step: an anchor mission for an anchor-supported app, a model-loop goal for
 * an app the anchors do not cover, or [PlannedStep.Done] - with the tokens
 * the call spent, so the turn's budget counts planning like every model call.
 */
fun interface StepPlanner {
    /**
     * The next step, or null when the planner has no answer (a failed or empty
     * reply). The orchestrator never reads null as "done": on the first step
     * the general loop still tries the whole goal, after a step finished the
     * scenario stops with an honest error.
     */
    suspend fun next(goal: String, results: List<MissionResult>, collected: Map<String, String>): PlanDecision
}
