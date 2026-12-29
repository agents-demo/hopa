package com.hopa.agent.decision.graph

import com.hopa.agent.decision.Decision
import com.hopa.agent.decision.DecisionInput
import com.hopa.agent.decision.DecisionOutcome
import com.hopa.agent.decision.DecisionPolicy

/**
 * Try each policy in order and take the first that is not [Decision.NoPath].
 *
 * This is the whole ladder: a graph, then a smaller model, then a bigger one.
 * A policy that fails outright stops the chain - only "I do not know this
 * screen" moves on.
 */
class ChainDecisionPolicy(
    private val policies: List<DecisionPolicy>,
) : DecisionPolicy {
    override val name: String = policies.joinToString("/") { it.name }

    override suspend fun decide(input: DecisionInput): DecisionOutcome {
        var last: DecisionOutcome? = null
        // Why each rung passed, so the step that runs says who gave up before it.
        val passed = mutableListOf<String>()
        val handoffs = mutableListOf<String>()
        var currentInput = input
        for (policy in policies) {
            val outcome = policy.decide(currentInput)
            if (outcome.decision !is Decision.NoPath) {
                // The trail names the rungs that had nothing, so "why the model"
                // reads "the graph and the command had no path" instead of nothing.
                return outcome.copy(
                    passed = passed + outcome.passed,
                    handoffs = handoffs + outcome.handoffs,
                )
            }
            passed += policy.name
            handoffs += outcome.handoffs
            // Forward concise escalation context (e.g. Hybrid failure reason + summary)
            // into downstream Tier 3 remote prompts.
            val note = outcome.handoffs.filter { it.startsWith("hybrid") }.joinToString(" | ")
            if (note.isNotEmpty()) {
                val baseMem = currentInput.context.memory
                val merged = if (baseMem.contains(note)) {
                    baseMem
                } else if (baseMem.isBlank()) {
                    "Prior escalation: $note"
                } else {
                    "$baseMem\n\nPrior escalation: $note"
                }
                currentInput = currentInput.copy(context = currentInput.context.copy(memory = merged))
            }
            last = outcome
        }
        return (last ?: DecisionOutcome(Decision.NoPath)).copy(
            passed = passed.toList(),
            handoffs = handoffs,
        )
    }
}
