package com.hopa.agent.decision.anchor

import com.hopa.agent.decision.Decision
import com.hopa.agent.decision.DecisionInput
import com.hopa.agent.decision.DecisionOutcome
import com.hopa.agent.decision.DecisionPolicy
import com.hopa.contracts.error.ErrorCodes
import com.hopa.contracts.error.HopaError
import com.hopa.contracts.wire.Action
import com.hopa.contracts.wire.Observation
import com.hopa.contracts.wire.ObservationNode
import com.hopa.decision.anchor.AnchorApp
import com.hopa.decision.anchor.AnchorDates
import com.hopa.decision.anchor.AnchorEngine
import com.hopa.decision.anchor.AnchorIntent
import com.hopa.decision.anchor.AnchorIntents
import com.hopa.decision.anchor.AnchorState
import com.hopa.decision.anchor.AnchorTransition
import com.hopa.decision.anchor.FlatNode
import com.hopa.decision.anchor.ListSpec
import com.hopa.decision.anchor.MissionParser
import com.hopa.decision.anchor.ParsedMission
import com.hopa.decision.anchor.ScreenMatcher
import com.hopa.decision.anchor.Selector
import java.time.LocalDate
import kotlin.math.abs

/**
 * The decision anchors in the graph slot of the ladder (ADR-0037): the
 * "Graph for this app" path of docs/design/architecture/turn-flow.md, next to
 * the hand-written graph and under the same name, so the receipt and the chat
 * say "Anchors". It answers the
 * steps it is sure of and says [Decision.NoPath] for the rest, so the next rung
 * (a command, the model) takes that step. That is the escalation order
 * anchor -> model -> person: the anchors never ask the person about an
 * ambiguity, only the model does.
 *
 * - The prompt is read once ([MissionParser]); an unknown, invalid or ambiguous
 *   prompt is NoPath for the whole turn. A goal-derived mission is claimed only
 *   while the anchor app is already in front: which app to launch is the
 *   model's decision (anchor -> model -> person), never the anchor's, so a
 *   greedy pattern cannot hijack another app's goal. A scenario step or a
 *   resumed approval carries its app already decided outside the anchor (the
 *   approved plan, the question), and may launch it itself.
 * - Deep link / intent first ([AnchorIntents]): before the UI graph runs, a
 *   mission with a documented entry (Gmail mailto/inbox, Maps search/directions,
 *   Calendar day/event-template) is opened with `system.openLink`; the observed
 *   screen must be an expected landing state, otherwise the policy falls back
 *   to the normal UI operations.
 * - Each step identifies the screen, lets the rules pick the next state, and
 *   turns that transition into `ui.tap` / `ui.type` / `ui.back` / `ui.launch`
 *   / `ui.swipe`. Several transitions to one state are alternatives, tried in
 *   order.
 * - An `approval` transition (a delete) and an `outward` one (Gmail Send) are
 *   never tapped silently: the policy asks the person ([Decision.Ask]) and the
 *   person's answer resumes the exact reviewed step through [AnchorApprovalStore]
 *   - once, and only while the reviewed screen is still on screen. A Send is
 *   proven afterwards: the matching rows in Sent must have changed between a
 *   snapshot before composing and one after sending.
 * - A list at the end (inbox, folder, search results) is read whole, scrolling
 *   until no new row shows.
 * - Unknown screen, abstaining rules, a control that is not on screen, or a key
 *   HOPA cannot press (Enter): NoPath. [lastFailure] marks the handoffs a
 *   fallback policy may take over (error, timeout, ASK_MODEL).
 *
 * One instance serves one turn: [goal] is the turn's goal. [now] is the device
 * date (the calendar's "today"): its selectors are relative to it.
 */
class AnchorDecisionPolicy(
    private val goal: String,
    private val apps: List<AnchorApp>,
    private val threshold: Double = AnchorEngine.DEFAULT_THRESHOLD,
    private val now: LocalDate = LocalDate.now(),
    private val approvals: AnchorApprovalStore? = null,
    /**
     * A pre-parsed mission (ADR-0037): a scenario step gives the anchor its
     * filled mission instead of the anchor deriving one from the goal. The
     * apps list is expected to hold exactly the app of the mission.
     */
    private val mission: ParsedMission? = null,
    /** Wall clock in milliseconds for the state timeout and settle windows; tests advance it. */
    private val clock: () -> Long = { System.currentTimeMillis() },
    /**
     * Resolves the ordered deeplink/intent/api entry plans for a mission from
     * the app-tasks catalog. The scenario runner injects the one-app tool; the
     * default reads the same bundled JSON so a directly built policy still has
     * the catalog's entry channels as its first attempt.
     */
    private val entriesFor: (AnchorApp, ParsedMission, Map<String, String>, String?, LocalDate) -> List<AnchorIntent> =
        { candidate, parsed, vars, mode, date ->
            AnchorIntents.allForMission(candidate, parsed.kind.orEmpty(), vars, mode, date)
        },
    /**
     * Let a goal-derived mission launch its app: the graph-only mode has no
     * model rung to open the app, so the anchor whose pattern matches the goal
     * claims it and launches it. A normal turn keeps the model as the launcher.
     */
    private val allowLaunch: Boolean = false,
) : DecisionPolicy {
    /** The graph slot's name: the receipt turns it into TurnSource.GRAPH ("Anchors"). */
    override val name: String = "anchors"

    /** The values the finished screen carried (maps' ETA); empty while the turn runs. */
    val collectedValues: Map<String, String> get() = collected

    /** True when this turn actually opened the mission through a deep link/intent/api channel. */
    var intentUsed: Boolean = false
        private set

    /** True when a channel attempt missed and the anchor fell back to the next path or UI operations. */
    var intentFellBack: Boolean = false
        private set

    private var started = false
    private var app: AnchorApp? = null
    private var kind: String = ""
    private val captureSeen = HashMap<String, LinkedHashSet<String>>()
    private val variables = LinkedHashMap<String, String>()
    private val calls = ArrayList<String>()
    private var current: String? = null
    private var launched = false
    /** Scroll-to-find bookkeeping for a selector that starts off screen. */
    private var scrollKey: String? = null
    private var scrollAttempts = 0
    private var scrollDirection = "down"
    private var scrollSwitched = false
    private var scrollLastLayout: String? = null
    private var scrollLastSuccessfulDirection: String? = null

    /** The deeplink/intent/api channels planned for this mission, tried in order before the UI graph. */
    private var plannedIntents: List<AnchorIntent> = emptyList()
    private var intentAttempted = false
    private var intentJustEmitted = false
    private var intentWaits = 0
    private var intentIndex = 0
    private var intentSatisfiesTyped = false

    /** Re-observations spent waiting for the launched app to come to the front. */
    private var launchWaits = 0

    /**
     * The package in front at the first decide: tells "the person left the app
     * open" from "the model brought it in this turn", which decides whether the
     * non-home prelude resets the screen the app restored.
     */
    private var frontAtStart: String? = null

    /**
     * True when this instance may emit `ui.launch` itself: a scenario step or a
     * resumed approval, whose app was already decided outside the anchor (the
     * approved plan, the question). A goal-derived mission never launches -
     * which app to open is the model's decision - so it hands the step on until
     * its app is in front.
     */
    private var launchAllowed = false

    /** The task the rules see: masked and canonicalized (same as engine_task in Python). */
    private var task: String = ""

    /** The derived travel mode for apps with mode cues (maps); null elsewhere. */
    private var mode: String? = null

    /** The home prelude (home_via): the mission starts only from the home state. */
    private var homeReached = false
    private var afterHomeRow = false

    /** How many backs tried to leave a screen the app restored (no home_via apps). */
    private var backHomeRounds = 0

    /** The approval this turn resumes, when the goal answers a pending question. */
    private var pending: AnchorApproval? = null

    /**
     * One re-observation after an act whose expected state did not show yet:
     * the executor's after-observation can catch a screen mid-transition (a
     * closing drawer, a save that is still animating), and re-tapping a control
     * while it moves is how runs lose their place. An `ui.observe` costs one
     * step and hands back the settled screen. A transition's `wait_ms` extends
     * the budget for lazily-rendered screens (Agoda webviews).
     */
    private var settle = false
    private var settleRounds = 0
    private var settleBudget = 0

    /**
     * How long the screen has shown the same identified state. A screen that
     * stays the same for [STATE_TIMEOUT_MS] ends the step honestly: the
     * anchor never waits on one state forever (a stuck app or a control that
     * does not react must not hang the turn).
     */
    private var stateAtMillis = 0L
    private var stateAtActual: String? = null

    /**
     * Wall-clock end of a transition's settle window (`wait_ms`): the next
     * decisions return `ui.wait` until it passes, so a route that is still
     * "Loading" is not tapped at stale coordinates. The Python driver polls
     * the expected state for the same window.
     */
    private var waitUntilMillis = 0L

    /**
     * The wait of the transition whose action is about to run. It starts on the
     * next decide, after the action (and any approval question) finished: an
     * approval can take longer than the wait itself, and the app only starts
     * working on the action once the person answers.
     */
    private var pendingWaitMillis = 0L

    /** The list read so far at the end, across scrolls. */
    private val listed = ArrayList<Map<String, String>>()
    private val listedKeys = HashSet<List<String>>()
    private var listPages = 0

    /**
     * The last graph move that was executed: the state it started from, the
     * state it expected to reach and the action's signature. When the next
     * screen is not the expected state the move is counted in [repeats]; the
     * same move failing twice fails the step with an honest reason instead of
     * tapping the same control forever. Same semantics as the `repeats`
     * counter in `anchor/anchor_replay.py`.
     */
    private data class MoveKey(val from: String, val to: String, val action: String)

    private var lastMove: MoveKey? = null
    private val repeats = HashMap<MoveKey, Int>()

    /** The scalar values the finished screen carried (collect_value, maps' ETA). */
    private val collected = LinkedHashMap<String, String>()

    /** Why the last step was handed on, for the run log and tests. */
    var lastReason: String = ""
        private set

    /**
     * Why the last step failed or handed on in a way a fallback policy may take
     * over: an anchor error (the repeat guard), a state timeout, or the rules
     * abstaining (ASK_MODEL). Null for every other outcome.
     */
    var lastFailure: Failure? = null
        private set

    /** The fallback trigger kinds; [wire] names them in logs and handoffs. */
    enum class Failure(val wire: String) {
        ERROR("anchor_error"),
        TIMEOUT("anchor_timeout"),
        ASK_MODEL("ask_model"),
    }

    override suspend fun decide(input: DecisionInput): DecisionOutcome {
        lastFailure = null
        if (pendingWaitMillis > 0L) {
            waitUntilMillis = clock() + pendingWaitMillis
            pendingWaitMillis = 0L
        }
        if (!started) {
            started = true
            frontAtStart = input.observation?.app
            choose(frontAtStart)
        } else if (app == null) {
            // The claim depends on the app in front, which changes as the model
            // launches apps: keep looking until an anchor app with a matching
            // pattern is in front, or the turn ends.
            choose(input.observation?.app)
        }
        val chosen = app ?: return pass(lastReason.ifBlank { "no anchor mission" })
        if (input.atStepLimit) {
            // The loop's last look: when the final state is already on screen
            // (the last act landed just before the limit), finish the turn
            // instead of handing a done turn to the model.
            val last = input.observation
            if (last != null && chosen.isUiPackage(last.app)) {
                val nodes = flatten(last)
                val actual = ScreenMatcher.identify(chosen.graph, nodes, variables, kind.takeIf { it.isNotBlank() })
                val state = actual?.let { chosen.graph.states[it] }
                if (state != null && state.final && finishAccepted(chosen, state)) {
                    return finished(chosen, state, nodes)
                }
            }
            return pass("step limit: the model sums up")
        }
        val observation = input.observation ?: return pass("no screen")
        // The plan card or the floating overlay can leave the root package
        // empty (or HOPA's own) even though the target app is not in front.
        // Launching on "not the chosen package" covers that; the launched
        // flag still bounds the wait.
        if (!chosen.isUiPackage(observation.app)) {
            // A goal-derived mission never launches: which app to open is the
            // model's decision, so the step is handed on until the anchor app
            // is in front. A scenario step or a resumed approval carries its
            // app already decided, and may launch it itself.
            if (!launchAllowed) {
                return pass("${chosen.packageName} is not in front; the model decides which app to launch")
            }
            if (launched) {
                // A cold launch can take a few seconds (gms init, the first
                // frame): re-observe a bounded number of times before giving
                // up, the same way the Python driver polls after launch.
                if (launchWaits < LAUNCH_WAIT_ROUNDS) {
                    launchWaits++
                    return act(Action(kind = "ui.observe"))
                }
                return pass("${chosen.packageName} is not in front")
            }
            launched = true
            val launchPackage = chosen.missionLaunch[kind]?.takeIf { it.isNotBlank() } ?: chosen.packageName
            return act(Action(kind = "ui.launch", app = launchPackage, timeoutMs = 8_000))
        }
        val nodes = flatten(observation)
        // resolve_actual: the tracked state wins while its landmarks hold (some
        // live screens are indistinguishable), UNLESS a strictly
        // HIGHER-priority state's landmarks also hold - then the more specific
        // state wins. Same semantics as resolve_actual in the Python prototype.
        val tracked = current?.let { chosen.graph.states[it] }
        val actual: String? = if (tracked != null && tracked.conditions.isNotEmpty() &&
            ScreenMatcher.holds(tracked.conditions, nodes, variables)
        ) {
            val found = ScreenMatcher.identify(chosen.graph, nodes, variables, kind.takeIf { it.isNotBlank() })
            if (found != null && found != tracked.id &&
                (chosen.graph.states[found]?.priority ?: 0) > tracked.priority
            ) {
                found
            } else {
                tracked.id
            }
        } else {
            ScreenMatcher.identify(chosen.graph, nodes, variables, kind.takeIf { it.isNotBlank() })
        }
        // The channel action was the last action: if the app landed in the
        // expected screen use the anchor flow from there; otherwise re-observe
        // briefly while a cold app draws, then try the next channel in the
        // catalog and finally fall back to the UI operations.
        if (intentJustEmitted) {
            intentJustEmitted = false
            val target = plannedIntents.getOrNull(intentIndex)
            if (target != null && actual != null && actual in target.landing) {
                intentUsed = true
                if (target.satisfiesTyped) intentSatisfiesTyped = true
                current = actual
                calls.clear()
                calls += target.progress
                calls += actual
                homeReached = true
            } else if (
                target != null &&
                intentWaits < INTENT_WAIT_ROUNDS &&
                (actual == null || chosen.isHomeState(actual))
            ) {
                intentJustEmitted = true
                intentWaits++
                return act(Action(kind = "ui.wait", timeoutMs = 1_500))
            } else {
                intentFellBack = true
                intentIndex++
                intentWaits = 0
                val next = plannedIntents.getOrNull(intentIndex)
                if (next != null) {
                    // Try the next documented entry from the screen we are on;
                    // a link that did not land is not a reason to tap the UI yet.
                    intentJustEmitted = true
                    return act(next.toAction())
                }
                current = null
                calls.clear()
                homeReached = false
                launched = true
                backHomeRounds = 0
            }
        }
        // A route that is still computing shows the mode tabs before their
        // durations (and before the layout settles). Waiting the transition's
        // window prevents a tap at the old bounds from landing on the time
        // chip that moved under it.
        if (waitUntilMillis > 0L) {
            val remaining = waitUntilMillis - clock()
            if (remaining > 0L) {
                return act(Action(kind = "ui.wait", timeoutMs = minOf(remaining, Int.MAX_VALUE.toLong()).toInt()))
            }
            waitUntilMillis = 0L
        }
        // The screen did not reach the state the last act expected: look again
        // instead of re-tapping a control that is still moving, up to the
        // transition's settling budget.
        if (settle) {
            if (actual != current) {
                if (settleRounds < settleBudget) {
                    settleRounds++
                    return act(Action(kind = "ui.observe"))
                }
            }
            settle = false
        }
        // A screen that stays the same for STATE_TIMEOUT_MS ends the step
        // honestly: the anchor never waits on one state forever (a stuck app
        // or a control that does not react must not hang the turn).
        val nowMs = clock()
        if (actual == stateAtActual) {
            if (stateAtMillis == 0L) {
                // the first look at this state starts its clock
                stateAtMillis = nowMs
            } else if (nowMs - stateAtMillis >= STATE_TIMEOUT_MS) {
                return fail(
                    "the screen stayed at ${actual ?: "an unknown screen"} for " +
                        "${STATE_TIMEOUT_MS / 1000} seconds; I stopped instead of waiting",
                    Failure.TIMEOUT,
                )
            }
        } else {
            stateAtActual = actual
            stateAtMillis = nowMs
        }
        if (unprovenSend) {
            unprovenSend = false
            return DecisionOutcome(
                Decision.Say(
                    "The Send tap ran, but this app has no proof check; look in Sent before trusting it.",
                    error = HopaError(ErrorCodes.BLOCKED, "the send has no proof check"),
                ),
                policy = name,
            )
        }
        // The screen did not reach the state the last graph move expected (after
        // the settling budget): that move failed. The SAME move failing twice is
        // a loop, not progress - fail the step with an honest reason instead of
        // tapping the same control until the loop budget runs out. Same
        // semantics as the `repeats` counter in anchor/anchor_replay.py.
        val move = lastMove
        lastMove = null
        if (move != null && actual != move.to) {
            val count = (repeats[move] ?: 0) + 1
            repeats[move] = count
            if (count >= 2) {
                return fail(
                    "the same step failed twice: ${move.from} -> ${move.to} " +
                        "(${move.action}) never moved the screen; I stopped instead of repeating it",
                )
            }
        }
        // The person answered a pending question: the reviewed screen must
        // still be on screen, and the approved step runs exactly once. take()
        // is atomic, so of two concurrent answers only one runs the step; the
        // other treats null as "already answered".
        val approval = pending
        if (approval != null) {
            pending = null
            val reviewed = approvals?.peek(goal)
            if (reviewed == null) {
                return pass("the question was already answered elsewhere")
            }
            if (goal.trim() == reviewed.no) {
                approvals?.take(goal)
                // A denial is terminal and recorded as E_REFUSED: it must never
                // fall through to another rung that could retry the same step.
                lastReason = "the person said no"
                return DecisionOutcome(
                    Decision.Say(
                        "You said no, so I did not do it.",
                        error = HopaError(ErrorCodes.REFUSED, "the person said no"),
                    ),
                    policy = name,
                    handoffs = listOf("$name: the person said no"),
                )
            }
            if (actual != reviewed.state) {
                // The person answered from outside the reviewed screen (the
                // chat answer, a relaunch to the app's home): an outward send
                // can be driven again - the identical draft is composed from
                // the same mission and the reviewed yes releases the Send
                // once, with the Sent snapshot still proving it. Anything else
                // (a delete) needs the exact reviewed screen.
                approvals?.take(goal)
                return pass("the screen changed since the question (now ${actual ?: "unknown"}); nothing was done")
            }
            val taken = approvals?.take(goal)
            if (taken == null) {
                return pass("the question was already answered elsewhere")
            }
            val tr = taken.transition
            // The draft on screen is the draft the send sends: its recipient
            // must still match the mission's. A draft edited (or restored)
            // after the question never sends to a different address.
            if (tr.outward && !draftRecipientMatches(chosen, nodes)) {
                return pass("the draft's recipient changed since the question; nothing was done")
            }
            val action = transition(tr, nodes) ?: return pass("the approved control is not on screen; nothing was done")
            expect(tr)
            if (tr.outward) {
                proofBefore = taken.sentBefore
                activeProofState = tr.proofState ?: chosen.verifySend?.state
                sentPhase = AFTER
                sentStep = SEARCH
                sentBacks = 0
                sentProofWaits = 0
            }
            return act(action, tr.then)
        }
        // The Sent snapshot for a send mission: read the matching rows before
        // composing, and again after the send, to prove it. It runs AFTER the
        // home prelude, so the snapshot always starts from the inbox whatever
        // screen the app restored. Before the prelude (homeReached is false)
        // the unknown-screen back-out and the home drive run first, so a
        // restored draft or a non-inbox screen cannot fail the snapshot
        // before the mission even starts.
        if (sentPhase != NONE && homeReached) {
            sentSnapshot(chosen, actual, nodes)?.let { return it }
        }
        if (actual == null) {
            // Right after a launch the app can be in front but still drawing
            // its first screen (splash, the map tiles): re-observe a bounded
            // number of times, the same budget the "not in front" wait uses.
            // An app with a home_via path keeps its own unknown-screen flow.
            if (launched && chosen.homeVia == null && launchWaits < LAUNCH_WAIT_ROUNDS) {
                launchWaits++
                return act(Action(kind = "ui.observe"))
            }
            // The app restored an UNKNOWN screen (Gmail's draft conversation,
            // Maps' remembered route): back out of it, the same bounded reset
            // as a known non-home screen below. Without this, the mission stops
            // on the first unknown screen even though two Backs reach home.
            if (launched && chosen.homeVia == null && backHomeRounds < HOME_BACK_ROUNDS) {
                backHomeRounds++
                current = null
                settleOnce()
                return act(Action(kind = "ui.back"))
            }
            // The home row keeps the last-viewed month, so the grid after it can
            // show a month no state matches: Jump to Today pins the current one.
            val via = chosen.homeVia
            val todayButton = via?.todayButton
            if (!homeReached && todayButton != null && afterHomeRow) {
                val today = tapAction(todayButton, nodes)
                if (today != null) {
                    afterHomeRow = false
                    current = null
                    settleOnce()
                    return act(today)
                }
            }
            // Any other unknown screen before the mission still has the drawer
            // button (a schedule of another month, a settings sub-page): the
            // drawer is the way home.
            if (!homeReached && via != null) {
                val drawer = tapAction(via.drawerButton, nodes)
                if (drawer != null) {
                    current = null
                    settleOnce()
                    return act(drawer)
                }
            }
            return pass("unknown screen: the screen matches no state in the graph")
        }
        if (actual != current) {
            current = actual
            calls += actual
        }
        chosen.graph.states[actual]?.capture?.forEach { (name, selector) ->
            if (selector.append || selector.appendUnique || selector.overwrite || variables[name].isNullOrBlank()) {
                val rawValues: List<String> = if (selector.all || selector.count || selector.maxDistanceMeters || selector.sumDurationMinutes || selector.sumDistanceMeters) {
                    ScreenMatcher.resolveAll(selector, nodes, variables)
                } else {
                    val hit = ScreenMatcher.resolve(selector, nodes, variables).first
                    listOfNotNull(
                        hit?.let { if (selector.by == "desc") it.node.description else it.node.text }
                            ?.trim()?.takeIf { it.isNotEmpty() },
                    )
                }
                val values = if (selector.first) rawValues.take(1) else rawValues
                val pattern = selector.pattern
                val text = when {
                    selector.productOf.isNotEmpty() -> productOf(selector.productOf, variables)
                    selector.count && selector.unique -> {
                        val seen = captureSeen.getOrPut(name) { LinkedHashSet() }
                        rawValues.forEach { seen += it }
                        seen.size.toString()
                    }
                    selector.count -> rawValues.size.toString()
                    selector.durationMinutes -> durationMinutes(values.firstOrNull().orEmpty())
                    selector.maxDistanceMeters -> maxDistanceMeters(values)
                    selector.sumDurationMinutes -> sumDurationMinutes(values)
                    selector.sumDistanceMeters -> sumDistanceMeters(values)
                    else -> values.joinToString(", ") { raw ->
                        if (pattern != null && raw.isNotEmpty()) {
                            runCatching {
                                val regex = Regex(ScreenMatcher.fill(pattern, variables))
                                val match = regex.findAll(raw)
                                    .drop(selector.occurrence.coerceAtLeast(1) - 1)
                                    .firstOrNull()
                                val groups = match?.groupValues?.drop(1).orEmpty()
                                if (selector.patternAny) {
                                    groups.firstOrNull { it.isNotEmpty() }.orEmpty().trim()
                                } else {
                                    groups.getOrNull(0).orEmpty().trim()
                                }
                            }.getOrDefault("")
                        } else {
                            raw
                        }
                    }
                }
                val collapsed = if (selector.collapseWhitespace) {
                    text.replace(Regex("\\s+"), " ").trim()
                } else {
                    text
                }
                val finalText = if (selector.mapValues.isNotEmpty()) {
                    selector.mapValues[collapsed.trim().lowercase()] ?: collapsed
                } else {
                    collapsed
                }
                if (finalText.isNotEmpty()) {
                    val withPrefix = selector.prefix + finalText
                    val append = selector.append || selector.appendUnique
                    val previous = if (append) variables[name].orEmpty() else ""
                    val separator = selector.appendSeparator ?: ", "
                    if (selector.appendUnique) {
                        val parts = previous.split(separator).map { it.trim() }.filter { it.isNotEmpty() }
                        if (withPrefix !in parts) {
                            variables[name] = (parts + withPrefix).joinToString(separator)
                        }
                    } else {
                        variables[name] = if (previous.isBlank()) withPrefix else "$previous$separator$withPrefix"
                    }
                }
            }
        }
        // The goal state may already be on screen (the event exists): finish
        // before the home prelude would drag the app away from it. Only a
        // graph-final state may finish this way; a plain finish state (Gmail's
        // inbox) still needs the engine's FINISH prediction, or a send would
        // end before it starts.
        val state = chosen.graph.states.getValue(actual)
        if (state.final && finishAccepted(chosen, state)) return finished(chosen, state, nodes)
        // The calendar may open on whatever view the person left it on: drive it
        // to its home state first, the same way the Python replay's home_via does.
        // An app WITHOUT a home_via path (maps, gmail) gets the same prelude when
        // the anchor itself launched it: back out of the screen the app restored
        // (a remembered route or draft), the same bounded reset the Python
        // driver's ensure_home does. A screen that never reaches the home state
        // ends the step honestly. When the app was already in front (the person
        // left it mid-flow, or a resumed approval), the mission starts from the
        // identified state as before.
        if (!homeReached && !chosen.isHomeState(actual)) {
            if (chosen.homeVia != null) {
                return homeStep(chosen, actual, nodes)
            }
            // A send mission must start its Sent snapshot from the inbox, even
            // when Gmail was already in front (a restored Sent folder would
            // otherwise fail the snapshot before composing). A WhatsApp mission
            // addressed to a contact must start from home/search too: an open
            // chat with someone else must never be the screen the mission uses.
            // Other missions keep the old behavior: an app already in front is
            // driven from the screen the person left it on.
            if (launched || sentPhase != NONE || wrongWhatsAppChat(chosen, nodes)) {
                if (backHomeRounds < HOME_BACK_ROUNDS) {
                    backHomeRounds++
                    current = null
                    settleOnce()
                    return act(Action(kind = "ui.back"))
                }
                return pass(
                    "the app opened at $actual (${chosen.graph.states[actual]?.label ?: "?"}), not its home " +
                        "state ${chosen.homeState}; I cannot drive it home, so the mission does not start",
                )
            }
        }
        homeReached = true
        // The Sent snapshot for a send mission: read the matching rows before
        // composing, and again after the send, to prove it. It runs AFTER the
        // home prelude, so the snapshot always starts from the inbox whatever
        // screen the app restored.
        if (sentPhase != NONE) {
            sentSnapshot(chosen, actual, nodes)?.let { return it }
        }
        // Deep link/intent/internal API first: when the catalog publishes a
        // documented entry for this mission, try its channels in priority order
        // before tapping through the UI. A mission that already starts on a
        // channel's landing screen (a restored draft) needs no link.
        if (plannedIntents.isNotEmpty() && !intentAttempted) {
            intentAttempted = true
            val intent = plannedIntents[intentIndex]
            if (actual !in intent.landing) {
                intentJustEmitted = true
                intentWaits = 0
                return act(intent.toAction())
            }
        }
        val options = state.transitions.map { it.to }.toSet() + AnchorEngine.FINISH
        val prediction = AnchorEngine.predict(chosen.rules, task, calls, options, threshold, kind = kind, variables = variables)
        if (prediction.askModel) {
            lastFailure = Failure.ASK_MODEL
            return pass("rules abstain at $actual")
        }
        val next = prediction.chosen!!
        if (next == AnchorEngine.FINISH) {
            return if (finishAccepted(chosen, state)) finished(chosen, state, nodes) else pass("finish at $actual")
        }
        // Several transitions may lead to the chosen state (tap the suggestion,
        // else press Enter): the first one HOPA can do on this screen wins.
        lastReason = ""
        for (tr in state.transitions.filter { it.to == next }) {
            if (tr.approval) return ask(chosen, state, tr)
            // An outward step (Gmail Send) is gated once, by ActionExecutor's
            // approval card ("Send this message?"): the anchor itself never
            // asks, so the person sees one question, not two. The anchor keeps
            // the draft recipient check and the Sent snapshot proof; the
            // executor's card is the approval of the exact Send tap.
            if (tr.outward) {
                if (!draftRecipientMatches(chosen, nodes)) {
                    return pass("the draft's recipient does not match the mission's")
                }
            }
            scrollToFind(actual, tr, nodes)?.let { return act(it) }
            val action = transition(tr, nodes)
            if (action != null) {
                if (tr.outward) {
                    // Start the Sent proof now; an app without a proof check
                    // stops honestly after the tap.
                    if (chosen.verifySend == null) {
                        unprovenSend = true
                    } else {
                        proofBefore = sentBefore
                        activeProofState = tr.proofState ?: chosen.verifySend?.state
                        sentPhase = AFTER
                        sentStep = SEARCH
                        sentBacks = 0
                        sentProofWaits = 0
                    }
                }
                expect(tr)
                lastMove = MoveKey(actual, tr.to, signature(action))
                return act(action, tr.then)
            }
            if (lastReason.isNotEmpty()) break
        }
        return pass(lastReason.ifBlank { "cannot reach $next from $actual on this screen" })
    }

    private fun choose(front: String?) {
        // The person's answer to a pending question resumes the reviewed step;
        // "Yes"/"No" matches no mission pattern, so the store is checked first.
        // The app was decided when the question was asked, so this path may
        // launch it again.
        val resumed = approvals?.peek(goal)
        if (resumed != null) {
            val target = apps.firstOrNull { it.name == resumed.appName }
            if (target == null) {
                lastReason = "the approved app is not available"
                return
            }
            launchAllowed = true
            app = target
            kind = resumed.kind
            task = maskTask(target, resumed.mission)
            variables.putAll(resumed.variables)
            current = resumed.state
            calls += resumed.state
            homeReached = true
            pending = resumed
            return
        }
        // A scenario step hands the anchor its filled mission (ADR-0037); the
        // apps list holds exactly the app of that mission, decided by the
        // approved plan, so this path may launch it.
        if (mission != null) {
            if (mission.status != "OK") {
                lastReason = "scenario mission did not parse: ${mission.reason}"
                return
            }
            if (apps.isEmpty()) {
                lastReason = "the scenario app is not available"
                return
            }
            launchAllowed = true
            start(apps.first(), mission)
            return
        }
        // A goal-derived mission claims only while its app is already in
        // front, unless graph-only mode explicitly lets the anchor launch
        // (there is no model rung to open the app). Which app to open is the
        // model's decision (anchor -> model -> person): a pattern match alone
        // never launches anything in a normal turn, so a greedy Maps pattern
        // can no longer hijack an Agoda or Gmail goal.
        val target = if (allowLaunch) {
            apps.firstOrNull { MissionParser.parse(it, goal).status == "OK" }
        } else {
            front?.let { packageName ->
                apps.firstOrNull { it.isUiPackage(packageName) }
            }
        }
        if (target == null) {
            lastReason = if (allowLaunch) {
                "no anchor mission matches this goal"
            } else {
                "no anchor app is in front; the model decides which app to launch"
            }
            return
        }
        val parsed = MissionParser.parse(target, goal)
        when (parsed.status) {
            "OK" -> {
                launchAllowed = allowLaunch
                // The model brought the app in this turn (it was not in front
                // when the turn started): the non-home prelude must reset the
                // screen the app restored, exactly as when the anchor itself
                // launched a scenario step. When graph-only lets the anchor
                // launch, nothing has been launched yet, so the first decide
                // emits ui.launch.
                val startPackage = frontAtStart
                launched = !allowLaunch && startPackage != null && !target.isUiPackage(startPackage)
                start(target, parsed)
            }
            // anchor -> model -> person: an ambiguous prompt goes to the model
            "NEEDS_USER" -> lastReason = "ambiguous prompt: ${parsed.reason}"
            else -> lastReason = "no anchor mission: the ${target.name} anchor has no pattern for this goal"
        }
    }

    /**
     * Use [parsed] as this turn's mission in [candidate]; sets [app] or the
     * reason. [mission] is the mission text the rules and the mode see - the
     * user's goal normally, or the re-driven reviewed mission after a yes
     * answered the send question (the policy's [goal] is then the answer text).
     */
    private fun start(candidate: AnchorApp, parsed: ParsedMission, mission: String = goal) {
        app = candidate
        kind = parsed.kind.orEmpty()
        variables.putAll(parsed.variables)
        variables["to"]?.takeIf { MissionParser.EMAIL.matches(it) }?.let { variables["to_address"] = it }
        if (candidate.dateVars) {
            // The calendar's selectors are relative to the device date:
            // fill the ${...} templates the graph's identify/selectors
            // reference (same as date_context in the Python prototype).
            AnchorDates.context(now).forEach { (key, value) -> variables.putIfAbsent(key, value) }
            // The date text field wants zero-padded MM/DD/YYYY.
            variables["date"]?.let { raw ->
                AnchorDates.dateInput(raw)?.let { variables["date_input"] = it }
            }
        }
        val dateSpec = candidate.dates
        if (dateSpec != null) {
            // The mission carries the dates itself (Agoda): derive the
            // templating tokens and refuse impossible ranges. A problem
            // hands the whole turn to the model.
            val problems = AnchorDates.missionDates(dateSpec, variables, now)
            if (problems.isNotEmpty()) {
                app = null
                lastReason = "unusable dates: ${problems.joinToString("; ")}"
                return
            }
        }
        val dateLabels = candidate.dateLabels
        if (dateLabels != null) {
            // Relative UI date labels (OpenTracks): derive the app's displayed
            // date labels, interval label set and current-week label set from
            // the device date rather than from fixed choices.
            val problems = AnchorDates.applyDateLabels(dateLabels, variables, now)
            if (problems.isNotEmpty()) {
                app = null
                lastReason = "unusable dates: ${problems.joinToString("; ")}"
                return
            }
        }
        mode = deriveMode(candidate, mission, variables)
        task = parsed.spec?.engineTask?.let { ScreenMatcher.fill(it, variables) }
            ?: maskTask(candidate, mission)
        plannedIntents = entriesFor(candidate, parsed, variables.toMap(), mode, now)
        intentAttempted = false
        intentJustEmitted = false
        intentWaits = 0
        intentIndex = 0
        intentUsed = false
        intentFellBack = false
        intentSatisfiesTyped = false
        // A send mission snapshots the matching rows in Sent before
        // composing, so the send can be proven afterwards. The proof reads
        // the rows either through the sent search (query) or through the
        // drawer -> Sent folder (folder): both are button flows.
        if (kind == SEND_KIND && candidate.verifySend?.mode == "list") {
            val verify = candidate.verifySend!!
            val folder = verify.folder
            if (folder != null) {
                variables["folder"] = ScreenMatcher.fill(folder, variables)
            } else {
                variables["query"] = ScreenMatcher.fill(verify.query.orEmpty(), variables)
            }
            sentPhase = BEFORE
            sentStep = SEARCH
            sentBacks = 0
        }
        // An app without a home_via path still starts its mission from the home
        // state: the decide() prelude backs out of whatever screen it restored.
        homeReached = false
    }

    /**
     * The travel mode the rules' mode terminals check against, app-driven
     * (maps): "car"/"walk"/"transit"/"bicycle"/"default"/"unsupported", or null
     * for apps without mode cues. The explicit 'by <method>' clause wins over
     * cue words, whose address values are masked first; an 'on <day/time>'
     * clause is a time constraint, not a method. Same semantics as
     * `derive_mode` in `anchor/anchor_replay.py`.
     */
    private fun deriveMode(chosen: AnchorApp, mission: String, vars: MutableMap<String, String>): String? {
        val cues = chosen.modeCues
        if (cues.isEmpty()) return null
        fun scan(tokens: Set<String>): String? {
            for ((modeName, words) in cues) if (words.any { it in tokens }) return modeName
            return null
        }
        val byWord = vars["bymode"]
        if (!byWord.isNullOrBlank()) return scan(AnchorEngine.words(byWord).toSet()) ?: "unsupported"
        val onWord = vars["onword"]
        if (!onWord.isNullOrBlank()) {
            if (AnchorEngine.words(onWord).all { it in chosen.timeWords }) {
                vars["time"] = onWord // a time constraint, not a method
                return "default"
            }
            return scan(AnchorEngine.words(onWord).toSet()) ?: "unsupported"
        }
        return scan(AnchorEngine.words(maskTask(chosen, mission)).toSet()) ?: "default"
    }

    /**
     * The task string the rules see when a mission declares no `engine_task`:
     * the values of the named variables are replaced by their placeholders
     * (longest first) so street or place names cannot leak into intent or mode
     * matching, and an 'on <day/time>' clause is rewritten as 'at <time>' so
     * the rules' by_/on_ method check does not treat it as a travel method.
     * Same semantics as `mask_variables` / `engine_task` in the Python
     * prototype.
     */
    private fun maskTask(chosen: AnchorApp, mission: String): String {
        var text = mission
        chosen.maskVars
            .mapNotNull { name -> variables[name]?.takeIf { it.isNotBlank() && "{" !in it }?.let { name to it } }
            .sortedByDescending { it.second.length }
            .forEach { (name, value) -> text = text.replace(value, "\${$name}") }
        val onWord = variables["onword"]
        if (onWord != null && chosen.timeWords.isNotEmpty() &&
            AnchorEngine.words(onWord).all { it in chosen.timeWords }
        ) {
            text = Regex("\\bon\\s+" + Regex.escape(onWord) + "\\b", RegexOption.IGNORE_CASE)
                .replaceFirst(text, "at $onWord")
        }
        return text
    }

    /**
     * A finish is only accepted when the mission's data actually made it onto
     * the screen, the same as `finish_accepted` in the Python prototype, in
     * the same order: a `requires_typed` state must appear in the call history
     * first (Agoda's sorted list must have visited the sort sheet), then a
     * `require_final_kinds` mission must end on a graph-final state, then apps
     * with kind terminals only finish on their own kind's screens (or on a
     * graph-final state for kinds the app never declared), then a navigation
     * mission must end on a terminal of its own derived mode.
     */
    private fun finishAccepted(chosen: AnchorApp, state: AnchorState): Boolean {
        val required = chosen.requiresTyped[kind]
        // A deep link that already carried the mission's origin/destination
        // (Maps directions) satisfies the typed-value gate without the UI typing.
        if (required != null && required !in calls && !(intentUsed && intentSatisfiesTyped)) {
            return false
        }
        if (kind in chosen.requireFinalKinds && !state.final) return false
        val kindTerminals = chosen.kindTerminals
        if (kindTerminals.isNotEmpty()) {
            // A kind with declared terminals only finishes on them; a kind the
            // app never declared (the calendar's add_event, whose save carries
            // `then`) may still finish on a graph-final state - a8, "event
            // saved" - but a declared empty list (Agoda's book_hotel) never
            // does: the anchors must not claim a booking they did not make.
            return state.id in kindTerminals[kind].orEmpty() || (state.final && kind !in kindTerminals)
        }
        val modeTerminals = chosen.modeTerminals
        if (modeTerminals.isNotEmpty() && kind in chosen.modeTerminalKinds) {
            return state.id in modeTerminals[mode ?: "default"].orEmpty()
        }
        return state.id in chosen.finishStates || state.final
    }

    /**
     * One step of the home prelude (home_via): back out of search/settings/event
     * screens, use the drawer's home row from the drawer, and open the drawer
     * from every other known content view. Same semantics as `go_home_via` in
     * `anchor/anchor_replay.py`, minus the hard reset (a step it cannot take is
     * handed to the model instead).
     */
    private fun homeStep(chosen: AnchorApp, actual: String?, nodes: List<FlatNode>): DecisionOutcome {
        val via = chosen.homeVia ?: return pass("no home path")
        if (actual != null && actual in via.backStates) {
            current = null
            settleOnce()
            return act(Action(kind = "ui.back"))
        }
        if (actual == via.drawerState) {
            current = null
            val row = tapAction(via.homeRow, nodes)
            if (row != null) {
                afterHomeRow = true
                settleOnce()
                return act(row)
            }
            return pass("the home row is not on screen")
        }
        current = null
        val drawer = tapAction(via.drawerButton, nodes)
            ?: return pass(lastReason.ifBlank { "the drawer button is not on screen" })
        settleOnce()
        return act(drawer)
    }

    /**
     * One step of the Sent snapshot drive, or null when the phase finished on
     * this screen and the normal flow may continue. Before composing: inbox ->
     * search -> query -> results, read the matching rows, back to the inbox.
     * After the send: the same drive, then the rows are compared with the
     * pre-send fingerprint and the turn answers. Same semantics as
     * `search_snapshot` / `send_proven` in `anchor/anchor_replay.py`.
     */
    private fun sentSnapshot(chosen: AnchorApp, actual: String?, nodes: List<FlatNode>): DecisionOutcome? {
        val verify = chosen.verifySend ?: return pass("no send proof declared")
        if (verify.mode == "state") {
            // App-screen proof (WhatsApp): the sent bubble/status is the screen
            // state itself, not a Sent folder search. Wait briefly for the
            // screen to draw, then accept only the declared proof state.
            val proofState = activeProofState ?: verify.state
            if (actual != null && actual == proofState) {
                sentPhase = NONE
                return DecisionOutcome(Decision.Say("Sent, and it is on screen."), policy = name)
            }
            if (sentProofWaits < SENT_PROOF_WAITS) {
                sentProofWaits++
                return act(Action(kind = "ui.wait", timeoutMs = 1_000))
            }
            sentPhase = NONE
            return DecisionOutcome(
                Decision.Say(
                    "I tapped Send, but the sent result is not on screen; " +
                        "nothing is confirmed as sent.",
                    error = HopaError(ErrorCodes.BLOCKED, "the sent result is not on screen"),
                ),
                policy = name,
            )
        }
        return when (sentStep) {
            SEARCH -> {
                if (actual == null) {
                    // Right after a launch the app can be in front but still
                    // drawing its first screen: re-observe a bounded number
                    // of times, the same budget the main flow's unknown-screen
                    // branch uses.
                    if (launched && launchWaits < LAUNCH_WAIT_ROUNDS) {
                        launchWaits++
                        return act(Action(kind = "ui.observe"))
                    }
                    return pass("unknown screen")
                }
                if (actual != verify.path.first()) {
                    return pass("the Sent snapshot starts from ${verify.path.first()}, not $actual")
                }
                sentStep = TYPE
                moveTo(chosen, actual, verify.path[1], nodes)
            }
            TYPE -> {
                if (actual != verify.path[1]) {
                    return pass("the Sent snapshot lost its place (on ${actual ?: "unknown"})")
                }
                sentStep = SUBMIT
                moveTo(chosen, actual!!, verify.path[2], nodes)
            }
            SUBMIT -> {
                if (actual != verify.path[2]) {
                    return pass("the Sent snapshot lost its place (on ${actual ?: "unknown"})")
                }
                sentStep = READ
                if (actual == verify.results) {
                    // The folder flow: the last path step IS the results
                    // screen (the folder list). Nothing more to tap; the next
                    // round reads the rows.
                    return act(Action(kind = "ui.observe"))
                }
                moveTo(chosen, actual, verify.results, nodes)
            }
            READ -> {
                if (actual == verify.results || actual == verify.empty) {
                    snapshotRows = ScreenMatcher.sentRows(
                        nodes,
                        verify.rowTextId,
                        ScreenMatcher.fill(verify.rowText, variables),
                        verify.rowTextContains?.let { ScreenMatcher.fill(it, variables) },
                    )
                    sentStep = BACK
                    sentBacks = 0
                    return act(Action(kind = "ui.back"))
                }
                // results can take a moment to load: look again
                return act(Action(kind = "ui.observe"))
            }
            else -> {
                if (actual == verify.path.first()) {
                    val rows = snapshotRows
                    snapshotRows = emptyList()
                    val after = sentPhase == AFTER
                    sentPhase = NONE
                    if (after) {
                        val before = proofBefore
                        val proven = before != null && rows.isNotEmpty() && rows != before
                        return DecisionOutcome(
                            Decision.Say(
                                if (proven) {
                                    "Sent, and the mail is in Sent."
                                } else {
                                    "I tapped Send, but Sent does not show the mail yet; " +
                                        "check the Outbox before trying again (nothing will be re-sent)."
                                },
                                // An unproven send is never reported as done: the
                                // step fails honestly and the scenario stops.
                                error = if (proven) {
                                    null
                                } else {
                                    HopaError(
                                        ErrorCodes.BLOCKED,
                                        "the Sent snapshot does not show the mail yet",
                                    )
                                },
                            ),
                            policy = name,
                        )
                    }
                    sentBefore = rows
                    // the snapshot is done: the mission flow continues on this screen
                    return null
                }
                if (sentBacks >= SNAPSHOT_BACKS) {
                    return pass("could not return to the inbox after the Sent snapshot")
                }
                sentBacks++
                current = null
                return act(Action(kind = "ui.back"))
            }
        }
    }

    /** The first transition from -> to that this screen can take, executed like any graph step. */
    private fun moveTo(chosen: AnchorApp, from: String, to: String, nodes: List<FlatNode>): DecisionOutcome {
        val state = chosen.graph.states.getValue(from)
        val candidates = state.transitions.filter { it.to == to }
        if (candidates.isEmpty()) {
            return pass("no $from -> $to transition for the Sent snapshot")
        }
        // Several transitions may lead to the same state (the folder row with
        // mails, the empty folder): take the first whose control is on screen,
        // the same rule the mission loop uses.
        for (tr in candidates) {
            val action = transition(tr, nodes)
            if (action != null) {
                // expect() records the expected state (the snapshot keeps one
                // bookkeeping path); the move itself is not a repeat-guarded
                // graph step, so lastMove stays untouched.
                expect(tr)
                return act(action)
            }
        }
        return pass(lastReason.ifBlank { "cannot take the $from -> $to step on this screen" })
    }

    /** The tap for a selector, without the graph bookkeeping [transition] does. */
    private fun tapAction(selector: Selector, nodes: List<FlatNode>): Action? {
        lastReason = ""
        val hit = ScreenMatcher.resolve(selector, nodes, variables).first ?: return null
        if (selector.point != null) {
            return Action(kind = "ui.tap", x = selector.point!!.first, y = selector.point!!.second)
        }
        val target = ScreenMatcher.tapTarget(hit, nodes, selector.tapAncestor)
        if (target.node.ref.isBlank()) return null
        return Action(kind = "ui.tap", ref = target.node.ref)
    }

    /**
     * A transition whose selector is off screen can ask to scroll until the row
     * is visible. The gesture is a read-only step and does not touch the
     * graph's expected state; rules run again on the next observation. If a
     * gesture leaves the visible layout unchanged the search reverses once
     * instead of spending its budget at the end of a list.
     */
    private fun scrollToFind(actual: String, tr: AnchorTransition, nodes: List<FlatNode>): Action? {
        val find = tr.find ?: return null
        val mode = find.scroll ?: return null
        if (find.by == "recipient" || find.point != null) return null
        if (ScreenMatcher.resolve(find, nodes, variables).first != null) {
            scrollKey = null
            scrollAttempts = 0
            scrollLastLayout = null
            scrollSwitched = false
            return null
        }
        val key = "$actual|${tr.to}|${find.by}|${find.value}|${find.ancestorText.orEmpty()}|${find.rowText.orEmpty()}"
        val layout = nodes.joinToString("|") { n ->
            "${n.node.id}:${n.node.text}:${n.node.description}:${n.node.bounds}"
        }
        if (scrollKey != key) {
            scrollKey = key
            scrollAttempts = 0
            scrollLastLayout = null
            scrollSwitched = false
            scrollDirection = when (mode) {
                "up" -> "up"
                "down" -> "down"
                else -> scrollLastSuccessfulDirection ?: "down"
            }
        } else if (scrollLastLayout != null && scrollLastLayout == layout) {
            // The last swipe did not move the visible list: it hit an end.
            if (mode == "both" && !scrollSwitched) {
                scrollDirection = if (scrollDirection == "down") "up" else "down"
                scrollSwitched = true
            } else {
                lastReason = "could not find '${ScreenMatcher.fill(find.value, variables)}' after scrolling"
                return null
            }
        }
        val perDirection = find.scrollMax.coerceIn(0, 8)
        val max = if (mode == "both") perDirection * 2 else perDirection
        if (scrollAttempts >= max) {
            lastReason = "could not find '${ScreenMatcher.fill(find.value, variables)}' after scrolling"
            return null
        }
        scrollAttempts++
        scrollLastLayout = layout
        scrollLastSuccessfulDirection = scrollDirection
        return if (scrollDirection == "down") {
            Action(kind = "ui.swipe", x = 540, y = 1800, toX = 540, toY = 800)
        } else {
            Action(kind = "ui.swipe", x = 540, y = 800, toX = 540, toY = 1800)
        }
    }

    private fun durationMinutes(raw: String): String {
        val m = Regex("""(?:(\d+):)?(\d+):(\d+)""").find(raw) ?: return ""
        val h = m.groupValues[1].toIntOrNull() ?: 0
        val min = m.groupValues[2].toIntOrNull() ?: return ""
        val sec = m.groupValues[3].toIntOrNull() ?: 0
        return (h * 60 + min + if (sec >= 30) 1 else 0).toString()
    }

    private fun productOf(names: List<String>, variables: Map<String, String>): String {
        var product = 1L
        for (name in names) {
            val value = variables[name]?.trim()?.toLongOrNull() ?: return ""
            product *= value
        }
        return product.toString()
    }

    private fun maxDistanceMeters(rawValues: List<String>): String {
        val regex = Regex("""\(([0-9][0-9,]*\.?[0-9]*)\s*(mi|ft)\)""", RegexOption.IGNORE_CASE)
        var best = -1.0
        for (raw in rawValues) {
            val m = regex.find(raw) ?: continue
            val value = m.groupValues[1].replace(",", "").toDoubleOrNull() ?: continue
            val meters = if (m.groupValues[2].equals("mi", ignoreCase = true)) value * 1609.344 else value * 0.3048
            if (meters > best) best = meters
        }
        return if (best < 0.0) "" else Math.round(best).toString()
    }

    private fun sumDistanceMeters(rawValues: List<String>): String {
        val regex = Regex("""\(([0-9][0-9,]*\.?[0-9]*)\s*(mi|ft)\)""", RegexOption.IGNORE_CASE)
        var total = 0.0
        var found = false
        for (raw in rawValues) {
            val m = regex.find(raw) ?: continue
            val value = m.groupValues[1].replace(",", "").toDoubleOrNull() ?: continue
            total += if (m.groupValues[2].equals("mi", ignoreCase = true)) value * 1609.344 else value * 0.3048
            found = true
        }
        return if (found) Math.round(total).toString() else ""
    }

    private fun sumDurationMinutes(rawValues: List<String>): String {
        val regex = Regex("""(?:^(\d+):)?(\d+):(\d+)""")
        var total = 0
        var found = false
        for (raw in rawValues) {
            val m = regex.find(raw) ?: continue
            val h = m.groupValues[1].toIntOrNull() ?: 0
            val min = m.groupValues[2].toIntOrNull() ?: continue
            val sec = m.groupValues[3].toIntOrNull() ?: 0
            total += h * 60 + min + if (sec >= 30) 1 else 0
            found = true
        }
        return if (found) total.toString() else ""
    }

    private fun applyCaptures(tr: AnchorTransition, nodes: List<FlatNode>) {
        for ((name, selector) in tr.capture) {
            val hit = ScreenMatcher.resolve(selector, nodes, variables).first ?: continue
            val value = if (selector.by == "desc") hit.node.description else hit.node.text
            variables[name] = value
        }
    }

    private fun transition(tr: AnchorTransition, nodes: List<FlatNode>): Action? {
        // Captures are part of the candidate transition: if this alternative
        // cannot be taken, its captures must not leak into the next one.
        val before = LinkedHashMap(variables)
        applyCaptures(tr, nodes)
        val action = resolveAction(tr, nodes)
        if (action == null) {
            variables.clear()
            variables.putAll(before)
        }
        return action
    }

    private fun resolveAction(tr: AnchorTransition, nodes: List<FlatNode>): Action? {
        return when (tr.op) {
            "click" -> {
                val find = tr.find ?: return null
                if (find.point != null) {
                    // a fixed tap point for a control the tree cannot see
                    Action(kind = "ui.tap", x = find.point!!.first, y = find.point!!.second)
                } else if (find.by == "recipient") {
                    val wanted = ScreenMatcher.fill(find.value, variables)
                    val (row, address, error) = ScreenMatcher.resolveRecipient(nodes, wanted)
                    if (row == null) {
                        lastReason = "recipient: $error"
                        return null
                    }
                    address?.let { variables["to_address"] = it }
                    val target = ScreenMatcher.tapTarget(row, nodes, find.tapAncestor || find.by == "recipient")
                    if (target.node.ref.isBlank()) return null
                    Action(kind = "ui.tap", ref = target.node.ref)
                } else {
                    val hit = ScreenMatcher.resolve(find, nodes, variables).first ?: return null
                    val target = ScreenMatcher.tapTarget(hit, nodes, find.tapAncestor)
                    val tapPoint = find.tapPoint
                    if (tapPoint != null) {
                        // The control's centre sits under an invisible touch
                        // consumer (Google Maps' swap button): tap at the
                        // declared fraction of the target's bounds instead.
                        val bounds = target.node.bounds
                        if (bounds == null || bounds.size < 4) return null
                        val x = bounds[0] + ((bounds[2] - bounds[0]) * tapPoint.first).toInt()
                        val y = bounds[1] + ((bounds[3] - bounds[1]) * tapPoint.second).toInt()
                        Action(kind = "ui.tap", x = x, y = y)
                    } else {
                        if (target.node.ref.isBlank()) return null
                        Action(kind = "ui.tap", ref = target.node.ref)
                    }
                }
            }
            "long_press" -> {
                val find = tr.find ?: return null
                val hit = ScreenMatcher.resolve(find, nodes, variables).first ?: return null
                val target = ScreenMatcher.tapTarget(hit, nodes, find.tapAncestor)
                if (target.node.ref.isBlank()) return null
                Action(kind = "ui.longPress", ref = target.node.ref)
            }
            "set_text" -> {
                val focused = nodes.firstOrNull { it.node.focused && it.node.type.endsWith("EditText") }
                val chosen = tr.find?.let { find ->
                    ScreenMatcher.resolve(find, nodes, variables).first
                } ?: focused
                val template = tr.text.orEmpty()
                // ${current_text} carries the targeted field's visible value so a
                // transition can prepend/append around existing note content.
                val filled = if (template.contains("\${current_text}")) {
                    ScreenMatcher.fill(template, variables + ("current_text" to chosen?.node?.text.orEmpty()))
                } else {
                    ScreenMatcher.fill(template, variables)
                }
                val text = when {
                    tr.mode == "prepend" && chosen != null -> filled + chosen.node.text
                    tr.mode == "append" && chosen != null -> chosen.node.text + filled
                    else -> filled
                }
                Action(
                    kind = "ui.type",
                    text = text,
                    ref = chosen?.node?.ref?.takeIf { it.isNotBlank() },
                )
            }
            "set_number" -> setNumber(tr, nodes)
            "press" -> if (tr.key == "BACK") {
                Action(kind = "ui.back")
            } else {
                null // HOPA has no Enter action yet: the next rung submits this step
            }
            "wait" -> Action(kind = "ui.wait", timeoutMs = waitMs(tr).takeIf { it > 0 }?.toInt() ?: 500)
            "launch" -> ScreenMatcher.fill(tr.text.orEmpty(), variables).trim().takeIf { it.isNotBlank() }
                ?.let { Action(kind = "ui.launch", app = it, timeoutMs = 8_000) }
            "swipe", "drag" -> {
                val move = tr.move ?: return null
                val (x, y, toX, toY) = when {
                    move.fromX != null && move.fromY != null && move.toX != null && move.toY != null ->
                        listOf(move.fromX, move.fromY, move.toX, move.toY)
                    else -> {
                        // a delta from the resolved node's center, or the screen center
                        val hit = tr.find?.let { ScreenMatcher.resolve(it, nodes, variables).first }
                        val bounds = hit?.node?.bounds
                        val cx = bounds?.let { (it[0] + it[2]) / 2 } ?: SCREEN_CENTER_X
                        val cy = bounds?.let { (it[1] + it[3]) / 2 } ?: SCREEN_CENTER_Y
                        listOf(cx, cy, cx + move.deltaX, cy + move.deltaY)
                    }
                }
                Action(kind = "ui.swipe", x = x, y = y, toX = toX, toY = toY)
            }
            else -> null
        }
    }

    /**
     * One gesture toward the number a wheel (`set_number`) should show: [tr.find]
     * resolves the wheel node (its text or description starts with the current
     * number), [tr.text] is the target (templates filled from the mission), and
     * [AnchorTransition.range] makes the wheel cyclic. A short drag moves one
     * row; a fast 300 ms accessibility flick covers many rows, so the step asks
     * for a calibrated number of rows before the loop converges with a final
     * one-row correction. The graph's self-transition keeps calling this until
     * the screen matches the target state.
     */
    private fun setNumber(tr: AnchorTransition, nodes: List<FlatNode>): Action? {
        val find = tr.find ?: return null
        val hit = ScreenMatcher.resolve(find, nodes, variables).first ?: return null
        val shown = hit.node.description.ifBlank { hit.node.text }
        val current = Regex("\\d+").find(shown)?.value?.toIntOrNull() ?: return null
        val target = ScreenMatcher.fill(tr.text.orEmpty(), variables).trim().toIntOrNull() ?: return null
        var delta = target - current
        tr.range?.takeIf { it > 0 }?.let { range ->
            if (target !in 0 until range) return null
            delta = ((delta % range) + range) % range
            if (delta > range / 2) delta -= range
        }
        if (delta == 0) return null
        val bounds = hit.node.bounds ?: return null
        if (bounds.size < 4) return null
        val height = bounds[3] - bounds[1]
        val rowHeight = maxOf(1, height / 5)
        val screenBottom = nodes.mapNotNull { flat ->
            flat.node.bounds?.takeIf { it.size >= 4 }?.get(3)
        }.maxOrNull() ?: bounds[3]
        val inset = minOf(rowHeight / 4, maxOf(1, height / 10))
        val increasing = delta > 0
        val startY = if (increasing) bounds[3] - inset else bounds[1] + inset
        val available = if (increasing) startY else screenBottom - 1 - startY
        if (available < rowHeight) return null
        val rows = abs(delta)
        val distance = if (rows <= 4) {
            rowHeight
        } else {
            // The accessibility swipe lasts 300 ms; on this wheel that flicks
            // about one row per rowHeight/3 pixels. Cap the flick at the screen.
            val wanted = maxOf(6, rows - 1) * maxOf(1, rowHeight / 3)
            minOf(available, wanted).takeIf { it >= rowHeight } ?: rowHeight
        }
        val endY = if (increasing) startY - distance else startY + distance
        val x = (bounds[0] + bounds[2]) / 2
        return Action(kind = "ui.swipe", x = x, y = startY, toX = x, toY = endY)
    }

    private fun expect(tr: AnchorTransition) {
        // trust the expected state next step while its landmarks hold
        current = tr.to
        calls += tr.to
        // The executor's after-observation can catch the screen mid-transition;
        // give it re-observations within the transition's settling budget. A
        // re-observation costs one turn step, so the budget is capped at
        // MAX_SETTLE_ROUNDS even when wait_ms asks for more: a screen that
        // needs longer than that hands the step to the model instead of
        // spending the turn's step budget on observing.
        val wait = if (tr.op == "wait") 0L else waitMs(tr)
        settle = true
        settleBudget = if (wait > 0) {
            minOf(MAX_SETTLE_ROUNDS.toLong(), 1L + wait / SETTLE_ROUND_MS).toInt()
        } else {
            1
        }
        settleRounds = 0
        waitUntilMillis = 0L
        pendingWaitMillis = if (wait > 0) wait else 0L
    }

    /** The transition's wait: a templated wait_ms (camera seconds) wins when it resolves. */
    private fun waitMs(tr: AnchorTransition): Long {
        val template = tr.waitMsTemplate ?: return tr.waitMs.toLong()
        val filled = ScreenMatcher.fill(template, variables)
        return filled.trim().toLongOrNull()?.takeIf { it >= 0 } ?: tr.waitMs.toLong()
    }

    /** One re-observation for a step that sets no expected state (the home prelude). */
    private fun settleOnce() {
        settle = true
        settleBudget = 1
        settleRounds = 0
    }

    /**
     * WhatsApp contact missions must not start from an open chat with someone
     * else: back out to Home before opening the search/contact flow.
     */
    private fun wrongWhatsAppChat(chosen: AnchorApp, nodes: List<FlatNode>): Boolean {
        if (chosen.packageName != WHATSAPP_PACKAGE) return false
        val wanted = variables["contact"]?.trim().orEmpty()
        if (wanted.isEmpty()) return false
        val onScreen = whatsappContact(nodes) ?: return false
        return !onScreen.equals(wanted, ignoreCase = true)
    }

    /** The active chat's title on a WhatsApp conversation/attach/preview screen. */
    private fun whatsappContact(nodes: List<FlatNode>): String? {
        val node = nodes.asSequence()
            .map { it.node }
            .firstOrNull { it.id.orEmpty().endsWith("conversation_contact_name") }
            ?: return null
        return node.text.trim().ifEmpty { node.description.trim() }.ifEmpty { null }
    }

    /**
     * The draft on screen is what the send sends: its recipient chip must
     * match the mission's recipient before a send question is asked or a
     * reviewed send runs. A draft restored for another address (the person
     * left one open) or edited after the question never sends to the wrong
     * person. Without a chip the draft is not complete: nothing sends.
     */
    private fun draftRecipientMatches(chosen: AnchorApp, nodes: List<FlatNode>): Boolean {
        if (chosen.packageName == WHATSAPP_PACKAGE) {
            val contact = variables["contact"]?.takeIf { it.isNotBlank() } ?: return true
            val onScreen = whatsappContact(nodes) ?: return false
            return onScreen.equals(contact.trim(), ignoreCase = true)
        }
        val wanted = variables["to_address"] ?: variables["to"] ?: return true
        if (wanted.isBlank()) return true
        val chips = nodes.map { it.node }
            .filter { it.id.orEmpty().endsWith("peoplekit_chip") }
        if (chips.size != 1) {
            return false
        }
        val chip = chips.single()
        val labels = listOf(chip.text, chip.description).filter { it.isNotBlank() }
        // The observation producer redacts email addresses to "[email]" before
        // the anchor sees the tree, so a redacted chip cannot prove the address
        // text - the anchor already verified the pick when it resolved the
        // suggestion row (and the chip is the one the app offered). An
        // unredacted chip must still show the mission's recipient.
        if (labels.any { ScreenMatcher.REDACTED_EMAIL in it }) return true
        // Whole-label comparison: "dana@b.com" must never match "a@b.com".
        return labels.any { label ->
            label.split(',').any { part -> part.trim().equals(wanted.trim(), ignoreCase = true) }
        }
    }

    /** A destructive or outward step is a question, never a silent tap. */
    private fun ask(chosen: AnchorApp, state: AnchorState, tr: AnchorTransition): DecisionOutcome {
        val what = when {
            tr.outward && chosen.packageName == WHATSAPP_PACKAGE -> {
                val to = variables["contact"].orEmpty().ifBlank { variables["number"].orEmpty() }
                val suffix = if (to.isBlank()) "" else " to $to"
                "The message is ready$suffix. Send it?"
            }
            tr.outward && chosen.packageName == GEMINI_PACKAGE -> {
                val app = variables["app"].orEmpty().ifBlank { "the selected app" }
                val contact = variables["contact"].orEmpty().trim()
                    .replaceFirstChar { it.uppercase() }
                val suffix = if (contact.isBlank()) "" else " to $contact"
                "The picture is ready. Send it on $app$suffix?"
            }
            tr.outward -> "The draft is ready. Send the email to ${variables["to_address"].orEmpty()}?"
            else -> "Ready to ${ScreenMatcher.fill(tr.target, variables)} (${state.label})?"
        }
        // The option strings are the approval identity: the resume turn's goal
        // must be exactly one of them, so a bare "Yes" typed elsewhere cannot
        // claim the step.
        val yes = if (tr.outward) "Yes, send it" else "Yes, go ahead"
        val no = if (tr.outward) "No, don't send" else "No, cancel"
        approvals?.offer(
            AnchorApproval(
                appName = chosen.name,
                mission = goal,
                kind = kind,
                variables = variables.toMap(),
                state = state.id,
                transition = tr,
                sentBefore = if (tr.outward) sentBefore else null,
                yes = yes,
                no = no,
            ),
        )
        return DecisionOutcome(
            Decision.Ask("$what Nothing was done yet. Go ahead?", listOf(yes, no), needsApproval = true),
            policy = name,
        )
    }

    private fun finished(chosen: AnchorApp, state: AnchorState, nodes: List<FlatNode>): DecisionOutcome {
        val rawOutcome = chosen.outcomes["${state.id}:$kind"] ?: chosen.outcomes[state.id]
        val outcome = rawOutcome?.let { raw ->
            val filled = ScreenMatcher.fill(raw, variables)
            if (filled.startsWith("=")) filled.substring(1) else filled
        }
        val spec = chosen.collect
        if (outcome == null && spec != null && state.id in spec.states) {
            // Read the whole list: scroll while new rows keep coming (Shira: a
            // search returns every match, not the first one).
            val fresh = ScreenMatcher.listRows(nodes, spec).count { row ->
                listedKeys.add(spec.fields.keys.map { row[it].orEmpty() }) && listed.add(row)
            }
            val more = listPages == 0 || fresh > 0
            if (more && listed.size < spec.max && listPages < minOf(spec.maxScrolls, MAX_LIST_SCROLLS)) {
                listPages++
                return act(Action(kind = "ui.scroll", direction = "down"))
            }
        }
        // The scalar values the finished screen carries (maps' ETA): read them
        // so a scenario's next step can use them. Missing slots stay absent.
        chosen.collectValue?.takeIf { state.id in it.states }?.let { value ->
            collected.putAll(ScreenMatcher.collectValues(value, nodes, variables))
        }
        val say = when {
            outcome != null && rawOutcome?.startsWith("=") == true -> outcome
            outcome == "NOT_FOUND" && variables["folder"] != null -> "Nothing in ${variables["folder"]}."
            outcome == "NOT_FOUND" -> "Nothing matches '${variables["query"].orEmpty()}'."
            outcome != null -> "$outcome at ${state.label}."
            spec != null && state.id in spec.states -> listAnswer(state, spec)
            else -> "Done: ${state.label}."
        }
        return DecisionOutcome(Decision.Say(say), policy = name)
    }

    private fun listAnswer(state: AnchorState, spec: ListSpec): String {
        val shown = listed.take(spec.max)
        val head = when {
            shown.isEmpty() -> "No mail in ${state.label}."
            listed.size >= spec.max -> "The first ${shown.size} emails (${state.label}):"
            else -> "${shown.size} email(s) (${state.label}):"
        }
        val lines = shown.mapIndexed { i, row ->
            "${i + 1}. " + spec.fields.keys.mapNotNull { row[it] }.joinToString(" · ")
        }
        return (listOf(head) + lines).joinToString("\n")
    }

    private fun act(action: Action, then: String? = null): DecisionOutcome {
        lastReason = ""
        val filled = then?.let { ScreenMatcher.fill(it, variables) }
        return DecisionOutcome(Decision.Act(action, filled), policy = name)
    }

    /**
     * Flatten the accessibility tree; when OCR merged text is present, expose
     * it as a synthetic `ocr:text` node so anchors can read image-only screens.
     */
    private fun flatten(observation: Observation): List<FlatNode> {
        val marker = "OCR TEXT:\n"
        val index = observation.text.lastIndexOf(marker)
        val ocr = if (index >= 0) observation.text.substring(index + marker.length).trim() else ""
        if (ocr.isEmpty()) return ScreenMatcher.flatten(observation.tree)
        val node = ObservationNode(
            id = "ocr:text",
            type = "ocr",
            text = ocr,
            bounds = listOf(0, 0, observation.screenSize.width, observation.screenSize.height),
        )
        return ScreenMatcher.flatten(observation.tree.copy(children = observation.tree.children + node))
    }

    private fun pass(why: String): DecisionOutcome {
        lastReason = why
        return DecisionOutcome(Decision.NoPath, policy = name, handoffs = listOf("$name: $why"))
    }

    /**
     * A hard failure the anchor observed itself (the screen did not react to
     * the same step twice): the turn ends with an honest answer instead of
     * tapping the same control forever. Same behavior as the Python driver's
     * SystemExit for a repeated step.
     */
    private fun fail(why: String, failure: Failure = Failure.ERROR): DecisionOutcome {
        lastReason = why
        lastFailure = failure
        return DecisionOutcome(
            Decision.Say(
                "The screen did not react the way I expected, so I stopped: $why.",
                error = HopaError(ErrorCodes.BLOCKED, why),
            ),
            policy = name,
            handoffs = listOf("$name: $why"),
        )
    }

    /**
     * The action's identity for the repeat guard. A `ui.type` is identified by
     * its text, not the ref: the focused field's ref changes between looks and
     * would hide a loop that keeps typing into the same field.
     */
    private fun signature(action: Action): String = buildString {
        append(action.kind)
        if (action.kind != "ui.type") {
            append('|').append(action.ref.orEmpty())
            append('|').append(action.x ?: "")
            append(',').append(action.y ?: "")
        }
        append('|').append(action.text.orEmpty())
    }

    private companion object {
        /** How many re-observations may wait for the launched app to appear. */
        const val LAUNCH_WAIT_ROUNDS = 4

        /** The screen may stay on one state this long before the step fails. */
        const val STATE_TIMEOUT_MS = 60_000L

        /**
         * How many backs may leave a screen the app restored before the
         * mission starts (apps without a home_via path). The Python driver's
         * ensure_home allows six; the turn's step budget keeps this smaller.
         */
        const val HOME_BACK_ROUNDS = 4

        /** A turn has 14 steps (LoopConfig); the scrolls must leave room for the path to the list. */
        const val MAX_LIST_SCROLLS = 5

        /** The Gmail mission kind whose Send is gated and proven (app.json kind "send"). */
        const val SEND_KIND = "send"

        const val WHATSAPP_PACKAGE = "com.whatsapp"

        const val GEMINI_PACKAGE = "com.google.android.apps.bard"

        const val NONE = ""
        const val BEFORE = "before"
        const val AFTER = "after"
        const val SEARCH = "search"
        const val TYPE = "type"
        const val SUBMIT = "submit"
        const val READ = "read"
        const val BACK = "back"

        /** How many backs may return from the Sent search before giving up. */
        const val SNAPSHOT_BACKS = 4

        /** Settle waits that let a cold app finish drawing after a deep link. */
        const val INTENT_WAIT_ROUNDS = 3

        /** Re-observations allowed for the sent-result screen to draw. */
        const val SENT_PROOF_WAITS = 4

        /** A lazily-rendered screen gets at most this many re-observations. */
        const val MAX_SETTLE_ROUNDS = 12

        /** One settle round covers this many milliseconds of a wait budget. */
        const val SETTLE_ROUND_MS = 3000

        /** The fallback swipe anchor when a move has no resolved node. */
        const val SCREEN_CENTER_X = 540
        const val SCREEN_CENTER_Y = 1200
    }

    // The Sent fingerprint lifecycle, kept separate from the mission variables.
    private var sentPhase: String = NONE
    private var sentStep: String = SEARCH
    private var sentBacks = 0
    private var snapshotRows: List<String> = emptyList()
    private var sentBefore: List<String>? = null
    private var proofBefore: List<String>? = null
    private var sentProofWaits = 0
    private var activeProofState: String? = null

    /** A plan-approved Send ran in an app that has no Sent proof declared. */
    private var unprovenSend = false
}
