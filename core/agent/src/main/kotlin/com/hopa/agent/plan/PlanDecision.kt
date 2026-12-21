package com.hopa.agent.plan

import com.hopa.contracts.error.HopaError
import com.hopa.contracts.model.ModelUsage

/**
 * One planner call's answer: the next [step] (null with [error] set = the
 * planner could not answer and the scenario must stop honestly) and the tokens
 * the call spent, so the turn's usage and the daily budget count the planner
 * like every other model call. A planner that runs no model spends nothing.
 */
data class PlanDecision(
    val step: PlannedStep?,
    val usage: ModelUsage = ModelUsage(),
    val error: HopaError? = null,
)
