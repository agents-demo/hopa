package com.hopa.agent.decision.hybrid

import com.hopa.agent.decision.DecisionInput
import com.hopa.contracts.wire.Action

/**
 * Port for the lazy-loaded, in-process local VLM used behind packed mmBERT.
 *
 * Production Android wires this to `LlamaVlmEngine` (JNI `mtmd`, CPU-only, zero HTTP);
 * Mode B host JVM `awbridge` wires the exact same interface to the host native library;
 * unit tests pass deterministic fakes.
 */
interface HybridVlmPort {
    /**
     * Decide one step (or emit Done / Ask / Escalate). Implementations MUST load
     * VLM weights lazily on first call.
     */
    suspend fun decideStep(
        input: DecisionInput,
        topCandidates: List<String>,
        handoffNote: String,
    ): VlmStepReply

    /**
     * Free any lazily loaded VLM + `mmproj` weights. Safe to call multiple times
     * and when the VLM was never loaded.
     */
    fun release() {}
}

sealed interface VlmStepReply {
    data class Act(val action: Action, val why: String = "") : VlmStepReply

    data class Done(val answer: String, val why: String = "") : VlmStepReply

    data class Ask(
        val question: String,
        val options: List<String> = emptyList(),
        val needsApproval: Boolean = false,
    ) : VlmStepReply

    data class Failed(
        val reason: HybridFailureReason,
        val detail: String = "",
    ) : VlmStepReply
}
