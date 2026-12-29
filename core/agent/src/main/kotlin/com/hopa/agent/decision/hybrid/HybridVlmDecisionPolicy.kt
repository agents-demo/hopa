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
    /**
     * Optional history-aware packed scorer hook (`PackedMmBertScorer.scoreWithHistory`)
     * matching `c1_last_f32.gguf`'s training prefix `| prior_actions: `.
     */
    private val scoreWithHistory: (suspend (goal: String, history: String, screen: String, candidates: List<String>) -> FloatArray)? = null,
    private val vlm: HybridVlmPort? = null,
    private val budget: HybridBudget = HybridBudget(),
    private val minProbability: Double = 0.30,
    private val minMargin: Double = 0.10,
    /** Raw-logit OOD floor matching hopa's benchmark guard; prevents softmax over weak negative logits. */
    private val minTopLogit: Double = DEFAULT_MIN_TOP_LOGIT,
    /** Stricter logit floor for mmBERT BACK/HOME actions so weak scores don't back out of forms. */
    private val minNavLogit: Double = DEFAULT_MIN_NAV_LOGIT,
    private val topKForVlm: Int = 8,
    private val clock: () -> Long = { System.currentTimeMillis() },
    /** Hook reporting unsatisfied form/date/time/picker/unsaved-editor state for Tier C false-done checks. */
    private val hasUnsatisfiedFields: (DecisionInput) -> Boolean = { HybridGenericGuards.hasUnsatisfiedFormState(it) },
    private val onOutcome: (String) -> Unit = {},
) : DecisionPolicy {

    override val name: String = "hybrid"

    val tracker: HybridProgressTracker = HybridProgressTracker(budget = budget, clock = clock)
    private var launchedTargetApp: String? = null
    private var cachedGoal: String? = null
    private var cachedParams: Map<String, String> = emptyMap()
    private val datePickerSession = DatePickerSession()
    private val timePickerSession = TimePickerSession()
    private val queryBuffer = QueryObservationBuffer()
    private val usedAutoFillSlots = mutableSetOf<String>()
    private val filledAutoFillValues = mutableSetOf<String>()
    private val filledRefs = mutableSetOf<String>()
    private val slidSliderKeys = mutableSetOf<String>()
    private val recentJsonActions = ArrayDeque<String>()
    private var prohibitedVerbs: Set<String> = emptySet()
    private var lastTapLabel: String = ""
    private var lastTapId: String = ""
    private var vlmLatched: Boolean = false
    private var dupActionHits: Int = 0
    private var triedSaveOnUnsatisfied: Boolean = false
    private var lastMaxNodeScore: Double? = null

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

    /** Compact diagnostic summary passed to Tier 3 remote on escalation (P1 #5). */
    fun escalationSummary(): String = buildString {
        append(tracker.summary())
        val recent = tracker.historyText()
        if (recent.isNotEmpty()) append("; recent=[").append(recent.take(260)).append(']')
        val params = HybridParamExtractor.formatSummary(cachedParams)
        if (params.isNotEmpty()) append("; params={").append(params.take(180)).append('}')
        if (usedAutoFillSlots.isNotEmpty()) {
            append("; filled={").append(usedAutoFillSlots.joinToString(",")).append('}')
        }
        val q = queryBuffer.summary()
        if (q.isNotEmpty()) append("; seen=[").append(q.take(220)).append(']')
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
        val goal = input.context.goal
        if (cachedGoal != goal) {
            cachedGoal = goal
            cachedParams = HybridParamExtractor.extract(goal)
            launchedTargetApp = null
            datePickerSession.reset()
            timePickerSession.reset()
            queryBuffer.reset()
            usedAutoFillSlots.clear()
            filledAutoFillValues.clear()
            filledRefs.clear()
            slidSliderKeys.clear()
            recentJsonActions.clear()
            prohibitedVerbs = HybridFormGuard.prohibitedCommitVerbs(goal)
            lastTapLabel = ""
            lastTapId = ""
            vlmLatched = false
            dupActionHits = 0
            triedSaveOnUnsatisfied = false
            lastMaxNodeScore = null
        }
        val isQuery = HybridQueryGoal.isQueryGoal(goal)
        if (isQuery) {
            queryBuffer.observe(observation)
        }
        val screenHash = observation?.let(::screenSignature).orEmpty()
        val loopFail = tracker.observeBeforeAction(screenHash) ?: tracker.checkActionLoop()
        if (loopFail != null) {
            // Mirror hopa: give the local VLM a chance on loops/stalls before escalating to remote.
            if (vlm != null && !vlmLatched) {
                vlmLatched = true
                onOutcome("vlm latched on ${loopFail.wire}")
            } else {
                return HybridEval.Escalate(loopFail, "progress stalled (${tracker.summary()})")
            }
        }

        // 0a. Generic launcher fast path: launch target app directly instead of scoring launcher icons.
        if (observation != null && HybridHelpers.isLauncherApp(observation.app)) {
            val targetPkg = HybridHelpers.resolveTargetAppPackage(goal)
            if (targetPkg != null && launchedTargetApp != targetPkg && targetPkg !in input.launchedApps) {
                launchedTargetApp = targetPkg
                val action = Action(kind = "ui.launch", app = targetPkg)
                recordStep(action, "open $targetPkg", countTowardStepLimit = false)
                onOutcome("hybrid open_app: $targetPkg")
                return HybridEval.Outcome(
                    DecisionOutcome(
                        decision = Decision.Act(action),
                        policy = POLICY_DET,
                        why = "Target app $targetPkg resolved from goal while on launcher.",
                    ),
                )
            }
        }

        // 0b. Deterministic DatePicker / TimePicker state machines (exempt from VLM step budget).
        datePickerSession.planNext(observation, cachedParams)?.let { (act, why) ->
            recordStep(act, why, countTowardStepLimit = false)
            onOutcome("hybrid datepicker: $why")
            return HybridEval.Outcome(DecisionOutcome(decision = Decision.Act(act), policy = POLICY_DET, why = why))
        }
        timePickerSession.planNext(observation, cachedParams, lastTapLabel, lastTapId)?.let { (act, why) ->
            recordStep(act, why, countTowardStepLimit = false)
            onOutcome("hybrid timepicker: $why")
            return HybridEval.Outcome(DecisionOutcome(decision = Decision.Act(act), policy = POLICY_DET, why = why))
        }
        HybridHelpers.timePickerModeToggleAction(observation)?.let { toggleAction ->
            recordStep(toggleAction, "timepicker text mode", countTowardStepLimit = false)
            onOutcome("hybrid timepicker: mode toggle")
            return HybridEval.Outcome(
                DecisionOutcome(
                    decision = Decision.Act(toggleAction),
                    policy = POLICY_DET,
                    why = "Switched Material TimePicker to keyboard input mode.",
                ),
            )
        }

        // 0c. Deterministic form-filling via HybridParamExtractor + HybridFormGuard (0 ms, 0 VLM calls).
        if (observation != null && !HybridHelpers.isLauncherApp(observation.app)) {
            HybridHelpers.nextAutoFillAction(observation, cachedParams, usedAutoFillSlots, filledRefs, goal)?.let { pick ->
                usedAutoFillSlots += pick.slot
                filledAutoFillValues += pick.value
                pick.action.ref?.let { filledRefs += it }
                val why = "auto-fill ${pick.slot} -> ${pick.fieldLabel}"
                recordStep(pick.action, why, countTowardStepLimit = false)
                onOutcome("hybrid autofill: ${pick.slot}=${pick.value.take(24)}")
                return HybridEval.Outcome(
                    DecisionOutcome(
                        decision = Decision.Act(pick.action),
                        policy = POLICY_DET,
                        why = "Filled '${pick.fieldLabel}' with extracted ${pick.slot}.",
                    ),
                )
            }
        }

        // 0d. Deterministic SeekBar slider drag (e.g. brightness max/min/N%, exempt from VLM step budget).
        HybridSliderRule.findAndPlan(observation, goal, slidSliderKeys)?.let { (act, key, why) ->
            slidSliderKeys += key
            recordStep(act, why, countTowardStepLimit = false)
            onOutcome("hybrid slider: $why")
            return HybridEval.Outcome(DecisionOutcome(decision = Decision.Act(act), policy = POLICY_DET, why = why))
        }

        // 1. Try fast packed-attention mmBERT ranking using hopa's EXACT trained format (shared_policy.py).
        //    Once the local VLM latches onto a flow, mmBERT stays out of the way so it can't hijack mid-flow.
        //    For read-only query goals, mmBERT has no "answer" candidate so hand control to VLM from step >= 1.
        val topCandidates = mutableListOf<String>()
        val forceQueryVlm = isQuery && input.step >= 1
        var mmbertMiss = when {
            vlmLatched -> "vlm_latched"
            forceQueryVlm -> "query_goal"
            else -> "no_observation"
        }
        if (observation != null && !vlmLatched && !forceQueryVlm) {
            val view = PackedMmBertCandidates.build(observation)
            if (view.rows.size >= 2) {
                val engine = if (scoreWithHistory != null) null else runCatching { scorer() }.getOrNull()
                if (scoreWithHistory != null || engine != null) {
                    val history = PackedMmBertCandidates.formatHistory(recentJsonActions.toList())
                    val labels = view.labels
                    val rawScores = runCatching {
                        withContext(Dispatchers.Default) {
                            if (scoreWithHistory != null) {
                                scoreWithHistory.invoke(input.context.goal, history, view.screen, labels)
                            } else {
                                engine!!.score(input.context.goal, view.screen, labels)
                            }
                        }
                    }.getOrNull()
                    if (rawScores != null && rawScores.size >= view.rows.size) {
                        val scores = rawScores.copyOf(view.rows.size)
                        // Track top raw node logit (for commit OOD guard parity with aw_policy_p3).
                        lastMaxNodeScore = (0 until view.nodeCount)
                            .map { scores[it].toDouble() }
                            .filter { it.isFinite() }
                            .maxOrNull()

                        // Rank-time masking (satisfied date/time rows -> -1e30; unsatisfied + Save -> VLM).
                        val forceVlmForUnsat = if (!HybridPickerHelpers.isTimePickerOpen(observation) &&
                            !HybridPickerHelpers.isDatePickerOpen(observation)
                        ) {
                            PackedMmBertCandidates.applyRankTimeMasks(view, scores, goal, cachedParams)
                        } else {
                            false
                        }

                        val rankedIdx = view.rows.indices
                            .filter { scores[it].isFinite() && scores[it] > ScorerConfidence.VETO_FLOOR }
                            .sortedByDescending { scores[it] }
                        rankedIdx.take(topKForVlm).forEach { topCandidates += labels[it] }

                        if (forceVlmForUnsat) {
                            mmbertMiss = "unsatisfied_save_vetoed"
                        } else {
                            val assess = ScorerConfidence.assess(
                                scores = scores,
                                minConfidence = minProbability,
                                minMargin = minMargin,
                            )
                            val topLogit = if (assess.topIndex >= 0) scores[assess.topIndex].toDouble() else Double.NEGATIVE_INFINITY
                            val ood = !topLogit.isFinite() || topLogit < minTopLogit
                            mmbertMiss = when {
                                assess.missReason != null -> assess.missReason
                                ood -> "ood_low_logit"
                                else -> "unusable_candidate"
                            }
                            if (assess.topIndex >= 0 && assess.missReason == null && !ood) {
                                val chosen = view.rows[assess.topIndex]
                                val weakNav = (chosen.kind == PackedMmBertCandidates.Kind.BACK ||
                                    chosen.kind == PackedMmBertCandidates.Kind.HOME) && topLogit < minNavLogit
                                if (weakNav) {
                                    mmbertMiss = "weak_nav_logit"
                                } else {
                                    val action = safeActionForRow(chosen, input.context.goal, input.launchedApps)
                                    if (action != null) {
                                        if (action.kind == "ui.tap") {
                                            lastTapLabel = chosen.text.substringBefore(" | ")
                                            lastTapId = chosen.node?.id.orEmpty()
                                        }
                                        recordStep(action, chosen.text)
                                        onOutcome("mmbert act: ${chosen.text.take(48)} p=${fmt(assess.topProbability)} logit=${fmt(topLogit)}")
                                        return HybridEval.Outcome(
                                            DecisionOutcome(
                                                decision = Decision.Act(action),
                                                policy = POLICY_MMBERT,
                                                why = "Packed mmBERT picked ${chosen.text.take(48)} (p=${fmt(assess.topProbability)}, logit=${fmt(topLogit)}).",
                                            ),
                                        )
                                    }
                                    mmbertMiss = "risky_or_unresolved"
                                }
                            }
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

        // 2. Lazy-load in-process local VLM only when mmBERT cannot safely act (latch sticky on handoff).
        val vlmPort = vlm
            ?: return HybridEval.Escalate(
                HybridFailureReason.LOW_CONFIDENCE_NO_VLM,
                "mmBERT skipped ($mmbertMiss) and no local VLM is configured",
            )
        if (!vlmLatched) vlmLatched = true
        val paramHint = HybridParamExtractor.formatSummary(cachedParams)
        val recentHint = tracker.historyText()
        val note = buildString {
            append("mmbert_miss=").append(mmbertMiss).append("; ").append(tracker.summary())
            if (isQuery) {
                append("; query_mode=true")
                val seenText = queryBuffer.summary()
                if (seenText.isNotEmpty()) append("; seen_text=[").append(seenText).append(']')
            }
            if (recentHint.isNotEmpty()) append("; recent=[").append(recentHint).append(']')
            if (paramHint.isNotEmpty()) append("; params={").append(paramHint).append('}')
            if (usedAutoFillSlots.isNotEmpty()) append("; already_filled={").append(usedAutoFillSlots.joinToString(",")).append('}')
        }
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
                // Guard duplicate/hallucinated ui.launch on the already-open foreground app.
                if (reply.action.kind == "ui.launch" && observation != null) {
                    val target = reply.action.app.orEmpty().trim()
                    val cur = observation.app.trim()
                    val goalPkg = HybridHelpers.resolveTargetAppPackage(goal)
                    val alreadyInGoalApp = !HybridHelpers.isLauncherApp(cur) &&
                        goalPkg != null && cur.equals(goalPkg, ignoreCase = true)
                    if (target.isEmpty() || target.equals(cur, ignoreCase = true) ||
                        target.contains(".android.android.", ignoreCase = true) ||
                        (alreadyInGoalApp && !target.equals(goalPkg, ignoreCase = true))
                    ) {
                        dupActionHits++
                        onOutcome("vlm blocked dup launch ($dupActionHits): $target")
                        if (dupActionHits >= 2) {
                            return HybridEval.Escalate(
                                HybridFailureReason.NO_PROGRESS_LOOP,
                                "VLM repeatedly tried to launch already-open/malformed app '$target' (current='$cur')",
                            )
                        }
                        val waitAct = Action(kind = "ui.scroll", direction = "down")
                        recordStep(waitAct, "skip dup launch $target")
                        return HybridEval.Outcome(DecisionOutcome(decision = Decision.Act(waitAct), policy = POLICY_VLM, why = "Skipped duplicate launch of $target."))
                    }
                }
                // Guard duplicate VLM ui.type of an already auto-filled value:
                // tap Save if allowed, report done if already saved or save is prohibited, else escalate on 2nd repeat.
                if (reply.action.kind == "ui.type" &&
                    HybridFormGuard.isDuplicateFillText(reply.action.text, filledAutoFillValues)
                ) {
                    val saveNode = HybridFormGuard.findSafeSaveNode(observation, goal)
                    if (saveNode != null && lastTapId != saveNode.ref) {
                        val saveAct = HybridPickerHelpers.tapOf(saveNode)
                        lastTapLabel = saveNode.text.ifBlank { saveNode.description }.ifBlank { "Save" }
                        lastTapId = saveNode.ref
                        recordStep(saveAct, "save after autofill")
                        onOutcome("hybrid formguard: dup-type redirected to Save")
                        return HybridEval.Outcome(
                            DecisionOutcome(
                                decision = Decision.Act(saveAct),
                                policy = POLICY_VLM,
                                why = "Redirected duplicate type of already-filled value to Save button.",
                            ),
                        )
                    }
                    if (saveNode != null && lastTapId == saveNode.ref) {
                        onOutcome("vlm saved entry complete (skipped post-save dup type)")
                        return HybridEval.Outcome(
                            DecisionOutcome(
                                decision = Decision.Say("Entered and saved the requested details."),
                                policy = POLICY_VLM,
                                why = "Save already tapped; skipped duplicate re-type of filled value.",
                            ),
                        )
                    }
                    dupActionHits++
                    onOutcome("vlm blocked dup type ($dupActionHits): ${reply.action.text?.take(24)}")
                    if (dupActionHits >= 2) {
                        return HybridEval.Escalate(
                            HybridFailureReason.NO_PROGRESS_LOOP,
                            "VLM repeated already auto-filled value '${reply.action.text?.take(32)}'",
                        )
                    }
                    // On first duplicate re-type when Save is explicitly prohibited (e.g. Contacts draft), accept completion.
                    if ("save" in prohibitedVerbs) {
                        onOutcome("vlm draft complete (save prohibited)")
                        return HybridEval.Outcome(
                            DecisionOutcome(
                                decision = Decision.Say("Entered requested draft details (save skipped as requested)."),
                                policy = POLICY_VLM,
                                why = "All draft fields filled and save is prohibited by goal.",
                            ),
                        )
                    }
                    // Do NOT fall through to reset dupActionHits or execute the corrupting duplicate type.
                    return HybridEval.Escalate(
                        HybridFailureReason.NO_PROGRESS_LOOP,
                        "Skipped duplicate re-type of already auto-filled value '${reply.action.text?.take(32)}'",
                    )
                }
                if (reply.action.kind == "ui.tap") {
                    lastTapLabel = reply.why.take(40)
                    lastTapId = reply.action.ref.orEmpty()
                }
                dupActionHits = 0
                recordStep(reply.action, reply.why.ifBlank { reply.action.kind })
                onOutcome("vlm act: ${reply.action.kind}")
                HybridEval.Outcome(
                    DecisionOutcome(
                        decision = Decision.Act(reply.action),
                        policy = POLICY_VLM,
                        why = reply.why.ifBlank { "Local VLM acted after mmBERT skipped ($mmbertMiss)." },
                    ),
                )
            }
            is VlmStepReply.Ask -> HybridEval.Outcome(
                DecisionOutcome(
                    decision = Decision.Ask(reply.question, reply.options, reply.needsApproval),
                    policy = POLICY_VLM,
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
                    // When saving is allowed and a visible Save button exists, tap Save once instead of immediately escalating.
                    if (falseDone == HybridFailureReason.UNSATISFIED_FIELDS && !triedSaveOnUnsatisfied) {
                        val saveNode = HybridFormGuard.findSafeSaveNode(observation, goal)
                        if (saveNode != null) {
                            triedSaveOnUnsatisfied = true
                            val saveAct = HybridPickerHelpers.tapOf(saveNode)
                            lastTapLabel = saveNode.text.ifBlank { saveNode.description }.ifBlank { "Save" }
                            lastTapId = saveNode.ref
                            recordStep(saveAct, "save before done")
                            onOutcome("hybrid formguard: unsatisfied done redirected to Save")
                            return HybridEval.Outcome(
                                DecisionOutcome(
                                    decision = Decision.Act(saveAct),
                                    policy = POLICY_VLM,
                                    why = "Tapped visible Save button before accepting done claim.",
                                ),
                            )
                        }
                    }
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
                        policy = POLICY_VLM,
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

    private fun recordStep(action: Action, label: String, countTowardStepLimit: Boolean = true) {
        tracker.recordAction(action.kind, actionSig(action), label, countTowardStepLimit = countTowardStepLimit)
        recentJsonActions.addLast(PackedMmBertCandidates.formatActionJson(action))
        while (recentJsonActions.size > PackedMmBertCandidates.HIST_N) recentJsonActions.removeFirst()
    }

    private fun safeActionForRow(row: PackedMmBertCandidates.Row, goal: String, alreadyLaunched: Set<String>): Action? {
        val text = row.text.lowercase(Locale.US)
        if (row.kind == PackedMmBertCandidates.Kind.NODE) {
            if (RISKY.any { text.contains(it) }) return null
            if (HybridFormGuard.matchesProhibitedCommit(row.node?.text.orEmpty().ifBlank { row.node?.description.orEmpty() }, prohibitedVerbs)) {
                return null
            }
            val n = row.node ?: return null
            val isEditable = n.type.contains("edittext", ignoreCase = true) ||
                n.type.contains("textfield", ignoreCase = true) ||
                n.type.contains("autocomplete", ignoreCase = true) ||
                n.type.contains("searchview", ignoreCase = true)
            if (isEditable) {
                val g = goal.lowercase(Locale.US)
                if (TYPING.none { g.contains(it) }) return null
            }
        }
        val targetPkg = HybridHelpers.resolveTargetAppPackage(goal)
        return PackedMmBertCandidates.toAction(row, goal, targetPkg, alreadyLaunched)
    }

    private fun safeActionFor(candidate: TreeCandidate, goal: String): Action? {
        if (candidate.kind == TreeCandidate.Kind.DONE) return null
        val text = "${candidate.label} ${candidate.screenLabel}".lowercase(Locale.US)
        if (RISKY.any { text.contains(it) }) return null
        if (candidate.kind == TreeCandidate.Kind.TAP &&
            HybridFormGuard.matchesProhibitedCommit(candidate.screenLabel, prohibitedVerbs)
        ) {
            return null
        }
        if (candidate.kind == TreeCandidate.Kind.TYPE) {
            val g = goal.lowercase(Locale.US)
            if (TYPING.none { g.contains(it) } || HybridHelpers.isRawGoalEcho(candidate.text, goal)) {
                return null
            }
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

    /**
     * Content-aware screen fingerprint covering visible node ids, text,
     * descriptions, and checked flags so typing, row selection, and toggles
     * count as real screen changes (avoiding spurious NO_PROGRESS_LOOP flags).
     */
    internal fun screenSignature(obs: Observation): String {
        val sb = StringBuilder(256)
        sb.append(obs.app).append('|')
        var visited = 0
        fun walk(node: com.hopa.contracts.wire.ObservationNode, depth: Int) {
            if (visited >= 64 || depth > 24) return
            if (!node.visible) return
            val id = node.id.substringAfterLast('/')
            val txt = node.text.trim().take(32)
            val desc = node.description.trim().take(24)
            if (id.isNotEmpty() || txt.isNotEmpty() || desc.isNotEmpty() || node.checked) {
                sb.append(id).append('=')
                    .append(txt).append('/')
                    .append(desc).append('#')
                    .append(if (node.checked) '1' else '0')
                    .append(';')
                visited++
            }
            for (c in node.children) {
                if (visited >= 64) return
                walk(c, depth + 1)
            }
        }
        walk(obs.tree, 0)
        return sb.toString()
    }

    private fun actionSig(action: Action): String =
        "${action.kind}|${action.ref}|${action.text}|${action.app}|${action.x},${action.y}|${action.direction}"

    private fun fmt(v: Double): String = String.format(Locale.US, "%.2f", v)

    companion object {
        const val POLICY_MMBERT = "mmbert"
        const val POLICY_VLM = "vlm"
        const val POLICY_DET = "hybrid-det"
        const val POLICY_ESC = "hybrid-esc"
        val POLICY_NAMES = setOf("hybrid", POLICY_MMBERT, POLICY_VLM, POLICY_DET, POLICY_ESC)
        const val DEFAULT_MIN_TOP_LOGIT = -15.0
        const val DEFAULT_MIN_NAV_LOGIT = -10.0
        private val RISKY = listOf(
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
