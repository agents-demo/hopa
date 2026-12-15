package com.hopa.agent.decision.anchor

import com.hopa.agent.decision.Decision
import com.hopa.agent.decision.DecisionInput
import com.hopa.agent.decision.DecisionOutcome
import com.hopa.agent.decision.DecisionPolicy
import com.hopa.agent.decision.tree.TreeRankerDecisionPolicy
import com.hopa.contracts.error.ErrorCodes
import com.hopa.contracts.error.HopaError

/**
 * The anchor rung with an on-device decision-model fallback.
 *
 * The anchor answers as it always did. When it reaches an error state (the
 * repeat guard), a state timeout, or ASK_MODEL (the rules abstain), the step is
 * decided by the mmBert tree ranker instead, and the fallback latches for the
 * rest of the turn: every later step is decided by the decision model and the
 * anchor is not consulted again. A latched step never falls through to the
 * rungs behind it (the standalone tree rung, the model, the cloud): when the
 * decision model has no safe step, the turn ends with an honest error. A
 * confident "task complete" candidate ends the turn with an honest answer that
 * asks the person to check the screen, not with a blocked error.
 *
 * Every fallback decide runs under the tree policy's own per-call budget, and
 * the fallback window is capped at [maxFallbackSteps] steps. With the fallback
 * disabled, unavailable (no weights) or switched off mid-turn, the anchor's
 * outcome is returned unchanged and the fallback never latches, so a phone
 * without the model behaves exactly as before.
 */
class AnchorWithTreeFallbackPolicy(
    private val anchor: AnchorDecisionPolicy,
    private val fallback: TreeRankerDecisionPolicy,
    private val enabled: suspend () -> Boolean = { true },
    private val maxFallbackSteps: Int = DEFAULT_MAX_FALLBACK_STEPS,
    /** One line per trigger, for logcat and the run's diagnostics; no screen text. */
    private val onRoute: (String) -> Unit = {},
) : DecisionPolicy {

    /** The receipt names the rung that actually answered ("tree" after the latch). */
    override val name: String = "anchors+tree"

    /** Set once by the trigger; its presence IS the latch for this turn. */
    private var trigger: AnchorDecisionPolicy.Failure? = null
    private var fallbackSteps = 0

    override suspend fun decide(input: DecisionInput): DecisionOutcome {
        val latched = trigger
        if (latched == null) {
            val anchorOutcome = anchor.decide(input)
            val found = anchor.lastFailure
            if (found == null ||
                anchorOutcome.decision is Decision.Act ||
                anchorOutcome.decision is Decision.Ask
            ) {
                return anchorOutcome
            }
            if (!fallbackEnabled()) return anchorOutcome
            val probe = fallback.evaluate(input)
            if (probe.isUnavailable()) return anchorOutcome
            trigger = found
            onRoute("fallback:${found.wire} step=${input.step}")
            return fallbackStep(found, input, probe)
        }
        if (!fallbackEnabled()) {
            // The toggle was switched off after the latch: go back to the
            // anchor instead of turning the disabled fallback into an error.
            resetLatch()
            return decide(input)
        }
        return fallbackStep(latched, input)
    }

    private suspend fun fallbackStep(
        failure: AnchorDecisionPolicy.Failure,
        input: DecisionInput,
        initial: TreeRankerDecisionPolicy.Evaluation? = null,
    ): DecisionOutcome {
        val handoff = listOf("$name: ${failure.wire}")

        if (input.atStepLimit) {
            return DecisionOutcome(
                Decision.Say(
                    "The anchor could not finish this goal (${failure.wire}) and the on-device decision " +
                        "model did not finish it before the step limit.",
                    error = HopaError(ErrorCodes.TIMEOUT, "fallback step limit"),
                ),
                policy = fallback.name,
                handoffs = handoff,
            )
        }
        if (fallbackSteps >= maxFallbackSteps) {
            return DecisionOutcome(
                Decision.Failed(
                    HopaError(
                        ErrorCodes.BLOCKED,
                        "the anchor failed (${failure.wire}) and the decision model did not finish within " +
                            "$maxFallbackSteps steps",
                    ),
                ),
                policy = fallback.name,
                handoffs = handoff,
            )
        }

        val eval = initial ?: fallback.evaluate(input)
        if (eval.isUnavailable()) {
            // The model became unavailable after the latch: restore the anchor
            // path instead of ending the turn with a disabled-model error.
            resetLatch()
            return decide(input)
        }
        fallbackSteps++
        val outcome = eval.outcome
        if (outcome.decision is Decision.Act) {
            return outcome.copy(policy = fallback.name, handoffs = handoff + outcome.handoffs)
        }
        if (eval.missReason == GOAL_DONE_CANDIDATE) {
            return DecisionOutcome(
                Decision.Say(
                    "The anchor failed (${failure.wire}); the on-device decision model says the goal appears " +
                        "complete on this screen. Check the screen before moving on.",
                ),
                policy = fallback.name,
                handoffs = handoff + outcome.handoffs,
                why = "The on-device ranker was confident the task is complete.",
            )
        }
        val reason = eval.missReason?.let { " ($it)" }.orEmpty()
        return DecisionOutcome(
            Decision.Failed(
                HopaError(
                    ErrorCodes.BLOCKED,
                    "the anchor failed (${failure.wire}) and the on-device decision model has no safe step " +
                        "on this screen$reason",
                ),
            ),
            policy = fallback.name,
            handoffs = handoff + outcome.handoffs,
        )
    }

    private suspend fun fallbackEnabled(): Boolean = runCatching { enabled() }.getOrDefault(false)

    private fun resetLatch() {
        trigger = null
        fallbackSteps = 0
    }

    private fun TreeRankerDecisionPolicy.Evaluation.isUnavailable(): Boolean =
        missReason == DISABLED || missReason == SCORER_UNAVAILABLE

    companion object {
        const val DEFAULT_MAX_FALLBACK_STEPS = 12
        private const val DISABLED = "disabled"
        private const val SCORER_UNAVAILABLE = "scorer_unavailable"
        private const val GOAL_DONE_CANDIDATE = "goal_done_candidate"
    }
}
