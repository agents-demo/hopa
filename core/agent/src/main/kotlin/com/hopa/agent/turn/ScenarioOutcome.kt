package com.hopa.agent.turn

import com.hopa.agent.plan.MissionResult
import com.hopa.contracts.error.HopaError
import com.hopa.contracts.wire.RunRecord

/**
 * What a whole scenario run produced (ADR-0037): the merged records and
 * step notes of every anchor mission, plus the values the finished screens
 * carried (e.g. maps' ETA).
 */
data class ScenarioOutcome(
    val answer: String,
    val records: List<RunRecord> = emptyList(),
    val narration: List<String> = emptyList(),
    val error: HopaError? = null,
    /** The values every finished screen carried, merged across steps. */
    val collected: Map<String, String> = emptyMap(),
    val steps: List<MissionResult> = emptyList(),
    val stepSources: Map<Int, String> = emptyMap(),
    val handoffs: Map<Int, List<String>> = emptyMap(),
)
