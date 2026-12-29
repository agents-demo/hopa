package com.hopa.agent.decision.hybrid

import com.hopa.agent.decision.Decision
import com.hopa.agent.decision.DecisionInput
import com.hopa.agent.decision.DecisionOutcome
import com.hopa.agent.decision.DecisionPolicy
import com.hopa.contracts.error.ErrorCodes
import com.hopa.contracts.error.HopaError
import java.io.Closeable

/**
 * Chain-compatible monotone wrapper around [HybridVlmDecisionPolicy] for
 * non-anchor goals routed through `ChainDecisionPolicy` (`modelStep` or the
 * classic turn chain).
 *
 * - Runs packed mmBERT + lazy CPU-only VLM directly on every step.
 * - On [HybridVlmDecisionPolicy.HybridEval.Escalate], releases lazy VLM weights
 *   immediately, latches `escalatedReason`, and returns [Decision.NoPath] (when
 *   [hasRemoteFallback] is true) so `ChainDecisionPolicy` hands off monotonically
 *   to the remote model with zero ping-pong back to Hybrid.
 * - Always releases lazy VLM weights on [close] (turn end).
 */
class HybridChainDecisionPolicy(
    private val hybrid: HybridVlmDecisionPolicy,
    private val hasRemoteFallback: () -> Boolean = { false },
    private val enabled: suspend () -> Boolean = { true },
    private val onRoute: (String) -> Unit = {},
) : DecisionPolicy, Closeable {

    override val name: String = hybrid.name

    private var escalatedReason: String? = null

    override suspend fun decide(input: DecisionInput): DecisionOutcome {
        val latched = escalatedReason
        if (latched != null) {
            return DecisionOutcome(
                decision = Decision.NoPath,
                policy = name,
                handoffs = listOf("$name: $latched"),
            )
        }
        if (!runCatching { enabled() }.getOrDefault(false)) {
            return DecisionOutcome(decision = Decision.NoPath, policy = name)
        }
        return when (val ev = hybrid.evaluate(input)) {
            is HybridVlmDecisionPolicy.HybridEval.Outcome -> {
                val out = ev.value
                if (out.decision is Decision.Say || out.decision is Decision.Failed) {
                    hybrid.release()
                }
                out.copy(policy = out.policy?.takeIf { it.isNotBlank() } ?: hybrid.name)
            }
            is HybridVlmDecisionPolicy.HybridEval.Escalate -> {
                hybrid.release()
                val wire = ev.reason.wire
                val summary = hybrid.escalationSummary()
                onRoute("escalate:$wire step=${input.step}")
                val handoffs = listOf("${hybrid.name}: $wire") +
                    if (summary.isNotBlank()) listOf("hybrid_summary: $summary") else emptyList()
                if (hasRemoteFallback()) {
                    escalatedReason = wire
                    DecisionOutcome(
                        decision = Decision.NoPath,
                        policy = HybridVlmDecisionPolicy.POLICY_ESC,
                        handoffs = handoffs,
                        why = "Hybrid failed ($wire: ${ev.detail}); escalating to remote model. $summary",
                    )
                } else {
                    DecisionOutcome(
                        decision = Decision.Failed(
                            HopaError(ErrorCodes.BLOCKED, "hybrid failed ($wire): ${ev.detail}"),
                        ),
                        policy = HybridVlmDecisionPolicy.POLICY_ESC,
                        handoffs = handoffs,
                        why = ev.detail,
                    )
                }
            }
        }
    }

    override fun close() {
        hybrid.release()
    }
}
