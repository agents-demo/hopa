package com.hopa.agent.decision.anchor

import com.hopa.agent.decision.Decision
import com.hopa.agent.decision.DecisionInput
import com.hopa.agent.decision.DecisionOutcome
import com.hopa.agent.decision.DecisionPolicy
import com.hopa.contracts.wire.Action
import com.hopa.decision.anchor.AnchorApp
import com.hopa.decision.anchor.AnchorDates
import com.hopa.decision.anchor.AnchorEngine
import com.hopa.decision.anchor.AnchorState
import com.hopa.decision.anchor.AnchorTransition
import com.hopa.decision.anchor.FlatNode
import com.hopa.decision.anchor.ListSpec
import com.hopa.decision.anchor.MissionParser
import com.hopa.decision.anchor.ScreenMatcher
import com.hopa.decision.anchor.Selector
import java.time.LocalDate

/**
 * The decision anchors in the graph slot of the ladder (ADR-0027): the
 * "Graph for this app" path of docs/design/architecture/turn-flow.md, next to
 * the hand-written graph and under the same name, so the receipt and the chat
 * say "Anchors". It answers the
 * steps it is sure of and says [Decision.NoPath] for the rest, so the next rung
 * (a command, the model) takes that step. That is the escalation order
 * anchor -> model -> person: the anchors never ask the person about an
 * ambiguity, only the model does.
 *
 * - The prompt is read once ([MissionParser]); an unknown, invalid or ambiguous
 *   prompt is NoPath for the whole turn.
 * - Each step identifies the screen, lets the rules pick the next state, and
 *   turns that transition into `ui.tap` / `ui.type` / `ui.back` / `ui.launch`.
 *   Several transitions to one state are alternatives, tried in order.
 * - An `approval` transition (a delete) is never tapped: it is a question to the
 *   person. An `outward` one (Gmail Send) is tapped like any other step;
 *   sending needs no yes (Shira's rule).
 * - A list at the end (inbox, folder, search results) is read whole, scrolling
 *   until no new row shows.
 * - Unknown screen, abstaining rules, a control that is not on screen, or a key
 *   HOPA cannot press (Enter): NoPath.
 *
 * One instance serves one turn: [goal] is the turn's goal. [now] is the device
 * date (the calendar's "today"): its selectors are relative to it.
 */
class AnchorDecisionPolicy(
    private val goal: String,
    private val apps: List<AnchorApp>,
    private val threshold: Double = AnchorEngine.DEFAULT_THRESHOLD,
    private val now: LocalDate = LocalDate.now(),
) : DecisionPolicy {
    /** The graph slot's name: the receipt turns it into TurnSource.GRAPH ("Anchors"). */
    override val name: String = "anchors"

    private var started = false
    private var app: AnchorApp? = null
    private var kind: String = ""
    private val variables = LinkedHashMap<String, String>()
    private val calls = ArrayList<String>()
    private var current: String? = null
    private var launched = false

    /** The home prelude (home_via): the mission starts only from the home state. */
    private var homeReached = false
    private var afterHomeRow = false

    /**
     * One re-observation after an act whose expected state did not show yet:
     * the executor's after-observation can catch a screen mid-transition (a
     * closing drawer, a save that is still animating), and re-tapping a control
     * while it moves is how runs lose their place. An `ui.observe` costs one
     * step and hands back the settled screen.
     */
    private var settle = false

    /** The list read so far at the end, across scrolls. */
    private val listed = ArrayList<Map<String, String>>()
    private val listedKeys = HashSet<List<String>>()
    private var listPages = 0

    /** Why the last step was handed on, for the run log and tests. */
    var lastReason: String = ""
        private set

    override suspend fun decide(input: DecisionInput): DecisionOutcome {
        if (!started) {
            started = true
            choose()
        }
        val chosen = app ?: return pass(lastReason.ifBlank { "no anchor mission" })
        if (input.atStepLimit) {
            // The loop's last look: when the final state is already on screen
            // (the last act landed just before the limit), finish the turn
            // instead of handing a done turn to the model.
            val last = input.observation
            if (last != null && last.app.equals(chosen.packageName, ignoreCase = true)) {
                val nodes = ScreenMatcher.flatten(last.tree)
                val actual = ScreenMatcher.identify(chosen.graph, nodes, variables)
                val state = actual?.let { chosen.graph.states[it] }
                if (state != null && state.final) {
                    return finished(chosen, state, nodes)
                }
            }
            return pass("step limit: the model sums up")
        }
        val observation = input.observation ?: return pass("no screen")
        if (observation.app.isNotEmpty() && !observation.app.equals(chosen.packageName, ignoreCase = true)) {
            if (launched) return pass("${chosen.packageName} is not in front")
            launched = true
            return act(Action(kind = "ui.launch", app = chosen.packageName, timeoutMs = 8_000))
        }
        val nodes = ScreenMatcher.flatten(observation.tree)
        val tracked = current?.let { chosen.graph.states[it] }
        val actual = if (tracked != null && tracked.conditions.isNotEmpty() &&
            ScreenMatcher.holds(tracked.conditions, nodes, variables)
        ) {
            tracked.id
        } else {
            ScreenMatcher.identify(chosen.graph, nodes, variables)
        }
        // The screen did not reach the state the last act expected: look again
        // once instead of re-tapping a control that is still moving.
        if (settle) {
            settle = false
            if (actual != current) {
                return act(Action(kind = "ui.observe"))
            }
        }
        if (actual == null) {
            // The home row keeps the last-viewed month, so the grid after it can
            // show a month no state matches: Jump to Today pins the current one.
            val via = chosen.homeVia
            val todayButton = via?.todayButton
            if (!homeReached && todayButton != null && afterHomeRow) {
                val today = tapAction(todayButton, nodes)
                if (today != null) {
                    afterHomeRow = false
                    current = null
                    settle = true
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
                    settle = true
                    return act(drawer)
                }
            }
            return pass("unknown screen")
        }
        if (actual != current) {
            current = actual
            calls += actual
        }
        // The goal state may already be on screen (the event exists): finish
        // before the home prelude would drag the app away from it.
        val state = chosen.graph.states.getValue(actual)
        if (state.final) return finished(chosen, state, nodes)
        // The calendar may open on whatever view the person left it on: drive it
        // to its home state first, the same way the Python replay's home_via does.
        if (!homeReached && chosen.homeVia != null && actual != chosen.homeState) {
            return homeStep(chosen, actual, nodes)
        }
        homeReached = true
        val options = state.transitions.map { it.to }.toSet() + AnchorEngine.FINISH
        val prediction = AnchorEngine.predict(chosen.rules, goal, calls, options, threshold, kind = kind)
        if (prediction.askModel) return pass("rules abstain at $actual")
        val next = prediction.chosen!!
        if (next == AnchorEngine.FINISH) {
            return if (actual in chosen.finishStates) finished(chosen, state, nodes) else pass("finish at $actual")
        }
        // Several transitions may lead to the chosen state (tap the suggestion,
        // else press Enter): the first one HOPA can do on this screen wins.
        lastReason = ""
        for (tr in state.transitions.filter { it.to == next }) {
            if (tr.approval) return approval(state, tr)
            transition(tr, nodes)?.let { return act(it, tr.then) }
            if (lastReason.isNotEmpty()) break
        }
        return pass(lastReason.ifBlank { "cannot reach $next from $actual on this screen" })
    }

    private fun choose() {
        for (candidate in apps) {
            val parsed = MissionParser.parse(candidate, goal)
            when (parsed.status) {
                "OK" -> {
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
                    // An app without a home_via path starts its mission wherever it opens.
                    homeReached = candidate.homeVia == null
                    return
                }
                // anchor -> model -> person: an ambiguous prompt goes to the model
                "NEEDS_USER" -> {
                    lastReason = "ambiguous prompt: ${parsed.reason}"
                    return
                }
            }
        }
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
            settle = true
            return act(Action(kind = "ui.back"))
        }
        if (actual == via.drawerState) {
            current = null
            val row = tapAction(via.homeRow, nodes)
            if (row != null) {
                afterHomeRow = true
                settle = true
                return act(row)
            }
            return pass("the home row is not on screen")
        }
        current = null
        val drawer = tapAction(via.drawerButton, nodes)
            ?: return pass(lastReason.ifBlank { "the drawer button is not on screen" })
        settle = true
        return act(drawer)
    }

    /** The tap for a selector, without the graph bookkeeping [transition] does. */
    private fun tapAction(selector: Selector, nodes: List<FlatNode>): Action? {
        lastReason = ""
        val hit = ScreenMatcher.resolve(selector, nodes, variables).first ?: return null
        val target = ScreenMatcher.tapTarget(hit, nodes, selector.tapAncestor)
        if (target.node.ref.isBlank()) return null
        return Action(kind = "ui.tap", ref = target.node.ref)
    }

    private fun transition(tr: AnchorTransition, nodes: List<FlatNode>): Action? {
        return when (tr.op) {
            "click" -> {
                val find = tr.find ?: return null
                val hit = if (find.by == "recipient") {
                    val wanted = ScreenMatcher.fill(find.value, variables)
                    val (row, address, error) = ScreenMatcher.resolveRecipient(nodes, wanted)
                    if (row == null) {
                        lastReason = "recipient: $error"
                        return null
                    }
                    variables["to_address"] = address!!
                    row
                } else {
                    ScreenMatcher.resolve(find, nodes, variables).first ?: return null
                }
                val target = ScreenMatcher.tapTarget(hit, nodes, find.tapAncestor || find.by == "recipient")
                if (target.node.ref.isBlank()) return null
                expect(tr)
                Action(kind = "ui.tap", ref = target.node.ref)
            }
            "set_text" -> {
                val focused = nodes.firstOrNull { it.node.focused && it.node.type.endsWith("EditText") }
                expect(tr)
                Action(
                    kind = "ui.type",
                    text = ScreenMatcher.fill(tr.text.orEmpty(), variables),
                    ref = focused?.node?.ref?.takeIf { it.isNotBlank() },
                )
            }
            "press" -> if (tr.key == "BACK") {
                expect(tr)
                Action(kind = "ui.back")
            } else {
                null // HOPA has no Enter action yet: the next rung submits this step
            }
            else -> null
        }
    }

    private fun expect(tr: AnchorTransition) {
        // trust the expected state next step while its landmarks hold
        current = tr.to
        calls += tr.to
        // The executor's after-observation can catch the screen mid-transition;
        // give it one re-observation before acting again.
        settle = true
    }

    private fun approval(state: AnchorState, tr: AnchorTransition): DecisionOutcome = DecisionOutcome(
        Decision.Ask(
            "Ready to ${ScreenMatcher.fill(tr.target, variables)} (${state.label}). Nothing was done yet. Go ahead?",
            listOf("Yes", "No"),
        ),
        policy = name,
    )

    private fun finished(chosen: AnchorApp, state: AnchorState, nodes: List<FlatNode>): DecisionOutcome {
        val outcome = chosen.outcomes[state.id]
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
        val say = when {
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
        return DecisionOutcome(Decision.Act(action, then), policy = name)
    }

    private fun pass(why: String): DecisionOutcome {
        lastReason = why
        return DecisionOutcome(Decision.NoPath, policy = name, handoffs = listOf("$name: $why"))
    }

    private companion object {
        /** A turn has 14 steps (LoopConfig); the scrolls must leave room for the path to the list. */
        const val MAX_LIST_SCROLLS = 5
    }
}
