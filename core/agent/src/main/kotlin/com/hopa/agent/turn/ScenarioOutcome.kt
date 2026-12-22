package com.hopa.agent.turn

import com.hopa.agent.plan.MissionResult
import com.hopa.contracts.error.HopaError
import com.hopa.contracts.wire.RunRecord

/**
 * What a whole scenario run produced (ADR-0037, revised): the merged records
 * and step notes of every step - anchor missions and model-loop steps - plus
 * the values the finished screens carried (e.g. maps' ETA). When a step asked
 * the person and no one could answer in the turn, [options] carries the
 * question and [pending] the state the answer resumes.
 */
data class ScenarioOutcome(
    val answer: String,
    val records: List<RunRecord> = emptyList(),
    val narration: List<String> = emptyList(),
    val error: HopaError? = null,
    /** A question the person must answer; empty when the scenario ran through. */
    val options: List<String> = emptyList(),
    /** The values every finished screen carried, merged across steps. */
    val collected: Map<String, String> = emptyMap(),
    val steps: List<MissionResult> = emptyList(),
    val stepSources: Map<Int, String> = emptyMap(),
    val handoffs: Map<Int, List<String>> = emptyMap(),
    /** The tokens the planner calls spent; anchor steps spend none. */
    val usage: com.hopa.contracts.model.ModelUsage = com.hopa.contracts.model.ModelUsage(),
    /** Present when the scenario suspended on [options]; the answer resumes it. */
    val pending: PendingScenario? = null,
    /** True when [options] is an anchor approval question the caller should show as a popup. */
    val needsApproval: Boolean = false,
)
