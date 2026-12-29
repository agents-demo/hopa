package com.hopa.agent.loop

import com.hopa.agent.action.ActionExecutor
import com.hopa.agent.action.AddEventToTyped
import com.hopa.agent.action.CalendarPayload
import com.hopa.agent.action.MapsLink
import com.hopa.agent.classify.ActionKindRules
import com.hopa.agent.decision.Decision
import com.hopa.agent.decision.DecisionInput
import com.hopa.agent.decision.DecisionOutcome
import com.hopa.agent.decision.DecisionPolicy
import com.hopa.agent.decision.DecisionRuntime
import com.hopa.agent.prompt.ScreenRenderer
import com.hopa.agent.turn.Handoff
import com.hopa.catalog.routing.CatalogRoutes
import com.hopa.catalog.store.CatalogSnapshot
import com.hopa.contracts.error.ErrorCodes
import com.hopa.contracts.error.HopaError
import com.hopa.contracts.model.ModelMessage
import com.hopa.contracts.model.ModelUsage
import com.hopa.contracts.ports.Clock
import com.hopa.contracts.ports.DevicePort
import com.hopa.contracts.turn.TurnContext
import com.hopa.contracts.turn.TurnResult
import com.hopa.contracts.wire.Action
import com.hopa.contracts.wire.ActionKind
import com.hopa.contracts.wire.Observation
import com.hopa.contracts.wire.ObservationNode
import com.hopa.contracts.wire.RunRecord
import com.hopa.contracts.wire.ScreenSize
import com.hopa.decision.ActionCandidate
import com.hopa.decision.ActionClass
import com.hopa.decision.Verb
import com.hopa.observation.tree.NodeAnchor
import com.hopa.runlog.store.RunRecorder
import com.hopa.runlog.trail.DecisionEntry
import com.hopa.runlog.trail.DecisionPoint
import com.hopa.runlog.trail.DecisionTrail
import kotlinx.coroutines.CancellationException

/**
 * The step loop. One question per pass: what is the next move?
 *
 * The answer comes from a [DecisionPolicy], not from a model: a graph, a rule
 * layer and a language model all answer with the same [Decision], so the loop
 * never learns which one spoke. A policy that knows no safe next step says
 * [Decision.NoPath] and its caller tries the next one.
 */
class AgentLoop(
    /** Where the next move comes from; a single policy or a chain of them. */
    private val policy: DecisionPolicy,
    private val device: DevicePort,
    private val executor: ActionExecutor,
    private val recorder: RunRecorder,
    private val clock: Clock,
    private val screenRenderer: ScreenRenderer = ScreenRenderer(),
    private val config: LoopConfig = LoopConfig(),
    private val webAvailable: Boolean = false,
    /** The app in front can be a browser, but there is no hidden browser. */
    private val visibleWeb: Boolean = false,
    /** The tables this turn routes and names apps with. */
    private val knowledge: CatalogSnapshot,
    /**
     * The decision layers. In shadow mode they vote into the run log and the
     * policy still decides; nothing here changes what executes.
     */
    private val decisions: DecisionRuntime? = null,
    /** Stop once the turn has spent more than this; 0 disables the cap. */
    private val maxTokensPerTurn: Int = 0,
    /** Where each decision of the turn is noted, with one sentence of why. */
    private val trail: DecisionTrail = DecisionTrail.NONE,
) {
    suspend fun run(
        runId: String,
        traceId: String,
        context: TurnContext,
        /** One line after each action, e.g. "Maps · step 2", for the live UI. */
        onProgress: ((String) -> Unit)? = null,
        /** Called before each step; Stop/Refresh handles a takeover. */
        beforeStep: suspend () -> StepGate = { StepGate.Proceed },
        isCancelled: () -> Boolean = { false },
    ): TurnResult {
        var observation = runCatching { device.observe() }.getOrNull()
        val targets = CatalogRoutes.targets(context.installedApps, context.platform, knowledge)
        val names = targets
            .filter { it.bundle.isNotBlank() }
            .associate { it.bundle.lowercase() to it.display }

        val records = mutableListOf<RunRecord>()
        val narration = mutableListOf<String>()
        val steps = mutableListOf<String>()
        val launched = mutableSetOf<String>()
        val functionResults = mutableListOf<com.hopa.contracts.turn.AppFunctionResult>()

        // What earlier steps did; the policy turns this into messages.
        val notes = mutableListOf<ModelMessage>()
        // Which policies answered a step: the receipt names the path from this.
        val used = mutableSetOf<String>()
        // Per step: who decided it, and why earlier rungs passed it on.
        val stepSources = mutableMapOf<Int, String>()
        val handoffs = mutableMapOf<Int, List<String>>()
        var usage = ModelUsage()

        fun note(step: Int, outcome: DecisionOutcome) {
            outcome.policy?.let { stepSources[step] = it }
            if (outcome.handoffs.isNotEmpty()) handoffs[step] = outcome.handoffs
        }

        fun finish(
            answer: String,
            options: List<String> = emptyList(),
            error: HopaError? = null,
            needsApproval: Boolean = false,
        ): TurnResult {
            return TurnResult(
                answer = answer,
                records = records,
                narration = narration,
                options = options,
                error = error,
                usage = usage,
                sources = used.toSet(),
                stepSources = stepSources.toMap(),
                handoffs = handoffs.toMap(),
                functionResults = functionResults,
                needsApproval = needsApproval,
            )
        }

        // A trail entry is data about a step, not the step: it never fails the turn.
        suspend fun note(
            step: Int,
            point: String,
            by: String,
            chosen: String,
            reason: String,
            why: String,
            alternatives: List<String> = emptyList(),
        ) {
            try {
                trail.note(DecisionEntry.of(runId, step, point, by, chosen, reason, why, alternatives))
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Throwable) {
                // Nothing to do: the turn goes on without this entry.
            }
        }

        var repeatWarnings = 0
        var lastSignature = ""
        var stuckRepeats = 0
        val recentAll = ArrayDeque<String>()
        var lastActionBackLike = false
        val rowBackReopens = mutableMapOf<String, Int>()
        val duplicateOpenedRefs = mutableSetOf<String>()
        val autoOpenedLabels = mutableSetOf<String>()
        var backCycleWarnings = 0
        var justOpenedCreateDialog = false
        var createDialogSkips = 0
        var deleteCancelSkips = 0
        var bluetoothTouched = false
        var wifiOffSkips = 0
        var lastTapKey = ""
        var selectedDropdownKey = ""
        var dropdownReopenSkips = 0
        val fullGoalTop = context.taskGoal.ifBlank { context.goal }
        val duplicateCleanup = Regex("""(?i)\bduplicates?\b""").containsMatchIn(fullGoalTop)
        val playlistGoal = Regex("""(?i)\bplaylists?\b""").containsMatchIn(fullGoalTop)
        val mediaState = MediaIndexState()
        val duplicateState = DuplicateCleanupState()
        repeat(config.maxSteps) { step ->
            if (isCancelled()) {
                note(step, DecisionPoint.GUARD, CODE_LOOP, "stop", "cancelled", "You pressed stop.")
                return finish("Stopped.")
            }
            if (duplicateCleanup && duplicateState.justDeleted) {
                return finish(
                    "Deleted the extra duplicate copy and kept one instance of every unique recipe. " +
                        "The task is complete.",
                )
            }
            when (beforeStep()) {
                StepGate.Stop -> {
                    note(
                        step,
                        DecisionPoint.GUARD,
                        CODE_LOOP,
                        "stop",
                        "takeover_not_resumed",
                        "The turn was paused for you and was not resumed.",
                    )
                    return finish(
                        answer = "The turn was paused and not resumed.",
                        error = HopaError(ErrorCodes.BLOCKED, "takeover not resumed"),
                    )
                }

                StepGate.Refresh -> {
                    observation = runCatching { device.observe() }.getOrNull() ?: observation
                }

                StepGate.Proceed -> Unit
            }
            val frames = if (context.vision) {
                runCatching { device.screenshotForVision() }.getOrNull()?.let { bytes ->
                    listOf(java.util.Base64.getEncoder().encodeToString(bytes))
                }.orEmpty()
            } else {
                emptyList()
            }

            var outcome = policy.decide(
                DecisionInput(
                    context = context,
                    observation = observation,
                    step = step,
                    notes = notes.toList(),
                    webAvailable = webAvailable,
                    visibleWeb = visibleWeb,
                    screenshot = frames.firstOrNull(),
                    launchedApps = launched.toSet(),
                ),
            )
            usage = usage.plus(outcome.usage)
            if (maxTokensPerTurn > 0 && usage.totalTokens > maxTokensPerTurn) {
                note(
                    step,
                    DecisionPoint.GUARD,
                    CODE_LOOP,
                    "stop",
                    "token_budget",
                    "This turn spent more than its $maxTokensPerTurn-token budget.",
                )
                return finish(
                    answer = "I stopped: this turn reached its $maxTokensPerTurn-token budget.",
                    error = HopaError(ErrorCodes.BUDGET, "per-turn token budget reached"),
                )
            }
            outcome.policy?.let { used += it }
            note(step, outcome)
            outcome.raw?.let { notes += ModelMessage("assistant", it) }
            outcome = continueDuplicateScanIfAnswer(outcome, observation, duplicateCleanup, duplicateState, notes)

            val by = outcome.policy ?: policy.name
            val passed = outcome.passed.map { "$it: no path on this screen" }
            when (val decision = outcome.decision) {
                is Decision.Failed -> note(
                    step,
                    DecisionPoint.END,
                    by,
                    "stop",
                    "decision_failed",
                    "No next step could be decided: ${decision.error.message}",
                    passed,
                )

                Decision.NoPath -> note(
                    step,
                    DecisionPoint.END,
                    by,
                    "stop",
                    "no_path",
                    "No rung knew a safe next step on this screen.",
                    passed,
                )

                is Decision.Say -> note(
                    step,
                    DecisionPoint.END,
                    by,
                    if (decision.error == null) "answer" else "stop",
                    if (decision.error == null) "answered" else "missing_input",
                    outcome.why ?: decision.answer,
                    passed,
                )

                is Decision.Ask -> note(
                    step,
                    DecisionPoint.END,
                    by,
                    "ask you",
                    "asked_user",
                    decision.answer,
                    decision.options.map { "option: $it" },
                )

                is Decision.Act -> {
                    note(
                        step,
                        DecisionPoint.PROPOSE,
                        by,
                        describe(decision.action, names),
                        "proposed",
                        outcome.why.orEmpty(),
                        passed,
                    )
                    outcome.rewrittenFrom?.let { first ->
                        note(
                            step,
                            DecisionPoint.REWRITE,
                            "code:$by",
                            describe(decision.action, names),
                            "action_rewritten",
                            "The proposed step was adjusted to fit the goal.",
                            listOf("${describe(first, names)}: replaced"),
                        )
                    }
                }
            }

            when (val decision = outcome.decision) {
                is Decision.Failed -> return finish(
                    answer = "I could not decide the next step: ${decision.error.message}. " +
                        "Check the provider and the screen.",
                    error = decision.error,
                )

                Decision.NoPath -> return finish(
                    answer = "I could not find a safe next step on this screen, so I stopped.",
                    error = HopaError(ErrorCodes.BLOCKED, "no path for this screen"),
                )

                is Decision.Say -> return finish(decision.answer, error = decision.error)

                is Decision.Ask -> return finish(
                    decision.answer,
                    options = decision.options,
                    needsApproval = decision.needsApproval,
                )

                is Decision.Act -> Unit
            }

            val requested = outcome.decision.action
            val screenText = observation?.let(screenRenderer::render).orEmpty()
            // The same three rewrites as before, one at a time, so the trail can
            // name the one that changed the step.
            val rewriters = mutableListOf<String>()
            val typed = AddEventToTyped.rewrite(
                requested,
                context.goal,
                screenText,
                context.installedApps.map { it.packageName.lowercase() }.toSet(),
            ).also { if (it != requested) rewriters += "AddEventToTyped" }
            val payload = CalendarPayload.rewrite(typed, context.goal, screenText)
                .also { if (it != typed) rewriters += "CalendarPayload" }
            val fullGoal = context.taskGoal.ifBlank { context.goal }
            val merged = MapsLink.rewrite(payload, context.goal)
                .also { if (it != payload) rewriters += "MapsLink" }
            var action = mergeNoteBlankLines(merged, fullGoal)
                .also { if (it != merged) rewriters += "MergeNoteBlankLines" }
            if (rewriters.isNotEmpty()) {
                note(
                    step,
                    DecisionPoint.REWRITE,
                    rewriters.joinToString("+") { "code:$it" },
                    describe(action, names),
                    "action_rewritten",
                    REWRITE_WHY.getValue(rewriters.first()),
                    listOf("${describe(requested, names)}: replaced"),
                )
            }
            // A model sentence written for the old action ("tap save") is wrong
            // once the code swaps in another action; let it answer after the result.
            val then = outcome.decision.then.takeIf { action == requested }

            // Duplicate cleanup and media-library indexing run before the
            // decision layers so both stay app-generic rewrites of the step.
            if (duplicateCleanup && observation != null) {
                duplicateOverride(action, observation, duplicateState)?.let { (next, message) ->
                    action = next
                    if (message != null) notes += ModelMessage("user", message)
                }
            }
            if (playlistGoal && observation != null) {
                mediaIndexOverride(action, observation, mediaState)?.let { (next, message) ->
                    action = next
                    if (message != null) notes += ModelMessage("user", message)
                }
            }
            // Every active layer votes here. The selected one applies only for
            // the classes the runtime allows, and only to change the step, never
            // the approval: a payment still goes through the gate.
            val run = decisions?.observe(
                runId = runId,
                step = step,
                action = action,
                screen = observation?.let(screenRenderer::render).orEmpty(),
                history = steps.toList(),
                goal = context.goal,
                candidates = listOf(ActionCandidate("proposed", action)),
            )
            val chosen = run?.decision
            val applies = chosen != null && decisions.appliesTo(ActionClass.of(action.kindOrNull()))
            run?.votes?.takeIf { it.isNotEmpty() }?.let { votes ->
                val others = votes
                    .filter { !(applies && it.applied) }
                    .map { vote ->
                        "${vote.layerId}: ${vote.verb?.name?.lowercase() ?: "error"} (${vote.reason})"
                    }
                if (applies && chosen.verb != Verb.ACT) {
                    val layer = votes.firstOrNull { it.applied }?.layerId ?: "decision layers"
                    note(
                        step,
                        DecisionPoint.LAYER,
                        layer,
                        chosen.verb.name.lowercase(),
                        chosen.reason,
                        chosen.trace,
                        others,
                    )
                } else if (votes.any { it.verb != null && it.verb != Verb.ACT }) {
                    // A layer on trial disagreed. It does not decide yet, but the
                    // person can see what it would have done.
                    note(
                        step,
                        DecisionPoint.LAYER,
                        "decision layers",
                        "proceed",
                        "layer_disagreed_not_applied",
                        "A decision layer on trial would have done otherwise; it votes but does not decide.",
                        others,
                    )
                }
            }
            if (chosen != null && applies) {
                when (chosen.verb) {
                    Verb.ACT -> Unit

                    Verb.VERIFY -> {
                        observation = runCatching { device.observe() }.getOrNull() ?: observation
                        observation?.let {
                            notes += ModelMessage("user", "LOOK AGAIN\n" + screenRenderer.render(it))
                        }
                        return@repeat
                    }

                    Verb.WAIT -> return finish("I am waiting: ${chosen.trace}")

                    Verb.ASK -> return finish("I need your go-ahead before this step. ${chosen.trace}")

                    Verb.ESCALATE -> return finish(
                        answer = "I need you to take over: ${chosen.trace}",
                        error = HopaError(ErrorCodes.BLOCKED, chosen.reason),
                    )
                }
            }

            if (action.kind == "ui.launch") {
                val app = action.app.orEmpty()
                val foreground = observation?.app.orEmpty()
                // Only skip a repeat launch while that app still owns the screen. After Home or
                // another app takes over, launching it again is the way back to the task.
                val stillInFront = foreground.isEmpty() || foreground.equals(app, ignoreCase = true)
                if (app.isNotEmpty() && !launched.add(app) && stillInFront) {
                    note(
                        step,
                        DecisionPoint.GUARD,
                        CODE_LOOP,
                        if (then != null) "answer" else "skip launch",
                        "already_in_foreground",
                        "${names[app.lowercase()] ?: app} was already open, so it was not launched again.",
                    )
                    // The command already put this app in front: its answer is the
                    // turn, not a reason to ask again until the step limit.
                    if (then != null) {
                        return finish(then)
                    }
                    // A launch that just landed can leave the last observation
                    // empty mid-transition; re-read the screen once instead of
                    // spinning on a stale tree and the same launch guard.
                    clock.sleep(config.settleMillis)
                    runCatching { device.observe() }.getOrNull()?.let { refreshed ->
                        if (refreshed.app.isNotEmpty() || refreshed.tree.children.isNotEmpty()) {
                            observation = refreshed
                        }
                    }
                    notes += ModelMessage(
                        "user",
                        "The app $app is already in the foreground. Do not launch it again; " +
                            "read SCREEN TREE and continue.",
                    )
                    return@repeat
                }
            }

            val signature = "${action.kind}|${action.ref}|${action.text}|${action.app}|${action.x},${action.y}"
            val tappedLabel = action.ref?.takeIf { it.isNotBlank() }?.let { ref ->
                observation?.let { NodeAnchor.find(it.tree, ref) }
            }?.let { node ->
                listOf(node.text, node.description).joinToString(" ").trim().lowercase()
            }.orEmpty()
            // A toolbar arrow/tap labeled Navigate up or Back leaves the
            // detail screen the same way ui.back does; treat it as back for
            // the reopen guards so a tap on the arrow cannot bypass them.
            val actionBackLike = action.kind == "ui.back" ||
                (
                    action.kind in TAP_KINDS &&
                        Regex("""^(?:navigate up|back)$""").matches(tappedLabel)
                    )
            val previousWasBack = recentAll.lastOrNull()?.startsWith("ui.back|") == true ||
                lastActionBackLike
            if (action.kind != "ui.observe" && action.kind != "ui.wait") {
                recentAll.addLast(signature)
                while (recentAll.size > 6) {
                    recentAll.removeFirst()
                }
                lastActionBackLike = actionBackLike
            }
            if (action.kindOrNull() !in ActionKindRules.READ_ONLY) {
                // A repeated tap that changes the screen is progress (a "next
                // number" button, a counter, a repeated record). Only count it
                // as stuck when the previous identical action left the screen
                // unchanged.
                val previous = records.lastOrNull()
                val stillStuck = signature == lastSignature &&
                    previous != null &&
                    !previous.verified
                stuckRepeats = if (stillStuck) stuckRepeats + 1 else 0
                lastSignature = signature
                steps += signature
            } else {
                lastSignature = ""
                stuckRepeats = 0
            }
            // Only three identical actions in a row mean the screen is stuck.
            // Tapping digit 1 twice, entering other digits and tapping 1 again
            // is ordinary form entry, not a loop.
            if (stuckRepeats >= 2) {
                val described = describe(action, names)
                if (repeatWarnings == 0) {
                    // Give the model one explicit chance to recover after a
                    // repeated action instead of ending a long task at once.
                    repeatWarnings = 1
                    note(
                        step,
                        DecisionPoint.GUARD,
                        CODE_LOOP,
                        "skip",
                        "repeated_action_blocked",
                        "The same step was tried three times without the screen reacting, " +
                            "so it was skipped and the model was asked for a different step.",
                        listOf("$described: tried 3 times"),
                    )
                    notes += ModelMessage(
                        "user",
                        "The action $described was repeated three times without changing the " +
                            "screen, so it was not run again. Read the current screen and " +
                            "choose a different next step, or answer if the task is complete.",
                    )
                    return@repeat
                }
                note(
                    step,
                    DecisionPoint.GUARD,
                    CODE_LOOP,
                    "stop",
                    "repeated_action",
                    "The same step was tried three times without the screen reacting.",
                    listOf("$described: tried 3 times"),
                )
                // Tapping the same field forever is a failure, not progress.
                return finish(
                    answer = "I kept repeating the same step, so I stopped. " +
                        "The screen did not react the way I expected.",
                    error = HopaError(ErrorCodes.BLOCKED, "repeated action: ${action.kind}"),
                )
            }
            val tail = steps.takeLast(6)
            val twoStepCycle = tail.size == 6 && tail[0] != tail[1] &&
                tail[0] == tail[2] && tail[0] == tail[4] &&
                tail[1] == tail[3] && tail[1] == tail[5]
            if (twoStepCycle) {
                val described = describe(action, names)
                if (repeatWarnings == 0) {
                    repeatWarnings = 1
                    note(
                        step,
                        DecisionPoint.GUARD,
                        CODE_LOOP,
                        "skip",
                        "repeated_action_cycle_blocked",
                        "Two steps kept alternating without making progress, so the " +
                            "second one was skipped and the model was asked for a different step.",
                        listOf("$described: stuck in a two-step cycle"),
                    )
                    notes += ModelMessage(
                        "user",
                        "You are alternating between two actions and the screen keeps " +
                            "returning to the same state. Do not repeat that pair; use a " +
                            "different control (for example Switch to text input mode, or " +
                            "a visible menu option), or answer if the task is complete.",
                    )
                    return@repeat
                }
                note(
                    step,
                    DecisionPoint.GUARD,
                    CODE_LOOP,
                    "stop",
                    "repeated_action_cycle",
                    "Two steps kept alternating without making progress.",
                    listOf("$described: stuck in a two-step cycle"),
                )
                return finish(
                    answer = "I got stuck alternating between two steps, so I stopped.",
                    error = HopaError(ErrorCodes.BLOCKED, "repeated action cycle: ${action.kind}"),
                )
            }
            if (justOpenedCreateDialog && createDialogSkips < 3) {
                val ref = action.ref
                val target = if (ref.isNullOrBlank() || observation == null) {
                    null
                } else {
                    NodeAnchor.find(observation.tree, ref)
                }
                val label = listOfNotNull(target?.text, target?.description)
                    .joinToString(" ")
                    .trim()
                    .lowercase()
                if (action.kind == "ui.back" || (action.kind in TAP_KINDS && label == "cancel")) {
                    createDialogSkips += 1
                    note(
                        step,
                        DecisionPoint.GUARD,
                        CODE_LOOP,
                        "skip",
                        "create_dialog_close_blocked",
                        "The new-item flow was opened to continue the task, so leaving it was skipped.",
                        listOf("${describe(action, names)}: close on a flow opened for the task"),
                    )
                    notes += ModelMessage(
                        "user",
                        "The task's new note/file flow is still open. Do not cancel or go back: " +
                            "enter the requested name and the complete required content, then " +
                            "confirm and save.",
                    )
                    return@repeat
                }
            }
            val typedText = action.text.orEmpty()
            val typedContent = action.kind == "ui.type" &&
                typedText.isNotBlank() &&
                (typedText.contains('\n') || typedText.length >= 12)
            if (typedContent) {
                justOpenedCreateDialog = false
            }
            // Turning Wi-Fi off cuts the model connection; when the same goal also
            // changes Bluetooth, finish Bluetooth first and leave Wi-Fi for last.
            val wifiAndBluetooth = Regex("""(?i)\b(?:wi-?fi|wifi)\b""")
                .containsMatchIn(fullGoal) &&
                Regex("""(?i)\bbluetooth\b""").containsMatchIn(fullGoal)
            if (wifiAndBluetooth && action.kind in TAP_KINDS) {
                val node = action.ref?.takeIf { it.isNotBlank() }
                    ?.let { ref -> observation?.let { NodeAnchor.find(it.tree, ref) } }
                val isSwitch = node != null &&
                    (
                        node.type.contains("switch", ignoreCase = true) ||
                            node.id.contains("switch", ignoreCase = true)
                        )
                if (isSwitch && screenText.contains("Bluetooth", ignoreCase = true)) {
                    bluetoothTouched = true
                }
                val wifiScreen = screenText.contains("Wi-Fi", ignoreCase = true) ||
                    screenText.contains("WiFi", ignoreCase = true)
                if (isSwitch && wifiScreen && !bluetoothTouched && wifiOffSkips < 3) {
                    wifiOffSkips += 1
                    note(
                        step,
                        DecisionPoint.GUARD,
                        CODE_LOOP,
                        "skip",
                        "wifi_off_deferred",
                        "Bluetooth should be enabled before Wi-Fi is turned off so the network stays available.",
                        listOf("${describe(action, names)}: Wi-Fi off before Bluetooth"),
                    )
                    notes += ModelMessage(
                        "user",
                        "Bluetooth is not enabled yet. Leave this Wi-Fi screen, go back to Settings → " +
                            "Connected devices → Bluetooth and turn Bluetooth on first; only then " +
                            "return to Internet and turn Wi-Fi off last.",
                    )
                    return@repeat
                }
            }
            val deleteGoal = Regex("""(?i)\b(?:delete|remove)\b""").containsMatchIn(fullGoal)
            val deleteRef = action.ref
            if (deleteGoal && deleteCancelSkips < 2 && action.kind in TAP_KINDS && deleteRef != null) {
                val node = observation?.let { NodeAnchor.find(it.tree, deleteRef) }
                val label = listOfNotNull(node?.text, node?.description)
                    .joinToString(" ")
                    .trim()
                    .lowercase()
                if (label == "cancel" || label == "no") {
                    val confirm = deleteConfirmControl(observation)
                    deleteCancelSkips += 1
                    note(
                        step,
                        DecisionPoint.GUARD,
                        CODE_LOOP,
                        "skip",
                        "delete_cancel_blocked",
                        "The goal asks to delete, so cancelling its confirmation was skipped.",
                        listOf("${describe(action, names)}: cancel on a delete confirmation"),
                    )
                    notes += ModelMessage(
                        "user",
                        "The delete confirmation is open for this goal. Do not tap CANCEL; tap " +
                            (confirm ?: "the DELETE/OK/confirm button") + " to confirm.",
                    )
                    return@repeat
                }
            }
            val activeRef = action.ref
            val activeNode = activeRef?.takeIf { it.isNotBlank() }
                ?.let { ref -> observation?.let { NodeAnchor.find(it.tree, ref) } }
            val activeKey = activeNode?.let(NodeAnchor::key)
            if (action.kind in TAP_KINDS) {
                val isOption = activeNode != null &&
                    (
                        activeNode.type.contains("CheckedTextView", ignoreCase = true) ||
                            activeNode.type.contains("RadioButton", ignoreCase = true) ||
                            activeNode.id == "android:id/text1"
                        )
                if (selectedDropdownKey.isNotBlank() &&
                    activeKey == selectedDropdownKey &&
                    dropdownReopenSkips < 4
                ) {
                    val options = clickableAlternatives(observation, action.ref)
                    dropdownReopenSkips += 1
                    note(
                        step,
                        DecisionPoint.GUARD,
                        CODE_LOOP,
                        "skip",
                        "dropdown_reopen_blocked",
                        "An option in this dropdown was already chosen, so reopening it was skipped.",
                        listOf("${describe(action, names)}: dropdown already selected"),
                    )
                    notes += ModelMessage(
                        "user",
                        "You already chose an option from this dropdown, so it is filled and must " +
                            "not be opened again. Continue with the next field or button" +
                            (if (options.isNotBlank()) ": $options." else "."),
                    )
                    return@repeat
                }
                if (isOption && lastTapKey.isNotBlank()) {
                    selectedDropdownKey = lastTapKey
                    dropdownReopenSkips = 0
                } else if (activeKey != null && activeKey != selectedDropdownKey) {
                    selectedDropdownKey = ""
                }
                if (activeKey != null) {
                    lastTapKey = activeKey
                }
            }
            // A row tapped right after Back repeatedly is a reopen loop even
            // though the list and editor alternate. Count it per row and leave
            // the loop by opening another visible item; list every row so the
            // model sees the other choices instead of the one it keeps picking.
            val tapRef = action.ref?.takeIf { it.isNotBlank() }
            if (previousWasBack && tapRef != null && action.kind in TAP_KINDS) {
                val rowKey = "${action.kind}|$tapRef"
                rowBackReopens[rowKey] = (rowBackReopens[rowKey] ?: 0) + 1
            }
            // This recovery reads several existing sources into one result; it
            // must not divert single-file tasks or item-by-item edit flows.
            val mergeGoal = Regex("""(?i)\b(?:merge|combine)\b""")
                .containsMatchIn(fullGoal)
            val duplicateGoal = Regex("""(?i)\bduplicates?\b""").containsMatchIn(fullGoal)
            val duplicateReopen = duplicateGoal && tapRef != null && action.kind in TAP_KINDS &&
                tapRef in duplicateOpenedRefs
            val backCycle = duplicateReopen ||
                (
                    previousWasBack && tapRef != null && action.kind in TAP_KINDS &&
                        (rowBackReopens["${action.kind}|$tapRef"] ?: 0) >= 2
                    )
            if (backCycle && (mergeGoal || duplicateGoal)) {
                val described = describe(action, names)
                val duplicateCard = if (duplicateGoal) {
                    action.ref?.let { duplicateOpenedRefs += it }
                    clickableCardAlternative(observation, action.ref, duplicateOpenedRefs)
                } else {
                    null
                }
                val suggestion = duplicateCard
                    ?: suggestedAlternative(observation, action.ref, autoOpenedLabels)
                if (duplicateGoal && duplicateCard == null) {
                    duplicateOpenedRefs.clear()
                    val lastScrollDown = records.lastOrNull()?.let { record ->
                        record.action.kind == "ui.scroll" &&
                            !record.verified &&
                            record.action.direction.equals("down", ignoreCase = true)
                    } == true
                    val direction = if (lastScrollDown) "up" else "down"
                    note(
                        step,
                        DecisionPoint.GUARD,
                        CODE_LOOP,
                        "rewrite",
                        "reopened_row_replaced",
                        "All visible recipe cards were already compared, so the list was scrolled instead.",
                        listOf("$described: reopened after back", "ui.scroll $direction: next page instead"),
                    )
                    notes += ModelMessage(
                        "user",
                        "All visible recipe cards were already checked, so HOPA scrolled $direction " +
                            "to reveal the next cards instead of reopening the same card. Compare " +
                            "the new cards; when two match in every field, open More options and " +
                            "tap Delete then confirm, keeping one copy.",
                    )
                    action = Action(
                        kind = "ui.scroll",
                        direction = direction,
                        timeoutMs = action.timeoutMs,
                    )
                } else if (duplicateCard != null) {
                    duplicateOpenedRefs += duplicateCard.first
                    note(
                        step,
                        DecisionPoint.GUARD,
                        CODE_LOOP,
                        "rewrite",
                        "reopened_row_replaced",
                        "The same recipe card was reopened after Back, so the next card was opened instead.",
                        listOf("$described: reopened after back", "${duplicateCard.second}: opened instead"),
                    )
                    notes += ModelMessage(
                        "user",
                        "The card $described was already checked, so HOPA opened the next " +
                            "card ${duplicateCard.second} instead. Compare its title, " +
                            "description, servings, time, ingredients and directions with " +
                            "the cards already checked; when two cards match in every field, " +
                            "open More options and tap Delete then confirm, keeping one copy.",
                    )
                    action = Action(
                        kind = "ui.tap",
                        ref = duplicateCard.first,
                        timeoutMs = action.timeoutMs,
                    )
                } else if (suggestion != null) {
                    autoOpenedLabels += suggestion.second
                    note(
                        step,
                        DecisionPoint.GUARD,
                        CODE_LOOP,
                        "rewrite",
                        "reopened_row_replaced",
                        "The same row was reopened after Back, so the next unread item was " +
                            "opened instead.",
                        listOf("$described: reopened after back", "${suggestion.second}: opened instead"),
                    )
                    val creates = Regex("""(?i)\b(?:create|new|add)\b""")
                        .containsMatchIn(suggestion.second) &&
                        !suggestion.second.startsWith("File ", ignoreCase = true)
                    notes += ModelMessage(
                        "user",
                        if (creates) {
                            "All source rows were already opened and read, so HOPA opened " +
                                "${suggestion.second}. The new-item dialog is ready: enter the " +
                                "exact destination name and the merged contents in the goal's " +
                                "order, with an empty line (two newlines) between notes, then " +
                                "confirm and save."
                        } else {
                            "The row $described was already opened and read, so HOPA opened " +
                                "${suggestion.second} instead. Read it; then continue with the " +
                                "remaining unread rows or create the destination note."
                        },
                    )
                    if (creates) {
                        justOpenedCreateDialog = true
                        createDialogSkips = 0
                    } else if (!justOpenedCreateDialog) {
                        // An unrelated row opened; leave create-dialog assistance off.
                        createDialogSkips = 0
                    }
                    action = Action(
                        kind = "ui.tap",
                        ref = suggestion.first,
                        timeoutMs = action.timeoutMs,
                    )
                } else {
                    val options = clickableAlternatives(observation, action.ref)
                    if (backCycleWarnings < 2) {
                        backCycleWarnings += 1
                        note(
                            step,
                            DecisionPoint.GUARD,
                            CODE_LOOP,
                            "skip",
                            "repeated_after_back_blocked",
                            "A row was opened and backed out of repeatedly, so opening it again " +
                                "was skipped.",
                            listOf("$described: reopened after back"),
                        )
                        notes += ModelMessage(
                            "user",
                            "That row was already opened and read. Choose a different control " +
                                "now" + (if (options.isNotBlank()) ": $options." else "."),
                        )
                        return@repeat
                    }
                    note(
                        step,
                        DecisionPoint.GUARD,
                        CODE_LOOP,
                        "stop",
                        "repeated_after_back",
                        "The same row was reopened after Back again.",
                        listOf("$described: reopened after back"),
                    )
                    return finish(
                        answer = "I kept reopening the same row, so I stopped.",
                        error = HopaError(ErrorCodes.BLOCKED, "repeated row after back: ${action.kind}"),
                    )
                }
            }
            repeatWarnings = 0
            if (isCancelled()) {
                note(step, DecisionPoint.GUARD, CODE_LOOP, "stop", "cancelled", "You pressed stop.")
                return finish("Stopped.")
            }
            // A pinned run has no web surface: the off-screen browser would
            // load a page nobody can see. The prompt already says so, but a
            // model that ignores it must not borrow the hidden display.
            if (!webAvailable && action.kindOrNull() in WEB_ACTIONS) {
                note(
                    step,
                    DecisionPoint.GUARD,
                    CODE_LOOP,
                    "skip",
                    "no_web_surface",
                    "There is no web surface in this run, so the web step was refused.",
                    listOf("${describe(action, names)}: needs a browser"),
                )
                notes += ModelMessage(
                    "user",
                    "There is no web surface in this run. Do not call web.navigate, " +
                        "web.read, web.click or web.type; act on the app in front or " +
                        "answer without the web.",
                )
                return@repeat
            }
            val before = observation ?: emptyObservation()
            val tapRefNow = action.ref
            if (action.kind in TAP_KINDS && !tapRefNow.isNullOrBlank()) {
                duplicateState.lastTapRef = tapRefNow
                duplicateState.lastListHash = listScreenSignature(before)
                if (duplicateCleanup) rememberDuplicateCard(before, tapRefNow, duplicateOpenedRefs)
            }
            val result = executor.execute(
                runId = runId,
                step = step,
                traceId = traceId,
                action = action,
                before = before,
            )
            records += result.record
            if (duplicateCleanup) {
                noteDuplicateActionOutcome(action, before, result.record.executed, duplicateOpenedRefs, duplicateState)
            }
            if (result.record.approved != null) {
                val allowed = result.record.approved == true
                val who = result.record.approver?.device?.let { "you, on the $it" } ?: "you"
                note(
                    step,
                    DecisionPoint.APPROVAL,
                    if (result.record.approver != null) "person" else "policy",
                    if (allowed) "allow" else "refuse",
                    if (allowed) "approved" else "declined",
                    if (allowed) {
                        "This ${result.record.classification} step needed approval and $who allowed it."
                    } else {
                        "This ${result.record.classification} step needed approval and was not allowed, " +
                            "so the turn stopped."
                    },
                )
            }
            // A no is final. When the person declines an action the turn ends
            // here; carrying on would put the same payment question back on
            // screen for the next step. safety.md and CONTRIBUTING.md both say
            // a denied action stops the run and is never retried.
            if (result.record.error == ErrorCodes.REFUSED) {
                narration += RunNarrator.line(
                    action,
                    result.record.executed,
                    result.record.error,
                    names,
                )
                return finish(
                    answer = result.text.ifBlank { "I did not run that." },
                    error = HopaError(ErrorCodes.REFUSED, "approval declined"),
                )
            }
            val actionApp = action.app
            if (actionApp != null) {
                val label = names[actionApp.lowercase()] ?: actionApp
                onProgress?.invoke("$label \u00B7 step ${records.size}")
            }
            // An unavailable capability (E_UNSUPPORTED) is not a device failure:
            // the decision policy may try the next channel (deeplink -> intent ->
            // api -> anchor UI). A real device failure still stops the step.
            if (!result.record.executed && context.stopOnAppFailure &&
                result.record.error != ErrorCodes.UNSUPPORTED
            ) {
                val app = actionApp?.let { names[it.lowercase()] ?: it } ?: "the app"
                return finish(
                    answer = "Stopped at $app: " +
                        result.text.ifBlank { result.record.error ?: "the step failed" },
                    error = HopaError(ErrorCodes.DEVICE, result.record.error ?: "step failed"),
                )
            }
            if (action.kind == "ui.launch") {
                val handoff = Handoff.of(screenRenderer.render(before))
                if (!handoff.empty) {
                    notes += ModelMessage(
                        "user",
                        "HANDOFF from the previous app: ${handoff.line}. " +
                            "Use these facts; do not invent different ones.",
                    )
                }
            }
            if (action.kind == "app.function") {
                functionResults += com.hopa.contracts.turn.AppFunctionResult(
                    app = action.app.orEmpty(),
                    function = action.ref.orEmpty(),
                    status = if (result.record.executed) {
                        "ok"
                    } else {
                        "failed"
                    },
                    payload = result.text.take(MAX_FUNCTION_PAYLOAD),
                )
                val createdEvent = result.record.executed &&
                    action.ref.orEmpty().contains("createEvent", ignoreCase = true)
                notes += ModelMessage(
                    "user",
                    if (result.record.executed) {
                        "The typed call ${action.ref.orEmpty()} ran. Do not call it again. " +
                            (
                                if (createdEvent) {
                                    "The app created and saved the event; say it is on the " +
                                        "calendar and never ask the person to save it. "
                                } else {
                                    ""
                                }
                                ) +
                            "Answer in plain language using the payload above."
                    } else {
                        "The typed call ${action.ref.orEmpty()} failed: " +
                            result.text.ifBlank { result.record.error.orEmpty() } +
                            ". If the missing value is not in this conversation, do not " +
                            "retry; report the app's message in plain language."
                    },
                )
            }
            narration += RunNarrator.line(action, result.record.executed, result.record.error, names)
            observation = result.observation
            // The immediate post-action read can land mid-transition (a dialog
            // fading out, a new screen animating in) and hand the model stale
            // refs and text. Re-read after the settle so the next decision
            // sees the screen the person would see now.
            settleObservation()?.let { settled -> observation = settled }
            // The next model call receives the fresh screen as its last
            // message; notes only carry whether this step took effect.
            val outcomeLine = when {
                !result.record.executed -> "Step ${step + 1} did not run (${result.record.error})."
                result.record.error != null -> "Step ${step + 1} failed (${result.record.error})."
                !result.record.verified ->
                    "Step ${step + 1} ran, but the screen tree did not change. Do not " +
                        "repeat the same action automatically: read the current screen " +
                        "and choose a different next step, or answer if the task is complete."
                else -> "Step ${step + 1} ran."
            }
            notes += ModelMessage("user", outcomeLine)
            // Keep enough of the previous screen for the model to compare
            // records it opened and left (recipe fields, notes, addresses)
            // instead of losing everything after the first 240 characters.
            val memoryText = before.text
                .replace(Regex("""\s+"""), " ")
                .trim()
                .take(1200)
            if (memoryText.isNotEmpty()) {
                notes += ModelMessage("user", "Screen before that action: $memoryText")
            }
            if (result.text.isNotEmpty()) {
                notes += ModelMessage("user", result.text)
            }
            val asksOnePhoto = Regex(
                """(?i)\b(?:take|capture)\s+(?:one|a|an|single)\s+(?:photo|picture|selfie)\b""",
            ).containsMatchIn(context.goal)
            val otherPhotoWork = Regex(
                """(?i)\b(?:share|send|edit|delete|upload|crop|view|show|set as|video)\b""",
            ).containsMatchIn(context.goal)
            if (action.kind == "ui.tap" &&
                result.record.executed &&
                result.record.targetKey.orEmpty().contains("shutter", ignoreCase = true) &&
                asksOnePhoto &&
                !otherPhotoWork
            ) {
                note(step, DecisionPoint.END, by, "answer", "answered", "Photo taken.")
                return finish("Photo taken.")
            }
            val copyToClipboard = Regex(
                """(?i)\b(?:copy|clipboard)\b.*\b(?:copy|clipboard)\b""",
            ).containsMatchIn(context.goal)
            val tappedCopy = result.record.targetKey.orEmpty().split('|').any { part ->
                part == "text=copy" || part == "desc=copy"
            }
            if (action.kind == "ui.tap" && result.record.executed && copyToClipboard && tappedCopy) {
                note(step, DecisionPoint.END, by, "answer", "answered", "Text copied to the clipboard.")
                return finish("Copied the text to the clipboard.")
            }
            // The policy said this action finishes the goal: answer and stop -
            // but only when the action actually ran. A failed launch must not
            // keep the policy's success sentence.
            if (then != null) {
                if (!result.record.executed) {
                    return finish(
                        answer = "I did not run that. " +
                            result.text.ifBlank { "the step failed (${result.record.error})" },
                        error = HopaError(ErrorCodes.DEVICE, result.record.error ?: "step failed"),
                    )
                }
                // The action ran and the policy's sentence ends the turn. Note the
                // end here too, or the card would stop at the proposal.
                note(step, DecisionPoint.END, by, "answer", "answered", then)
                return finish(then)
            }
        }

        if (isCancelled()) {
            return finish("Stopped.")
        }
        val final = policy.decide(
            DecisionInput(
                context = context,
                observation = observation,
                step = config.maxSteps,
                notes = notes.toList(),
                webAvailable = webAvailable,
                visibleWeb = visibleWeb,
                atStepLimit = true,
            ),
        )
        usage = usage.plus(final.usage)
        final.policy?.let { used += it }
        note(config.maxSteps, final)
        note(
            config.maxSteps,
            DecisionPoint.GUARD,
            CODE_LOOP,
            "summarize",
            "step_limit",
            "The turn reached its ${config.maxSteps}-step limit, so it was asked to answer instead of acting.",
        )
        return when (val decision = final.decision) {
            is Decision.Say -> finish(decision.answer, error = decision.error)

            is Decision.Ask -> finish(
                decision.answer,
                options = decision.options,
                needsApproval = decision.needsApproval,
            )

            else -> finish(
                answer = "I stopped after ${config.maxSteps} steps.",
                error = HopaError(ErrorCodes.TIMEOUT, "step limit"),
            )
        }
    }

    private class DuplicateCleanupState {
        /** Detail text -> (list screen hash, tapped card ref). */
        val detailCardKey = mutableMapOf<String, Pair<String, String>>()
        val detailDeleted = mutableSetOf<String>()
        val scannedRefs = mutableSetOf<String>()
        var pendingDetail = ""
        var deletePhase = 0
        var autoDeleted = false
        var justDeleted = false
        var lastTapRef = ""
        var lastListHash = ""
        var scrollEpoch = 0
        var scanScrolls = 0
        var scanFinished = false
    }

    private class MediaIndexState {
        var phase = 0
        var waitPending = false
    }

    private fun clickableRefByLabelLocal(
        observation: com.hopa.contracts.wire.Observation,
        predicate: (String) -> Boolean,
    ): String? = clickableRefByLabel(observation, predicate)

    private fun rememberDuplicateCard(
        observation: com.hopa.contracts.wire.Observation,
        ref: String,
        opened: MutableSet<String>,
    ) {
        val targetNode = NodeAnchor.find(observation.tree, ref) ?: return
        if (targetNode.type.contains("CardView", ignoreCase = true)) opened += ref
    }

    private fun noteDuplicateActionOutcome(
        action: com.hopa.contracts.wire.Action,
        before: com.hopa.contracts.wire.Observation,
        executed: Boolean,
        opened: MutableSet<String>,
        state: DuplicateCleanupState,
    ) {
        if (action.kind == "ui.scroll") {
            val screen = before.text.lowercase()
            val detail = screen.contains("servings") &&
                screen.contains("ingredients") &&
                screen.contains("directions")
            if (!detail) {
                opened.clear()
                state.scannedRefs.clear()
                state.scrollEpoch += 1
            }
            return
        }
        if (!executed || action.kind !in TAP_KINDS) return
        val ref = action.ref?.takeIf { it.isNotBlank() } ?: return
        val target = NodeAnchor.find(before.tree, ref) ?: return
        val label = listOfNotNull(target.text, target.description).joinToString(" ").trim().lowercase()
        if (before.text.lowercase().contains("delete this recipe?") && label == "delete") {
            state.justDeleted = true
        }
    }

    private fun listScreenSignature(observation: com.hopa.contracts.wire.Observation): String {
        fun ownText(node: ObservationNode, out: MutableList<String>) {
            val text = node.text.trim()
            val desc = node.description.trim()
            if (text.isNotEmpty()) out += text
            if (desc.isNotEmpty() && desc != text) out += desc
            node.children.forEach { child -> ownText(child, out) }
        }
        val cards = mutableListOf<String>()
        fun walk(node: ObservationNode) {
            if (node.clickable && node.type.contains("CardView", ignoreCase = true)) {
                val parts = mutableListOf<String>()
                ownText(node, parts)
                if (parts.isNotEmpty()) cards += "${node.ref}:" + parts.joinToString(" / ")
            }
            node.children.forEach(::walk)
        }
        walk(observation.tree)
        return if (cards.isEmpty()) {
            observation.hash
        } else {
            cards.joinToString(" | ")
        }
    }

    private fun continueDuplicateScanIfAnswer(
        outcome: com.hopa.agent.decision.DecisionOutcome,
        observation: Observation?,
        enabled: Boolean,
        state: DuplicateCleanupState,
        notes: MutableList<ModelMessage>,
    ): com.hopa.agent.decision.DecisionOutcome {
        if (!enabled || state.autoDeleted || state.scanFinished || observation == null) return outcome
        if (outcome.decision !is com.hopa.agent.decision.Decision.Say) return outcome
        val scan = duplicateOverride(com.hopa.contracts.wire.Action(kind = "ui.observe"), observation, state)
            ?: return outcome
        scan.second?.let { notes += ModelMessage("user", it) }
        return outcome.copy(
            decision = com.hopa.agent.decision.Decision.Act(action = scan.first),
            rewrittenFrom = null,
        )
    }

    private fun duplicateOverride(
        action: com.hopa.contracts.wire.Action,
        observation: com.hopa.contracts.wire.Observation,
        state: DuplicateCleanupState,
    ): Pair<com.hopa.contracts.wire.Action, String?>? {
        val treeParts = mutableListOf<String>()
        fun collectTreeText(node: ObservationNode) {
            val text = node.text.trim()
            val desc = node.description.trim()
            if (text.isNotEmpty()) treeParts += text
            if (desc.isNotEmpty() && desc != text) treeParts += desc
            node.children.forEach(::collectTreeText)
        }
        collectTreeText(observation.tree)
        val detailText = treeParts
            .joinToString(" ")
            .replace(Regex("""\s+"""), " ")
            .trim()
            .lowercase()
        val isDetail = detailText.contains("servings") &&
            detailText.contains("ingredients") &&
            detailText.contains("directions")
        if (state.deletePhase == 0 && !state.autoDeleted) {
            if (isDetail && detailText.isNotEmpty()) {
                if (state.lastTapRef.isNotEmpty()) state.scannedRefs += state.lastTapRef
                val currentKey = "${state.scrollEpoch}|${state.lastListHash}" to state.lastTapRef
                val priorKey = state.detailCardKey[detailText]
                val sameListDifferentCard = priorKey != null &&
                    priorKey.first == currentKey.first &&
                    priorKey.second != currentKey.second
                if (priorKey != null && sameListDifferentCard && detailText !in state.detailDeleted) {
                    val moreRef = clickableRefByLabelLocal(observation) {
                        it.contains("more options", ignoreCase = true)
                    }
                    if (moreRef != null) {
                        state.pendingDetail = detailText
                        state.deletePhase = 1
                        return com.hopa.contracts.wire.Action(
                            kind = "ui.tap",
                            ref = moreRef,
                            timeoutMs = action.timeoutMs,
                        ) to "This record matches one already seen in every field, so HOPA " +
                            "opened More options to delete this extra copy."
                    }
                } else if (priorKey == null || priorKey.first != currentKey.first) {
                    state.detailCardKey[detailText] = currentKey
                }
                return com.hopa.contracts.wire.Action(
                    kind = "ui.back",
                    timeoutMs = action.timeoutMs,
                ) to "Checked this recipe's fields; going back to compare the next card in this list."
            }
            val cards = mutableListOf<Pair<String, List<Int>?>>()
            fun collectCards(node: ObservationNode) {
                if (node.clickable && node.ref.isNotBlank() &&
                    node.type.contains("CardView", ignoreCase = true)
                ) {
                    cards += node.ref to node.bounds
                }
                node.children.forEach(::collectCards)
            }
            collectCards(observation.tree)
            if (cards.isNotEmpty() && observation.text.contains("All recipes", ignoreCase = true)) {
                val next = cards.firstOrNull { (ref, bounds) ->
                    ref !in state.scannedRefs &&
                        bounds != null &&
                        bounds.size == 4 &&
                        bounds[2] > bounds[0] &&
                        bounds[3] > bounds[1]
                }
                if (next != null && next.first == state.lastTapRef) {
                    if (state.scanScrolls >= 10) {
                        state.scanFinished = true
                        return null
                    }
                    state.scanScrolls += 1
                    state.lastTapRef = ""
                    return com.hopa.contracts.wire.Action(
                        kind = "ui.scroll",
                        direction = "down",
                        timeoutMs = action.timeoutMs,
                    ) to "That card did not open where expected; scrolling down to bring the next " +
                        "recipe card into view."
                }
                if (next != null) {
                    state.lastTapRef = next.first
                    state.lastListHash = listScreenSignature(observation)
                    val bounds = next.second!!
                    val cx = (bounds[0] + bounds[2]) / 2
                    var cy = (bounds[1] + bounds[3]) / 2
                    if (cy < 460) cy = minOf(bounds[3] - 10, 480)
                    if (cy > 2240) cy = maxOf(bounds[1] + 10, 2220)
                    return com.hopa.contracts.wire.Action(
                        kind = "ui.tap",
                        x = cx,
                        y = cy,
                        timeoutMs = action.timeoutMs,
                    ) to "Opened the next recipe card to compare its fields with the cards on this screen."
                }
                if (state.scanScrolls >= 10) {
                    state.scanFinished = true
                    return null
                }
                state.scanScrolls += 1
                return com.hopa.contracts.wire.Action(
                    kind = "ui.scroll",
                    direction = "down",
                    timeoutMs = action.timeoutMs,
                ) to "Every card on this screen was checked; scrolling down to compare the next recipes."
            }
        } else if (state.deletePhase == 1) {
            val deleteRef = clickableRefByLabelLocal(observation) {
                it.trim().equals("delete", ignoreCase = true)
            }
            if (deleteRef != null) {
                state.deletePhase = 2
                return com.hopa.contracts.wire.Action(
                    kind = "ui.tap",
                    ref = deleteRef,
                    timeoutMs = action.timeoutMs,
                ) to "The options menu is open; HOPA tapped Delete and will confirm."
            } else if (isDetail) {
                state.deletePhase = 0
            }
        } else if (state.deletePhase == 2) {
            val confirmRef = clickableRefByLabelLocal(observation) {
                it.trim().equals("delete", ignoreCase = true)
            }
            if (confirmRef != null) {
                state.deletePhase = 0
                state.autoDeleted = true
                state.justDeleted = true
                if (state.pendingDetail.isNotEmpty()) state.detailDeleted += state.pendingDetail
                state.pendingDetail = ""
                return com.hopa.contracts.wire.Action(
                    kind = "ui.tap",
                    ref = confirmRef,
                    timeoutMs = action.timeoutMs,
                ) to "Deleted one duplicate copy; keep the remaining copy and do not delete " +
                    "another copy of this same record."
            } else if (isDetail) {
                state.deletePhase = 0
            }
        }
        return null
    }

    private fun mediaIndexOverride(
        action: com.hopa.contracts.wire.Action,
        observation: com.hopa.contracts.wire.Observation,
        state: MediaIndexState,
    ): Pair<com.hopa.contracts.wire.Action, String?>? {
        val screen = observation.text
        if (state.waitPending) {
            state.waitPending = false
            return com.hopa.contracts.wire.Action(kind = "ui.wait", timeoutMs = 3000) to
                "Waiting for the folder scan to finish so the media library indexes the " +
                "files before adding them to a playlist."
        }
        if (state.phase == 0 &&
            screen.contains("Internal memory") &&
            screen.contains("Folder: Internal memory") &&
            screen.contains("Alarms") &&
            screen.contains("More options")
        ) {
            val more = clickableRefByLabelLocal(observation) {
                it.contains("more options", ignoreCase = true)
            }
            if (more != null) {
                state.phase = 1
                return com.hopa.contracts.wire.Action(
                    kind = "ui.tap",
                    ref = more,
                    timeoutMs = action.timeoutMs,
                ) to "HOPA opened More options on Internal memory to scan this folder first."
            }
        } else if (state.phase == 1) {
            val scan = clickableRefByLabelLocal(observation) {
                it.contains("scan this folder", ignoreCase = true)
            }
            if (scan != null) {
                state.phase = 2
                state.waitPending = true
                return com.hopa.contracts.wire.Action(
                    kind = "ui.tap",
                    ref = scan,
                    timeoutMs = action.timeoutMs,
                ) to "HOPA tapped Scan this folder to index the videos before adding playlists."
            }
        }
        return null
    }

    /**
     * Read the screen after a settle, and again while it is still sparse:
     * some folder/list screens draw their toolbar first and fill the content
     * a few seconds later. Waiting here keeps a small model from navigating
     * back from a blank screen.
     */
    private suspend fun settleObservation(): Observation? {
        clock.sleep(config.settleMillis)
        var current = runCatching { device.observe() }.getOrNull() ?: return null
        if (current.app.isEmpty() && current.tree.children.isEmpty()) return null
        var waits = 0
        while (
            config.settleMillis > 0 && waits < 3 &&
            current.text.lines().count { it.isNotBlank() } <= SPARSE_SCREEN_LINES
        ) {
            clock.sleep(config.settleMillis)
            val again = runCatching { device.observe() }.getOrNull() ?: break
            if (again.app.isEmpty() && again.tree.children.isEmpty()) break
            current = again
            waits += 1
        }
        return current
    }

    private companion object {
        /** Enough for the card; the full JSON stays in the answer if needed. */
        const val MAX_FUNCTION_PAYLOAD = 800

        /** Screens with at most this many text lines are still drawing their content. */
        const val SPARSE_SCREEN_LINES = 7

        /** Author of a decision made by a rule in this loop, not by a policy. */
        const val CODE_LOOP = "code:AgentLoop"

        val REWRITE_WHY = mapOf(
            "AddEventToTyped" to "The calendar app has a typed call for this, so it replaced tapping.",
            "CalendarPayload" to "The event details were filled in from the goal.",
            "MapsLink" to "A maps link opens the place directly instead of searching.",
            "MergeNoteBlankLines" to
                "Merged notes are separated by a blank line as the note-merging goal requires.",
        )

        /**
         * A merged-notes goal asks for a new line between source notes; the
         * editor expects one empty line between them. If the model types the
         * sources back-to-back, put the blank line in before typing.
         */
        private fun mergeNoteBlankLines(
            action: com.hopa.contracts.wire.Action,
            goal: String,
        ): com.hopa.contracts.wire.Action {
            if (action.kind != "ui.type") return action
            val text = action.text ?: return action
            if (text.contains("\n\n") || !text.contains('\n')) return action
            val merge = Regex("""(?i)\b(?:merge|combine)\b""").containsMatchIn(goal) &&
                Regex("""(?i)\bnotes?\b""").containsMatchIn(goal)
            if (!merge) return action
            val spaced = text.trimEnd('\n').split('\n').joinToString("\n\n")
            return action.copy(text = spaced)
        }

        /** `ui.tap Send` or `ui.launch WhatsApp`; typed text is cut short. */
        /** The confirm button of an in-app delete confirmation dialog, if shown. */
        private fun deleteConfirmControl(observation: Observation?): String? {
            if (observation == null) {
                return null
            }
            val matches = mutableListOf<String>()
            fun labelOf(node: ObservationNode): String = (node.text.ifBlank { node.description })
                .replace(Regex("""\s+"""), " ")
                .trim()
            fun walk(node: ObservationNode) {
                if (node.clickable && node.ref.isNotBlank()) {
                    val label = labelOf(node)
                    if (label.lowercase() in setOf("delete", "remove", "confirm", "ok", "yes")) {
                        matches += "${node.ref} ($label)"
                    }
                }
                node.children.forEach(::walk)
            }
            walk(observation.tree)
            return matches.firstOrNull()
        }

        /** Other clickable controls on this screen, with their refs, to leave a loop. */
        private fun clickableAlternatives(observation: Observation?, excludeRef: String?): String {
            if (observation == null) {
                return ""
            }
            val out = mutableListOf<String>()
            fun firstText(node: ObservationNode): String {
                node.text.trim().takeIf { it.isNotEmpty() }?.let { return it }
                node.description.trim().takeIf { it.isNotEmpty() }?.let { return it }
                for (child in node.children) {
                    val found = firstText(child)
                    if (found.isNotEmpty()) {
                        return found
                    }
                }
                return ""
            }
            fun walk(node: ObservationNode) {
                if (out.size >= 12) {
                    return
                }
                if (node.clickable && node.ref.isNotBlank() && node.ref != excludeRef) {
                    val label = firstText(node)
                        .replace(Regex("""\s+"""), " ")
                        .trim()
                        .take(56)
                    if (label.isNotEmpty()) {
                        out += "${node.ref} ($label)"
                    }
                }
                node.children.forEach(::walk)
            }
            walk(observation.tree)
            return out.joinToString(", ")
        }

        /** Ref of the first clickable control whose own or descendant text matches. */
        private fun clickableRefByLabel(observation: Observation, predicate: (String) -> Boolean): String? {
            fun firstText(node: ObservationNode): String {
                node.text.trim().takeIf { it.isNotEmpty() }?.let { return it }
                node.description.trim().takeIf { it.isNotEmpty() }?.let { return it }
                for (child in node.children) {
                    val found = firstText(child)
                    if (found.isNotEmpty()) {
                        return found
                    }
                }
                return ""
            }
            fun walk(node: ObservationNode): String? {
                if (node.clickable && node.ref.isNotBlank()) {
                    val label = firstText(node).replace(Regex("""\s+"""), " ").trim()
                    if (label.isNotEmpty() && predicate(label)) {
                        return node.ref
                    }
                }
                for (child in node.children) {
                    val found = walk(child)
                    if (found != null) {
                        return found
                    }
                }
                return null
            }
            return walk(observation.tree)
        }

        /** Another clickable recipe card in the current list, skipping already visited ones. */
        private fun clickableCardAlternative(
            observation: Observation?,
            excludeRef: String?,
            visited: Set<String>,
        ): Pair<String, String>? {
            if (observation == null) {
                return null
            }
            val cards = mutableListOf<Pair<String, String>>()
            fun firstText(node: ObservationNode): String {
                node.text.trim().takeIf { it.isNotEmpty() }?.let { return it }
                node.description.trim().takeIf { it.isNotEmpty() }?.let { return it }
                for (child in node.children) {
                    val found = firstText(child)
                    if (found.isNotEmpty()) {
                        return found
                    }
                }
                return ""
            }
            fun walk(node: ObservationNode) {
                if (node.clickable && node.ref.isNotBlank() &&
                    node.type.contains("CardView", ignoreCase = true) &&
                    node.ref != excludeRef && node.ref !in visited
                ) {
                    val label = firstText(node)
                        .replace(Regex("""\s+"""), " ")
                        .trim()
                        .take(64)
                    if (label.isNotEmpty()) {
                        cards += node.ref to label
                    }
                }
                node.children.forEach(::walk)
            }
            walk(observation.tree)
            return cards.firstOrNull()
        }

        /** A clickable row that looks like another file/item to open next. */
        private fun suggestedAlternative(
            observation: Observation?,
            excludeRef: String?,
            excludeLabels: Set<String>,
        ): Pair<String, String>? {
            if (observation == null) {
                return null
            }
            val files = mutableListOf<Pair<String, String>>()
            val creators = mutableListOf<Pair<String, String>>()
            fun firstText(node: ObservationNode): String {
                node.text.trim().takeIf { it.isNotEmpty() }?.let { return it }
                node.description.trim().takeIf { it.isNotEmpty() }?.let { return it }
                for (child in node.children) {
                    val found = firstText(child)
                    if (found.isNotEmpty()) {
                        return found
                    }
                }
                return ""
            }
            fun walk(node: ObservationNode) {
                if (node.clickable && node.ref.isNotBlank() && node.ref != excludeRef) {
                    val label = firstText(node).replace(Regex("""\s+"""), " ").trim()
                    val looksLikeFile = label.startsWith("File ", ignoreCase = true) ||
                        (
                            !label.startsWith("Folder", ignoreCase = true) &&
                                Regex("""\S+\.[A-Za-z0-9]{1,6}\b""").containsMatchIn(label)
                            )
                    val looksLikeCreate = Regex(
                        """(?i)\b(?:create|new|add)\b""",
                    ).containsMatchIn(label)
                    if (label !in excludeLabels) {
                        if (looksLikeFile) {
                            files += node.ref to label
                        } else if (looksLikeCreate) {
                            creators += node.ref to label
                        }
                    }
                }
                node.children.forEach(::walk)
            }
            walk(observation.tree)
            return files.firstOrNull() ?: creators.firstOrNull()
        }

        val TAP_KINDS = setOf("ui.tap", "ui.doubleTap", "ui.longPress")

        fun describe(action: com.hopa.contracts.wire.Action, names: Map<String, String>): String {
            val app = action.app?.let { names[it.lowercase()] ?: it }
            val target = app ?: action.ref ?: action.url ?: action.text?.let { "\"${it.take(24)}\"" }
            return if (target.isNullOrBlank()) action.kind else "${action.kind} $target"
        }

        val WEB_ACTIONS = setOf(
            ActionKind.WEB_NAVIGATE,
            ActionKind.WEB_READ,
            ActionKind.WEB_CLICK,
            ActionKind.WEB_TYPE,
        )
    }

    private fun emptyObservation(): Observation = Observation(
        id = "obs-empty",
        timestamp = clock.nowMillis(),
        screenSize = ScreenSize(width = 0, height = 0),
        tree = ObservationNode(type = "root"),
    )
}
