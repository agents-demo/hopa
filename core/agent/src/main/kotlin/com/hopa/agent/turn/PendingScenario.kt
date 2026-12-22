package com.hopa.agent.turn

import com.hopa.agent.decision.anchor.AnchorApprovalStore
import com.hopa.agent.plan.MissionPlan
import com.hopa.agent.plan.MissionResult

/**
 * A scenario suspended on a question the person must answer (ADR-0037,
 * revised): the anchor asked (Send, a delete) and the turn ended with the
 * question's options. The person's answer arrives as a new turn whose goal is
 * one of the exact option texts; the runner resumes the reviewed step through
 * the shared [approvals] store and then continues the remaining steps. The
 * approval store keeps the identity: a bare "Yes" typed elsewhere never
 * matches, and [AnchorApprovalStore.take] makes the send run exactly once.
 */
data class PendingScenario(
    /** The fixed plan when the caller supplied one; empty steps = the planner supplies them. */
    val plan: MissionPlan,
    /** The step that asked, 0-based. */
    val stepIndex: Int,
    /** The anchor app whose step asked. */
    val app: String,
    /** The formalized mission of the step that asked; empty for a general-loop step. */
    val mission: String = "",
    /** The steps that already finished, carried into the resumed turn. */
    val results: List<MissionResult>,
    /** The values the finished screens carried, carried into the resumed turn. */
    val collected: Map<String, String>,
    /** The question the person saw. */
    val question: String,
    /** The shared approval store: the answer resumes through it, exactly once. */
    val approvals: AnchorApprovalStore,
    /** True when the steps came from the planner (not a fixed plan). */
    val planned: Boolean,
)
