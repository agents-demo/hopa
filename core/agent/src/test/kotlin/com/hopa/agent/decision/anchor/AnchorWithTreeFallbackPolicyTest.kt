package com.hopa.agent.decision.anchor

import com.hopa.agent.decision.Decision
import com.hopa.agent.decision.DecisionInput
import com.hopa.agent.decision.tree.TreeRankerDecisionPolicy
import com.hopa.contracts.model.ActionScorer
import com.hopa.contracts.turn.TurnContext
import com.hopa.contracts.wire.Observation
import com.hopa.contracts.wire.ObservationNode
import com.hopa.contracts.wire.ScreenSize
import com.hopa.decision.anchor.AnchorApp
import com.hopa.decision.anchor.AnchorGraph
import com.hopa.decision.anchor.AnchorRule
import com.hopa.decision.anchor.AnchorState
import com.hopa.decision.anchor.AnchorTransition
import com.hopa.decision.anchor.Condition
import com.hopa.decision.anchor.ParsedMission
import com.hopa.decision.anchor.Selector
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * The anchor answers first; an anchor error, a state timeout or ASK_MODEL hands
 * the step to the decision model (mmBert tree ranker), and the fallback latches
 * for the rest of the turn.
 */
class AnchorWithTreeFallbackPolicyTest {

    private companion object {
        const val PKG = "com.example.test"
    }

    @Test
    fun ask_model_hands_the_step_to_the_decision_model_and_latches() = runBlocking {
        val anchor = anchor(rules = emptyList())
        val policy = AnchorWithTreeFallbackPolicy(anchor, tree())
        val input = input(screenA(), step = 0)

        val first = policy.decide(input)

        val act = first.decision as Decision.Act
        assertEquals("set1", act.action.ref)
        assertEquals("tree", first.policy)
        assertEquals(listOf("anchors+tree: ask_model"), first.handoffs)

        // Latched: even on the anchor's final screen, the decision model decides
        // and the anchor is not consulted again.
        val second = policy.decide(input(screenB(), step = 1))
        val again = (second.decision as Decision.Act).action
        assertEquals("set1", again.ref)
        assertEquals("tree", second.policy)
    }

    @Test
    fun an_anchor_error_hands_the_failing_step_to_the_decision_model() = runBlocking {
        val anchor = anchor(rules = listOf(rule()))
        val policy = AnchorWithTreeFallbackPolicy(anchor, tree())
        val screen = screenA()

        // Tap, settle observe, tap, settle observe, then the repeat guard fails.
        assertEquals("b1", (policy.decide(input(screen, step = 0)).decision as Decision.Act).action.ref)
        assertEquals("ui.observe", (policy.decide(input(screen, step = 1)).decision as Decision.Act).action.kind)
        assertEquals("b1", (policy.decide(input(screen, step = 2)).decision as Decision.Act).action.ref)
        assertEquals("ui.observe", (policy.decide(input(screen, step = 3)).decision as Decision.Act).action.kind)

        val fourth = policy.decide(input(screen, step = 4))

        val act = fourth.decision as Decision.Act
        assertEquals("set1", act.action.ref)
        assertEquals("tree", fourth.policy)
        assertEquals(AnchorDecisionPolicy.Failure.ERROR, anchor.lastFailure)
        assertEquals(listOf("anchors+tree: anchor_error"), fourth.handoffs)
    }

    @Test
    fun a_state_timeout_hands_the_step_to_the_decision_model() = runBlocking {
        val time = longArrayOf(1_000L)
        val anchor = anchor(rules = emptyList(), clock = { time[0] })
        val policy = AnchorWithTreeFallbackPolicy(anchor, tree())
        val unknown = unknownScreen()

        // First look starts the state clock; the anchor passes for an unknown screen.
        val first = policy.decide(input(unknown, step = 0))
        assertEquals(Decision.NoPath, first.decision)
        assertEquals("anchors", first.policy)

        time[0] = 62_000L
        val second = policy.decide(input(unknown, step = 1))

        val act = second.decision as Decision.Act
        assertEquals("set1", act.action.ref)
        assertEquals("tree", second.policy)
        assertEquals(AnchorDecisionPolicy.Failure.TIMEOUT, anchor.lastFailure)
        assertEquals(listOf("anchors+tree: anchor_timeout"), second.handoffs)
    }

    @Test
    fun a_non_trigger_pass_keeps_the_anchor_outcome() = runBlocking {
        var treeAsked = false
        val fallback = TreeRankerDecisionPolicy(
            scorer = {
                ActionScorer { _, _, candidates ->
                    treeAsked = true
                    FloatArray(candidates.size) { 1f }
                }
            },
            firstStep = 0,
            lastStep = Int.MAX_VALUE,
        )
        val anchor = anchor(rules = emptyList())
        val policy = AnchorWithTreeFallbackPolicy(anchor, fallback)

        val outcome = policy.decide(input(unknownScreen(), step = 0))

        assertEquals(Decision.NoPath, outcome.decision)
        assertEquals("anchors", outcome.policy)
        assertTrue(outcome.handoffs.single().startsWith("anchors: unknown screen"), outcome.handoffs.toString())
        assertTrue(!treeAsked)
    }

    @Test
    fun an_anchor_question_is_never_intercepted() = runBlocking {
        val anchor = anchor(rules = listOf(rule()), guarded = true)
        var treeAsked = false
        val fallback = TreeRankerDecisionPolicy(
            scorer = {
                ActionScorer { _, _, candidates ->
                    treeAsked = true
                    FloatArray(candidates.size) { 1f }
                }
            },
            firstStep = 0,
            lastStep = Int.MAX_VALUE,
        )
        val policy = AnchorWithTreeFallbackPolicy(anchor, fallback)

        val outcome = policy.decide(input(screenA(), step = 0))

        assertTrue(outcome.decision is Decision.Ask, "decision=${outcome.decision}")
        assertEquals("anchors", outcome.policy)
        assertTrue(!treeAsked)
    }

    @Test
    fun a_latched_miss_declares_an_error_instead_of_falling_through() = runBlocking {
        val anchor = anchor(rules = emptyList())
        val weakTree = TreeRankerDecisionPolicy(
            scorer = {
                ActionScorer { _, _, candidates -> FloatArray(candidates.size) { 0f } }
            },
            firstStep = 0,
            lastStep = Int.MAX_VALUE,
        )
        val policy = AnchorWithTreeFallbackPolicy(anchor, weakTree)

        val outcome = policy.decide(input(screenA(), step = 0))

        val failed = outcome.decision as Decision.Failed
        assertTrue(failed.error.message.contains("no safe step"), failed.error.message)
        assertTrue(failed.error.message.contains("low_confidence"), failed.error.message)
        assertEquals("tree", outcome.policy)
        assertEquals(listOf("anchors+tree: ask_model"), outcome.handoffs)
    }

    @Test
    fun a_latched_step_limit_stops_honestly() = runBlocking {
        val anchor = anchor(rules = emptyList())
        val policy = AnchorWithTreeFallbackPolicy(anchor, tree())

        val first = policy.decide(input(screenA(), step = 0))
        assertTrue(first.decision is Decision.Act)

        val last = policy.decide(input(screenA(), step = 14, atStepLimit = true))

        val say = last.decision as Decision.Say
        assertNotNull(say.error)
        assertEquals("tree", last.policy)
    }

    @Test
    fun the_fallback_step_cap_declares_an_error() = runBlocking {
        val anchor = anchor(rules = emptyList())
        val policy = AnchorWithTreeFallbackPolicy(anchor, tree(), maxFallbackSteps = 2)

        assertTrue(policy.decide(input(screenA(), step = 0)).decision is Decision.Act)
        assertTrue(policy.decide(input(screenA(), step = 1)).decision is Decision.Act)
        val capped = policy.decide(input(screenA(), step = 2))

        val failed = capped.decision as Decision.Failed
        assertTrue(failed.error.message.contains("did not finish within 2 steps"), failed.error.message)
        assertEquals("tree", capped.policy)
    }

    @Test
    fun a_disabled_fallback_returns_the_anchor_outcome_unchanged() = runBlocking {
        var treeAsked = false
        val fallback = TreeRankerDecisionPolicy(
            scorer = {
                ActionScorer { _, _, candidates ->
                    treeAsked = true
                    FloatArray(candidates.size) { 1f }
                }
            },
            firstStep = 0,
            lastStep = Int.MAX_VALUE,
        )
        val anchor = anchor(rules = emptyList())
        val policy = AnchorWithTreeFallbackPolicy(anchor, fallback, enabled = { false })

        val outcome = policy.decide(input(screenA(), step = 0))

        assertEquals(Decision.NoPath, outcome.decision)
        assertEquals("anchors", outcome.policy)
        assertEquals(listOf("anchors: rules abstain at s0"), outcome.handoffs)
        assertTrue(!treeAsked)
    }

    @Test
    fun a_missing_scorer_returns_the_anchor_outcome_and_does_not_latch() = runBlocking {
        val fallback = TreeRankerDecisionPolicy(
            scorer = { null },
            firstStep = 0,
            lastStep = Int.MAX_VALUE,
        )
        val policy = AnchorWithTreeFallbackPolicy(anchor(rules = emptyList()), fallback)

        val first = policy.decide(input(screenA(), step = 0))
        val second = policy.decide(input(screenA(), step = 1))

        assertEquals(Decision.NoPath, first.decision)
        assertEquals("anchors", first.policy)
        assertEquals(listOf("anchors: rules abstain at s0"), first.handoffs)
        assertEquals(Decision.NoPath, second.decision)
        assertEquals("anchors", second.policy)
    }

    @Test
    fun a_corrupt_scorer_returns_the_anchor_outcome_and_does_not_latch() = runBlocking {
        val fallback = TreeRankerDecisionPolicy(
            scorer = { error("corrupt weights") },
            firstStep = 0,
            lastStep = Int.MAX_VALUE,
        )
        val policy = AnchorWithTreeFallbackPolicy(anchor(rules = emptyList()), fallback)

        val outcome = policy.decide(input(screenA(), step = 0))

        assertEquals(Decision.NoPath, outcome.decision)
        assertEquals("anchors", outcome.policy)
        assertEquals(listOf("anchors: rules abstain at s0"), outcome.handoffs)
    }

    @Test
    fun switching_the_fallback_off_after_the_latch_returns_to_the_anchor() = runBlocking {
        var on = true
        var treeCalls = 0
        val fallback = TreeRankerDecisionPolicy(
            scorer = {
                ActionScorer { _, _, candidates ->
                    treeCalls++
                    FloatArray(candidates.size) { index ->
                        if (candidates[index] == "click Settings") 6f else 0f
                    }
                }
            },
            firstStep = 0,
            lastStep = Int.MAX_VALUE,
        )
        val policy = AnchorWithTreeFallbackPolicy(anchor(rules = emptyList()), fallback, enabled = { on })

        val first = policy.decide(input(screenA(), step = 0))
        assertTrue(first.decision is Decision.Act)
        val callsAfterFirst = treeCalls

        on = false
        val second = policy.decide(input(screenA(), step = 1))

        assertEquals(Decision.NoPath, second.decision)
        assertEquals("anchors", second.policy)
        assertEquals(listOf("anchors: rules abstain at s0"), second.handoffs)
        assertEquals(callsAfterFirst, treeCalls)
    }

    @Test
    fun a_confident_done_candidate_after_the_latch_ends_with_an_answer_not_an_error() = runBlocking {
        val doneTree = TreeRankerDecisionPolicy(
            scorer = {
                ActionScorer { _, _, candidates ->
                    FloatArray(candidates.size) { index ->
                        if (candidates[index] == "task complete done") 6f else 0f
                    }
                }
            },
            firstStep = 0,
            lastStep = Int.MAX_VALUE,
        )
        val policy = AnchorWithTreeFallbackPolicy(anchor(rules = emptyList()), doneTree)

        val outcome = policy.decide(input(screenA(), step = 0))

        val say = outcome.decision as Decision.Say
        assertNull(say.error)
        assertTrue(say.answer.contains("appears complete"), say.answer)
        assertEquals("tree", outcome.policy)
        assertEquals(listOf("anchors+tree: ask_model"), outcome.handoffs)
    }

    private fun rule() = AnchorRule(
        id = "r1",
        decision = "s1",
        intentKind = "mission_kind",
        intentValues = listOf("test"),
        progressKind = "last_call",
        progressValue = "s0",
        probability = 1.0,
        description = "go to done",
    )

    private fun app(rules: List<AnchorRule>, guarded: Boolean = false) = AnchorApp(
        name = "testapp",
        packageName = PKG,
        homeState = "s0",
        missions = emptyList(),
        finishStates = setOf("s1"),
        outcomes = emptyMap(),
        labelCues = emptyMap(),
        graph = AnchorGraph(
            mapOf(
                "s0" to AnchorState(
                    id = "s0",
                    label = "Home",
                    final = false,
                    priority = 2,
                    conditions = listOf(Condition(kind = "text", values = listOf("Alpha"))),
                    transitions = listOf(
                        AnchorTransition(
                            to = "s1",
                            op = "click",
                            target = "Beta",
                            find = Selector(by = "text", value = "Beta"),
                            text = null,
                            key = null,
                            approval = guarded,
                        ),
                    ),
                ),
                "s1" to AnchorState(
                    id = "s1",
                    label = "Done",
                    final = true,
                    priority = 1,
                    conditions = listOf(Condition(kind = "text", values = listOf("Beta"))),
                    transitions = emptyList(),
                ),
            ),
        ),
        rules = rules,
    )

    private fun anchor(rules: List<AnchorRule>, guarded: Boolean = false, clock: () -> Long = { 1_000L }) =
        AnchorDecisionPolicy(
            goal = "test goal",
            apps = listOf(app(rules, guarded)),
            mission = ParsedMission(status = "OK", kind = "test"),
            clock = clock,
        )

    /** Always names "click Settings"; the anchor's own label ("Beta") is not chosen. */
    private fun tree() = TreeRankerDecisionPolicy(
        scorer = {
            ActionScorer { _, _, candidates ->
                FloatArray(candidates.size) { index ->
                    if (candidates[index] == "click Settings") 6f else 0f
                }
            }
        },
        firstStep = 0,
        lastStep = Int.MAX_VALUE,
    )

    private fun input(screen: Observation?, step: Int = 0, atStepLimit: Boolean = false) = DecisionInput(
        context = TurnContext(goal = "test goal"),
        observation = screen,
        step = step,
        atStepLimit = atStepLimit,
    )

    private fun screenA(): Observation = screen(
        ObservationNode(ref = "t1", type = "TextView", text = "Alpha"),
        ObservationNode(ref = "b1", type = "Button", text = "Beta", clickable = true, bounds = listOf(0, 0, 100, 50)),
        ObservationNode(
            ref = "set1",
            type = "Button",
            text = "Settings",
            clickable = true,
            bounds = listOf(0, 60, 100, 110),
        ),
    )

    /** The anchor app's final state (Beta), with a tappable control for the ranker. */
    private fun screenB(): Observation = screen(
        ObservationNode(ref = "b1", type = "Button", text = "Beta", clickable = true, bounds = listOf(0, 0, 100, 50)),
        ObservationNode(
            ref = "set1",
            type = "Button",
            text = "Settings",
            clickable = true,
            bounds = listOf(0, 60, 100, 110),
        ),
    )

    /** Matches no anchor state (no Alpha, no Beta), with a tappable control for the ranker. */
    private fun unknownScreen(): Observation = screen(
        ObservationNode(
            ref = "set1",
            type = "Button",
            text = "Settings",
            clickable = true,
            bounds = listOf(0, 60, 100, 110),
        ),
    )

    private fun screen(vararg nodes: ObservationNode): Observation = Observation(
        id = "obs",
        timestamp = 0,
        screenSize = ScreenSize(1080, 2340),
        app = PKG,
        tree = ObservationNode(ref = "e0", type = "root", children = nodes.toList()),
    )
}
