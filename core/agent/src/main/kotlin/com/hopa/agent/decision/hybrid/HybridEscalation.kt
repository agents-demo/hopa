package com.hopa.agent.decision.hybrid

/**
 * Explicit reasons why the Hybrid rung (`PackedMmBertScorer + LlamaVlmEngine`)
 * hands control up to the remote big model (Tier 3).
 *
 * Organized into:
 * - Tier A (Hard failures): native/parse/unsupported/explicit/step/time budget
 * - Tier B (Behavioral loops): no-op streak, scroll-edge stall, cycle detected
 * - Tier C (False-done guards): premature done, unsatisfied fields, unproven answer
 */
enum class HybridFailureReason(val wire: String) {
    NATIVE_ERROR("native_error"),
    THERMAL_OR_OOM("thermal_or_oom"),
    MALFORMED_OUTPUT("malformed_output"),
    UNSUPPORTED_ACTION("unsupported_action"),
    EXPLICIT_FAILURE("explicit_failure"),
    STEP_LIMIT("step_limit"),
    TIME_BUDGET("time_budget"),
    NO_PROGRESS_LOOP("no_progress_loop"),
    SCROLL_EDGE_STALL("scroll_edge_stall"),
    CYCLE_DETECTED("cycle_detected"),
    PREMATURE_DONE("premature_done"),
    UNSATISFIED_FIELDS("unsatisfied_fields"),
    UNPROVEN_ANSWER("unproven_answer"),
    LOW_CONFIDENCE_NO_VLM("low_confidence_no_vlm"),
}

/**
 * Hybrid tier budget defaults:
 * 20 steps or 360s wall-clock, reserving the remainder of the turn for Tier 3 remote.
 * `maxNoOpStreak` stays strictly below AgentLoop's 3-repeat guard so Hybrid escalates
 * cleanly before AgentLoop blocks the turn.
 */
data class HybridBudget(
    val maxSteps: Int = DEFAULT_MAX_STEPS,
    val budgetMillis: Long = DEFAULT_BUDGET_MS,
    val maxNoOpStreak: Int = DEFAULT_MAX_NOOP_STREAK,
    val maxScrollEdgeStalls: Int = DEFAULT_MAX_SCROLL_STALLS,
    val maxCycleHits: Int = DEFAULT_MAX_CYCLE_HITS,
    val maxWaitStreak: Int = DEFAULT_MAX_WAIT_STREAK,
    val maxSameActionStreak: Int = DEFAULT_MAX_SAME_ACTION_STREAK,
) {
    companion object {
        const val DEFAULT_MAX_STEPS = 20
        const val DEFAULT_BUDGET_MS = 360_000L
        /** Strictly below AgentLoop's 3-repeat skip/stop guard so Hybrid escalates cleanly to Tier 3. */
        const val DEFAULT_MAX_NOOP_STREAK = 2
        const val DEFAULT_MAX_SCROLL_STALLS = 3
        const val DEFAULT_MAX_CYCLE_HITS = 3
        /** Stop repeated ui.wait spam before burning the 20-step Hybrid budget. */
        const val DEFAULT_MAX_WAIT_STREAK = 2
        /** Cap identical repeated action signatures (>5 so 5-click tasks like BrowserMultiply pass). */
        const val DEFAULT_MAX_SAME_ACTION_STREAK = 6
    }
}

/**
 * Tracks Hybrid progress across steps so Tier B (loops/stalls) and Tier C
 * (mutating goal with zero effective mutations) escalate cleanly instead of
 * spinning until timeout.
 */
class HybridProgressTracker(
    private val budget: HybridBudget = HybridBudget(),
    private val clock: () -> Long = { System.currentTimeMillis() },
) {
    private var startedAtMs: Long = 0L
    private var lastScreenHash: String? = null
    private var lastActionKind: String = ""
    private var lastActionSig: String = ""
    private var noOpStreak: Int = 0
    private var scrollStallStreak: Int = 0
    private var waitStreak: Int = 0
    private var sameActionStreak: Int = 0
    private var cycleHits: Int = 0
    private val recentHashes = ArrayDeque<String>()
    private val recentActionSigs = ArrayDeque<String>()
    private val recentActions = ArrayDeque<String>()

    var stepsTaken: Int = 0
        private set

    var deterministicSteps: Int = 0
        private set

    var effectiveMutations: Int = 0
        private set

    /** Actions executed inside an app (excludes ui.launch, ui.home, ui.wait, ui.observe). */
    var inAppActions: Int = 0
        private set

    fun startIfNeeded() {
        if (startedAtMs == 0L) startedAtMs = clock()
    }

    fun elapsedMillis(): Long = if (startedAtMs == 0L) 0L else (clock() - startedAtMs).coerceAtLeast(0L)

    /** Check Tier A hard budget limits before running another Hybrid step. */
    fun checkBudget(): HybridFailureReason? {
        startIfNeeded()
        if (stepsTaken >= budget.maxSteps) return HybridFailureReason.STEP_LIMIT
        if (budget.budgetMillis > 0L && elapsedMillis() >= budget.budgetMillis) {
            return HybridFailureReason.TIME_BUDGET
        }
        return null
    }

    /** Check action-based Tier B loops (wait spam, identical repeats, alternating toggle cycles). */
    fun checkActionLoop(): HybridFailureReason? {
        if (waitStreak >= budget.maxWaitStreak) return HybridFailureReason.NO_PROGRESS_LOOP
        if (sameActionStreak >= budget.maxSameActionStreak) return HybridFailureReason.NO_PROGRESS_LOOP
        if (isAlternatingActionCycle()) return HybridFailureReason.CYCLE_DETECTED
        return null
    }

    private fun isAlternatingActionCycle(): Boolean {
        val n = recentActionSigs.size
        if (n < 6) return false
        val a = recentActionSigs[n - 6]
        val b = recentActionSigs[n - 5]
        return a != b &&
            recentActionSigs[n - 4] == a &&
            recentActionSigs[n - 3] == b &&
            recentActionSigs[n - 2] == a &&
            recentActionSigs[n - 1] == b
    }

    /**
     * Record the screen observed BEFORE choosing the next action so the tracker
     * can evaluate whether the previous Hybrid action changed the screen.
     *
     * Returns a Tier B failure reason if the run is stuck or cycling, else null.
     */
    fun observeBeforeAction(screenHash: String): HybridFailureReason? {
        startIfNeeded()
        val prevHash = lastScreenHash
        if (prevHash != null && screenHash.isNotEmpty() && lastActionSig.isNotEmpty()) {
            val changed = screenHash != prevHash
            if (changed) {
                noOpStreak = 0
                scrollStallStreak = 0
                if (lastActionKind in MUTATION_KINDS) effectiveMutations++
            } else if (lastActionKind !in READ_ONLY_KINDS) {
                noOpStreak++
                if (lastActionKind == "ui.scroll" || lastActionKind == "ui.swipe") {
                    scrollStallStreak++
                }
            }
            if (scrollStallStreak >= budget.maxScrollEdgeStalls) {
                return HybridFailureReason.SCROLL_EDGE_STALL
            }
            if (noOpStreak >= budget.maxNoOpStreak) {
                return HybridFailureReason.NO_PROGRESS_LOOP
            }
            // Detect A-B-A-B or A-B-C-A-B-C screen oscillations.
            if (recentHashes.size >= 3 && recentHashes.last() != screenHash && recentHashes.contains(screenHash)) {
                val n = recentHashes.size
                val isTwoCycle = n >= 3 && recentHashes[n - 2] == screenHash && recentHashes[n - 1] == prevHash
                val isThreeCycle = n >= 5 && recentHashes[n - 3] == screenHash
                if (isTwoCycle || isThreeCycle) {
                    cycleHits++
                    if (cycleHits >= budget.maxCycleHits) {
                        return HybridFailureReason.CYCLE_DETECTED
                    }
                }
            }
        }
        if (screenHash.isNotEmpty()) {
            lastScreenHash = screenHash
            recentHashes.addLast(screenHash)
            while (recentHashes.size > 10) recentHashes.removeFirst()
        }
        return null
    }

    /** Record the action that Hybrid is about to execute. */
    fun recordAction(
        kind: String,
        signature: String,
        label: String = "",
        countTowardStepLimit: Boolean = true,
    ) {
        startIfNeeded()
        if (countTowardStepLimit) stepsTaken++ else deterministicSteps++
        if (kind !in NON_IN_APP_KINDS) inAppActions++
        if (kind == "ui.wait") {
            waitStreak++
            sameActionStreak = 0
        } else {
            waitStreak = 0
            if (signature.isNotEmpty() && signature == lastActionSig && kind !in READ_ONLY_KINDS) {
                sameActionStreak++
            } else {
                sameActionStreak = 1
            }
        }
        if (countTowardStepLimit && signature.isNotEmpty()) {
            recentActionSigs.addLast(signature)
            while (recentActionSigs.size > 8) recentActionSigs.removeFirst()
        }
        lastActionKind = kind
        lastActionSig = signature
        val entry = label.ifBlank { kind }.trim().take(60)
        recentActions.addLast(entry)
        while (recentActions.size > 6) recentActions.removeFirst()
    }

    /** Compact prior-actions string formatted for packed mmBERT `prior_actions:` prefix. */
    fun historyText(): String = recentActions.joinToString("; ")

    /**
     * Tier C false-done checks run before accepting Hybrid's claim that the goal
     * is complete. Returns null if the claim looks plausible, else escalation reason.
     */
    fun checkDoneClaim(
        goal: String,
        answer: String,
        hasUnsatisfiedFields: Boolean = false,
        isQueryGoal: Boolean = false,
    ): HybridFailureReason? {
        if (hasUnsatisfiedFields) return HybridFailureReason.UNSATISFIED_FIELDS
        val ansLow = answer.trim().lowercase()
        if (ansLow.isEmpty() || UNPROVEN_ANSWER_RE.containsMatchIn(ansLow)) {
            return HybridFailureReason.UNPROVEN_ANSWER
        }
        if (isQueryGoal) {
            if (inAppActions == 0) return HybridFailureReason.UNPROVEN_ANSWER
            if (inAppActions < 2 && LOW_EVIDENCE_QUERY_ANS_RE.matches(ansLow)) {
                return HybridFailureReason.UNPROVEN_ANSWER
            }
        }
        if (MUTATING_GOAL_RE.containsMatchIn(goal) && effectiveMutations == 0) {
            return HybridFailureReason.PREMATURE_DONE
        }
        return null
    }

    fun summary(): String =
        "steps=$stepsTaken/${budget.maxSteps} det=$deterministicSteps elapsed=${elapsedMillis()}ms " +
            "mutations=$effectiveMutations noop=$noOpStreak waits=$waitStreak dup=$sameActionStreak cycles=$cycleHits"

    companion object {
        private val READ_ONLY_KINDS = setOf("ui.observe", "ui.wait")
        private val NON_IN_APP_KINDS = setOf("ui.observe", "ui.wait", "ui.launch", "ui.home")
        private val MUTATION_KINDS = setOf("ui.tap", "ui.click", "ui.type", "ui.long_press", "ui.scroll", "ui.swipe", "ui.back", "ui.launch", "ui.key")
        private val UNPROVEN_ANSWER_RE = Regex(
            """\b(?:don'?t know|cannot find|can'?t find|not visible|unable to|unclear|not sure|couldn'?t find|mmbert_miss|query_mode|seen_text|hybrid_summary)\b|^final answer$|^n/?a$""",
        )
        private val LOW_EVIDENCE_QUERY_ANS_RE = Regex(
            """^(?:none|no|0|false|true|nothing|no events|no upcoming events)\.?$""",
        )
        private val MUTATING_GOAL_RE = Regex(
            """(?i)^\s*(?:create|add|delete|remove|send|set|adjust|increase|decrease|maximize|minimize|turn\s+(?:on|off)|turn\s+[\w\s-]{1,30}\s+(?:on|off|to|up|down|max|min)|switch\s+(?:on|off)|switch\s+[\w\s-]{1,30}\s+(?:on|off|to)|enable|disable|toggle|move|copy|rename|save|reply|forward|schedule|log|record|edit|update|draw)\b""",
        )
    }
}
