package com.hopa.agent.plan

import com.hopa.contracts.model.ModelUsage

/**
 * One planner call's answer: the next [step] (null = stop honestly) and the
 * tokens the call spent, so the turn's usage and the daily budget count the
 * planner like every other model call. Template planners spend nothing.
 */
data class PlanDecision(
    val step: PlannedStep?,
    val usage: ModelUsage = ModelUsage(),
)
