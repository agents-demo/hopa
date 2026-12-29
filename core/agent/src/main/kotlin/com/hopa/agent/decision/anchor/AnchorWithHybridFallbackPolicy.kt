package com.hopa.agent.decision.anchor

import com.hopa.agent.decision.Decision
import com.hopa.agent.decision.DecisionInput
import com.hopa.agent.decision.DecisionOutcome
import com.hopa.agent.decision.DecisionPolicy
import com.hopa.agent.decision.hybrid.HybridVlmDecisionPolicy
import com.hopa.contracts.error.ErrorCodes
import com.hopa.contracts.error.HopaError

/**
 * 3-tier monotone escalation ladder:
 *
 *   1. Anchor ([AnchorDecisionPolicy])
 *   2. Hybrid ([HybridVlmDecisionPolicy]: packed mmBERT + lazy CPU-only VLM)
 *   3. Remote big model (Tier 3, configured in HOPA Settings page)
 *
 * Locked design rules:
 * - Hybrid triggers on anchor `ERROR`, `TIMEOUT`, `ASK_MODEL`, **and `NoPath`**
 *   (uncovered goals).
 * - Approvals/refusals (`ErrorCodes.REFUSED` or `Decision.Ask`) are final and
 *   NEVER escalate to Hybrid or Remote.
 * - On any Hybrid Tier A/B/C failure:
 *   - Releases the lazy-loaded VLM weights immediately (`hybrid.release()`).
 *   - If [hasRemoteFallback] is true, returns [Decision.NoPath] with handoff tag
 *     `"hybrid:<reason>"` and latches `escalated = true` so the remaining steps
 *     stay on the remote model (zero ping-pong back to Anchor or Hybrid).
 *   - If [hasRemoteFallback] is false, returns [Decision.Failed] honestly.
 */
class AnchorWithHybridFallbackPolicy(
    private val anchor: AnchorDecisionPolicy,
    private val hybrid: HybridVlmDecisionPolicy,
    private val hasRemoteFallback: () -> Boolean = { false },
    private val enabled: suspend () -> Boolean = { true },
    private val onRoute: (String) -> Unit = {},
) : DecisionPolicy {

    override val name: String = "anchors+hybrid"

    private var trigger: String? = null
    private var escalatedReason: String? = null

    override suspend fun decide(input: DecisionInput): DecisionOutcome {
        // Monotone ladder: once escalated to Tier 3 remote, stay on remote.
        val doneReason = escalatedReason
        if (doneReason != null) {
            return DecisionOutcome(
                Decision.NoPath,
                policy = name,
                handoffs = listOf("hybrid: $doneReason"),
            )
        }

        val latched = trigger
        if (latched == null) {
            val anchorOutcome = anchor.decide(input)
            return routeInitialAnchorOutcome(anchorOutcome, anchor.lastFailure?.wire, input)
        }

        if (!hybridEnabled()) {
            hybrid.release()
            trigger = null
            return decide(input)
        }
        return runHybridStep(latched, input)
    }

    internal suspend fun routeInitialAnchorOutcome(
        anchorOutcome: DecisionOutcome,
        lastFailureWire: String?,
        input: DecisionInput,
    ): DecisionOutcome {
        val decision = anchorOutcome.decision
        // Anchor succeeded, asked the user, or was refused -> final for this step.
        if (decision is Decision.Act || decision is Decision.Ask) {
            return anchorOutcome
        }
        if (decision is Decision.Failed && decision.error.code == ErrorCodes.REFUSED) {
            return anchorOutcome
        }
        val foundTrigger = lastFailureWire ?: if (decision is Decision.NoPath) {
            TRIGGER_NO_PATH
        } else {
            null
        }
        if (foundTrigger == null || !hybridEnabled()) {
            return anchorOutcome
        }
        trigger = foundTrigger
        onRoute("hybrid:$foundTrigger step=${input.step}")
        return runHybridStep(foundTrigger, input)
    }

    private suspend fun runHybridStep(anchorTrigger: String, input: DecisionInput): DecisionOutcome {
        val anchorHandoff = listOf("$name: $anchorTrigger")
        return when (val ev = hybrid.evaluate(input)) {
            is HybridVlmDecisionPolicy.HybridEval.Outcome -> {
                val out = ev.value
                // Lazy lifecycle: release VLM as soon as Hybrid finishes the turn.
                if (out.decision is Decision.Say || out.decision is Decision.Failed) {
                    hybrid.release()
                }
                out.copy(policy = out.policy?.takeIf { it.isNotBlank() } ?: hybrid.name, handoffs = anchorHandoff + out.handoffs)
            }
            is HybridVlmDecisionPolicy.HybridEval.Escalate -> {
                // Lazy lifecycle: always free VLM weights before handing off to Tier 3.
                hybrid.release()
                val wire = ev.reason.wire
                val summary = hybrid.escalationSummary()
                onRoute("escalate:$wire step=${input.step}")
                val handoffs = anchorHandoff + "${hybrid.name}: $wire" +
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
                            HopaError(
                                ErrorCodes.BLOCKED,
                                "anchor triggered ($anchorTrigger) and hybrid failed ($wire): ${ev.detail}",
                            ),
                        ),
                        policy = HybridVlmDecisionPolicy.POLICY_ESC,
                        handoffs = handoffs,
                        why = ev.detail,
                    )
                }
            }
        }
    }

    private suspend fun hybridEnabled(): Boolean = runCatching { enabled() }.getOrDefault(false)

    companion object {
        const val TRIGGER_NO_PATH = "anchor_no_path"
    }
}
