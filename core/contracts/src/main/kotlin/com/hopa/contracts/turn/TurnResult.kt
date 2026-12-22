package com.hopa.contracts.turn

import com.hopa.contracts.error.HopaError
import com.hopa.contracts.model.ModelUsage
import com.hopa.contracts.wire.RunRecord

data class TurnResult(
    val answer: String,
    val records: List<RunRecord> = emptyList(),
    val narration: List<String> = emptyList(),
    val options: List<String> = emptyList(),
    val error: HopaError? = null,
    val usage: ModelUsage = ModelUsage(),
    /** Typed app calls that ran; empty when the turn used taps or the web. */
    val functionResults: List<AppFunctionResult> = emptyList(),
    /**
     * Which policies answered a step, in no particular order: "anchors",
     * "command", "model". The receipt names the path from this, not from a guess.
     */
    val sources: Set<String> = emptySet(),
    /** Step index -> the policy that decided it ("anchors", "model", ...). */
    val stepSources: Map<Int, String> = emptyMap(),
    /** Step index -> why earlier rungs passed it on ("anchors: unknown screen"). */
    val handoffs: Map<Int, List<String>> = emptyMap(),
    /** True when the question is an anchor approval question; the app shows it as a popup. */
    val needsApproval: Boolean = false,
)
