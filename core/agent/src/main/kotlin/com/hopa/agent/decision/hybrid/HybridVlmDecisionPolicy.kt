package com.hopa.agent.decision.hybrid

import com.hopa.agent.decision.Decision
import com.hopa.agent.decision.DecisionInput
import com.hopa.agent.decision.DecisionOutcome
import com.hopa.agent.decision.DecisionPolicy
import com.hopa.agent.decision.tree.ScorerConfidence
import com.hopa.agent.decision.tree.TreeCandidate
import com.hopa.agent.decision.tree.TreeCandidates
import com.hopa.contracts.error.ErrorCodes
import com.hopa.contracts.error.HopaError
import com.hopa.contracts.model.ActionScorer
import com.hopa.contracts.wire.Action
import com.hopa.contracts.wire.Observation
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.Locale

/**
 * Tier 2 of the HOPA ladder: packed-attention mmBERT fast path + lazy CPU-only
 * in-process VLM fallback + Tier A/B/C failure detection.
 *
 * When a step cannot be completed safely, [evaluate] returns
 * [HybridEval.Escalate] carrying the exact [HybridFailureReason] and diagnostic
 * summary so [com.hopa.agent.decision.anchor.AnchorWithHybridFallbackPolicy]
 * can lift the latch and escalate monotonically to Tier 3 (remote model).
 */
class HybridVlmDecisionPolicy(
    private val scorer: suspend () -> ActionScorer?,
    private val vlm: HybridVlmPort? = null,
    private val budget: HybridBudget = HybridBudget(),
    private val minProbability: Double = 0.30,
    private val minMargin: Double = 0.10,
    private val topKForVlm: Int = 8,
    private val clock: () -> Long = { System.currentTimeMillis() },
    /** Optional hook reporting unsatisfied form/date/time rows for Tier C false-done checks. */
    private val hasUnsatisfiedFields: (DecisionInput) -> Boolean = { false },
    private val onOutcome: (String) -> Unit = {},
) : DecisionPolicy {

    override val name: String = "hybrid"

    val tracker: HybridProgressTracker = HybridProgressTracker(budget = budget, clock = clock)

    sealed interface HybridEval {
        data class Outcome(val value: DecisionOutcome) : HybridEval

        data class Escalate(
            val reason: HybridFailureReason,
            val detail: String,
        ) : HybridEval
    }

    override suspend fun decide(input: DecisionInput): DecisionOutcome = when (val ev = evaluate(input)) {
        is HybridEval.Outcome -> ev.value
        is HybridEval.Escalate -> DecisionOutcome(
            decision = Decision.Failed(
                HopaError(ErrorCodes.BLOCKED, "hybrid failed (${ev.reason.wire}): ${ev.detail}"),
            ),
            policy = name,
            handoffs = listOf("$name: ${ev.reason.wire}"),
            why = ev.detail,
        )
    }

    /** Free lazy-loaded VLM weights immediately (idempotent). */
    fun release() {
        runCatching { vlm?.release() }
    }

    suspend fun evaluate(input: DecisionInput): HybridEval {
        if (input.atStepLimit) {
            return HybridEval.Escalate(
                HybridFailureReason.STEP_LIMIT,
                "turn reached step limit (${tracker.summary()})",
            )
        }
        val budgetFail = tracker.checkBudget()
        if (budgetFail != null) {
            return HybridEval.Escalate(budgetFail, "hybrid budget exceeded (${tracker.summary()})")
        }
        val observation = input.observation
        val screenHash = observation?.let(::screenSignature).orEmpty()
        val loopFail = tracker.observeBeforeAction(screenHash)
        if (loopFail != null) {
            return HybridEval.Escalate(loopFail, "progress stalled (${tracker.summary()})")
        }

        // 1. Try fast packed-attention mmBERT ranking first (zero VLM load when confident!).
        val topCandidates = mutableListOf<String>()
        var mmbertMiss = "no_observation"
        if (observation != null) {
            val candidates = TreeCandidates.build(input.context.goal, observation)
            if (candidates.size >= 2) {
                val engine = runCatching { scorer() }.getOrNull()
                if (engine != null) {
                    val summary = TreeCandidates.summary(observation)
                    val labels = candidates.map { it.label }
                    val scores = runCatching {
                        withContext(Dispatchers.Default) {
                            engine.score(input.context.goal, summary, labels)
                        }
                    }.getOrNull()
                    if (scores != null && scores.size >= candidates.size) {
                        val rankedIdx = candidates.indices
                            .filter { scores[it].isFinite() && scores[it] > ScorerConfidence.VETO_FLOOR }
                            .sortedByDescending { scores[it] }
                        rankedIdx.take(topKForVlm).forEach { topCandidates += labels[it] }
                        val assess = ScorerConfidence.assess(
                            scores = scores.copyOf(candidates.size),
                            minConfidence = minProbability,
                            minMargin = minMargin,
                        )
                        mmbertMiss = assess.missReason ?: "unusable_candidate"
                        if (assess.topIndex >= 0 && assess.missReason == null) {
                            val chosen = candidates[assess.topIndex]
                            val action = safeActionFor(chosen, input.context.goal)
                            if (action != null) {
                                val sig = actionSig(action)
                                tracker.recordAction(action.kind, sig)
                                onOutcome("mmbert act: ${chosen.label} p=${fmt(assess.topProbability)}")
                                return HybridEval.Outcome(
                                    DecisionOutcome(
                                        decision = Decision.Act(action),
                                        policy = name,
                                        why = "Packed mmBERT picked ${chosen.label} (p=${fmt(assess.topProbability)}).",
                                    ),
                                )
                            }
                            mmbertMiss = if (chosen.kind == TreeCandidate.Kind.DONE) "goal_done_candidate" else "risky_or_unresolved"
                        }
                    } else {
                        mmbertMiss = "scorer_error"
                    }
                } else {
                    mmbertMiss = "scorer_unavailable"
                }
            } else {
                mmbertMiss = "insufficient_candidates"
            }
        }

        // 2. Lazy-load in-process local VLM only when mmBERT cannot safely act.
        val vlmPort = vlm
            ?: return HybridEval.Escalate(
                HybridFailureReason.LOW_CONFIDENCE_NO_VLM,
                "mmBERT skipped ($mmbertMiss) and no local VLM is configured",
            )
        val note = "mmbert_miss=$mmbertMiss; ${tracker.summary()}"
        val reply = runCatching { vlmPort.decideStep(input, topCandidates, note) }
            .getOrElse { err ->
                val msg = err.message.orEmpty()
                val reason = if (msg.contains("thermal", ignoreCase = true) || msg.contains("oom", ignoreCase = true)) {
                    HybridFailureReason.THERMAL_OR_OOM
                } else {
                    HybridFailureReason.NATIVE_ERROR
                }
                return HybridEval.Escalate(reason, msg.ifBlank { err::class.simpleName ?: "vlm error" })
            }

        return when (reply) {
            is VlmStepReply.Act -> {
                tracker.recordAction(reply.action.kind, actionSig(reply.action))
                onOutcome("vlm act: ${reply.action.kind}")
                HybridEval.Outcome(
                    DecisionOutcome(
                        decision = Decision.Act(reply.action),
                        policy = name,
                        why = reply.why.ifBlank { "Local VLM acted after mmBERT skipped ($mmbertMiss)." },
                    ),
                )
            }
            is VlmStepReply.Ask -> HybridEval.Outcome(
                DecisionOutcome(
                    decision = Decision.Ask(reply.question, reply.options, reply.needsApproval),
                    policy = name,
                    why = "Local VLM requested user confirmation.",
                ),
            )
            is VlmStepReply.Done -> {
                val falseDone = tracker.checkDoneClaim(
                    goal = input.context.goal,
                    answer = reply.answer,
                    hasUnsatisfiedFields = runCatching { hasUnsatisfiedFields(input) }.getOrDefault(false),
                )
                if (falseDone != null) {
                    onOutcome("vlm false-done blocked: ${falseDone.wire}")
                    return HybridEval.Escalate(
                        falseDone,
                        "rejected premature done (${reply.answer.take(80)}; ${tracker.summary()})",
                    )
                }
                onOutcome("vlm done")
                HybridEval.Outcome(
                    DecisionOutcome(
                        decision = Decision.Say(reply.answer),
                        policy = name,
                        why = reply.why.ifBlank { "Local VLM completed the goal (passed Tier C checks)." },
                    ),
                )
            }
            is VlmStepReply.Failed -> {
                onOutcome("vlm failed: ${reply.reason.wire}")
                HybridEval.Escalate(reply.reason, reply.detail.ifBlank { tracker.summary() })
            }
        }
    }

    private fun safeActionFor(candidate: TreeCandidate, goal: String): Action? {
        if (candidate.kind == TreeCandidate.Kind.DONE) return null
        val text = "${candidate.label} ${candidate.screenLabel}".lowercase(Locale.US)
        if (RISKY.any { text.contains(it) }) return null
        if (candidate.kind == TreeCandidate.Kind.TYPE) {
            val g = goal.lowercase(Locale.US)
            if (TYPING.none { g.contains(it) } || candidate.text.isNullOrBlank()) return null
        }
        return when (candidate.kind) {
            TreeCandidate.Kind.TAP -> Action(
                kind = "ui.tap",
                ref = candidate.ref,
                x = candidate.x.takeIf { it > 0 },
                y = candidate.y.takeIf { it > 0 },
            )
            TreeCandidate.Kind.TYPE -> Action(
                kind = "ui.type",
                ref = candidate.ref,
                text = candidate.text,
            )
            TreeCandidate.Kind.SCROLL -> Action(kind = "ui.scroll", direction = "down")
            TreeCandidate.Kind.BACK -> Action(kind = "ui.back")
            TreeCandidate.Kind.HOME -> Action(kind = "ui.home")
            TreeCandidate.Kind.DONE -> null
        }
    }

    private fun screenSignature(obs: Observation): String = buildString {
        append(obs.app)
        append('|')
        append(obs.tree.text)
        append('|')
        append(obs.tree.children.size)
        for (c in obs.tree.children.take(12)) {
            append(':')
            append(c.id.ifBlank { c.text.take(16) })
        }
    }

    private fun actionSig(action: Action): String =
        "${action.kind}|${action.ref}|${action.text}|${action.app}|${action.x},${action.y}|${action.direction}"

    private fun fmt(v: Double): String = String.format(Locale.US, "%.2f", v)

    private companion object {
        val RISKY = listOf(
            "send", "delete", "remove", "erase", "reset", "uninstall", "format",
            "buy", "pay", "purchase", "checkout", "confirm", "authorize",
            "call", "dial", "share", "post", "publish", "block", "report",
        )
        val TYPING = listOf(
            "type ", "enter ", "search ", "search for", "write ", "fill ",
            "message", "text ", "say ", "send ",
        )
    }
}
