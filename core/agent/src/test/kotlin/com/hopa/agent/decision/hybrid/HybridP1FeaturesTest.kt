package com.hopa.agent.decision.hybrid

import com.hopa.agent.decision.Decision
import com.hopa.agent.decision.DecisionInput
import com.hopa.agent.decision.DecisionOutcome
import com.hopa.agent.decision.DecisionPolicy
import com.hopa.agent.decision.graph.ChainDecisionPolicy
import com.hopa.contracts.model.ActionScorer
import com.hopa.contracts.turn.TurnContext
import com.hopa.contracts.wire.Action
import com.hopa.contracts.wire.Observation
import com.hopa.contracts.wire.ObservationNode
import com.hopa.contracts.wire.ScreenSize
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class HybridP1FeaturesTest {

    @Test
    fun query_goal_classifier_and_buffer_accumulate_unique_text() {
        assertTrue(HybridQueryGoal.isQueryGoal("How many events are on Tuesday?"))
        assertTrue(HybridQueryGoal.isQueryGoal("Check the note and answer with the total cost."))
        assertFalse(HybridQueryGoal.isQueryGoal("Create a new contact for Ivan Adams."))

        val buf = QueryObservationBuffer()
        buf.observe(obsWithChildren(listOf(node("e1", "TextView", "Meeting at 3pm", 0, 0, 200, 100))))
        buf.observe(obsWithChildren(listOf(
            node("e1", "TextView", "Meeting at 3pm", 0, 0, 200, 100),
            node("e2", "TextView", "Dentist at 5pm", 0, 110, 200, 210),
        )))
        assertEquals("Meeting at 3pm | Dentist at 5pm", buf.summary())
    }

    @Test
    fun query_goal_routes_to_vlm_on_step_1_with_seen_text() = runBlocking {
        var scorerCalls = 0
        var seenNote = ""
        val scorer = ActionScorer { _, _, cands ->
            scorerCalls++
            FloatArray(cands.size) { 5f }
        }
        val vlm = object : HybridVlmPort {
            override suspend fun decideStep(
                input: DecisionInput,
                topCandidates: List<String>,
                handoffNote: String,
            ): VlmStepReply {
                seenNote = handoffNote
                return VlmStepReply.Act(Action(kind = "ui.scroll", direction = "down"))
            }
            override fun release() = Unit
        }
        val policy = HybridVlmDecisionPolicy(scorer = { scorer }, vlm = vlm)
        val input = DecisionInput(
            context = TurnContext(goal = "How many events are today?", platform = "android"),
            observation = obsWithChildren(listOf(
                node("e1", "Button", "Morning standup", 0, 0, 300, 100, clickable = true),
                node("e2", "Button", "Lunch sync", 0, 120, 300, 220, clickable = true),
            )),
            step = 1,
        )
        val ev = policy.evaluate(input)
        assertTrue(ev is HybridVlmDecisionPolicy.HybridEval.Outcome)
        assertEquals(0, scorerCalls)
        assertTrue(seenNote.contains("query_mode=true"))
        assertTrue(seenNote.contains("Morning standup"))
    }

    @Test
    fun snap_tap_snaps_to_smallest_node_and_preserves_seekbar_x() {
        val obs = obsWithChildren(listOf(
            node("container", "FrameLayout", "", 0, 0, 1080, 2400, clickable = true),
            node("btn", "Button", "Save", 100, 200, 300, 300, clickable = true),
            node("slider", "android.widget.SeekBar", "", 100, 500, 900, 580, clickable = true),
        ))
        val snappedBtn = HybridHelpers.snapTapToNode(obs, 110, 210)
        assertEquals("btn", snappedBtn.ref)
        assertEquals(200, snappedBtn.x)
        assertEquals(250, snappedBtn.y)

        val snappedSlider = HybridHelpers.snapTapToNode(obs, 850, 540)
        assertNull(snappedSlider.ref)
        assertEquals(850, snappedSlider.x)
        assertEquals(540, snappedSlider.y)

        val hints = HybridHelpers.compactElementHints(obs, maxItems = 12)
        assertTrue(hints.any { it.startsWith("Save (Button)") })
    }

    @Test
    fun chain_policy_forwards_hybrid_escalation_summary_into_remote_memory() = runBlocking {
        var receivedMemory = ""
        val hybrid = HybridChainDecisionPolicy(
            hybrid = HybridVlmDecisionPolicy(
                scorer = { ActionScorer { _, _, c -> FloatArray(c.size) { -10f } } },
                vlm = object : HybridVlmPort {
                    override suspend fun decideStep(
                        input: DecisionInput,
                        topCandidates: List<String>,
                        handoffNote: String,
                    ): VlmStepReply = VlmStepReply.Failed(HybridFailureReason.EXPLICIT_FAILURE, "blocked")
                    override fun release() = Unit
                },
            ),
            hasRemoteFallback = { true },
        )
        val remote = object : DecisionPolicy {
            override val name = "model"
            override suspend fun decide(input: DecisionInput): DecisionOutcome {
                receivedMemory = input.context.memory
                return DecisionOutcome(Decision.Act(Action(kind = "ui.back")), policy = name)
            }
        }
        val chain = ChainDecisionPolicy(listOf(hybrid, remote))
        val out = chain.decide(
            DecisionInput(
                context = TurnContext(goal = "Do something", memory = "base mem", platform = "android"),
                observation = obsWithChildren(listOf(
                    node("a", "Button", "OK", 0, 0, 200, 100, clickable = true),
                    node("b", "Button", "Cancel", 0, 120, 200, 220, clickable = true),
                )),
                step = 0,
            ),
        )
        assertEquals("model", out.policy)
        assertTrue(receivedMemory.contains("base mem"))
        assertTrue(receivedMemory.contains("hybrid: explicit_failure"))
        assertTrue(receivedMemory.contains("hybrid_summary:"))
    }

    @Test
    fun tracker_escalates_on_wait_spam_same_action_and_toggle_cycle() {
        val waitTracker = HybridProgressTracker(budget = HybridBudget())
        waitTracker.observeBeforeAction("s1")
        waitTracker.recordAction("ui.wait", "ui.wait|null|null|null|null,null|null", "wait 1")
        assertNull(waitTracker.checkActionLoop())
        waitTracker.observeBeforeAction("s2")
        waitTracker.recordAction("ui.wait", "ui.wait|null|null|null|null,null|null", "wait 2")
        assertEquals(HybridFailureReason.NO_PROGRESS_LOOP, waitTracker.checkActionLoop())

        val sameTracker = HybridProgressTracker(budget = HybridBudget())
        repeat(5) { i ->
            sameTracker.observeBeforeAction("num_$i")
            sameTracker.recordAction("ui.tap", "tap_click_me", "Click Me")
            assertNull(sameTracker.checkActionLoop(), "5 identical clicks must be allowed (e.g. BrowserMultiply)")
        }
        sameTracker.observeBeforeAction("num_5")
        sameTracker.recordAction("ui.tap", "tap_click_me", "Click Me")
        assertEquals(HybridFailureReason.NO_PROGRESS_LOOP, sameTracker.checkActionLoop())

        val toggleTracker = HybridProgressTracker(budget = HybridBudget())
        repeat(2) { i ->
            toggleTracker.observeBeforeAction("tick_${i * 2}")
            toggleTracker.recordAction("ui.tap", "btn_start", "Start")
            assertNull(toggleTracker.checkActionLoop())
            toggleTracker.observeBeforeAction("tick_${i * 2 + 1}")
            toggleTracker.recordAction("ui.tap", "btn_pause", "Pause")
        }
        assertEquals(HybridFailureReason.CYCLE_DETECTED, toggleTracker.checkActionLoop())
    }

    @Test
    fun findEditableAt_uses_box_edge_distance_and_singleFocusedEditable_fallback() {
        val screen = obsWithChildren(listOf(
            ObservationNode(
                ref = "wide",
                type = "android.widget.EditText",
                visible = true,
                focused = true,
                bounds = listOf(100, 400, 1000, 520),
            ),
        ))
        // Right outside the far-left edge (x=20, 80px from edge, >450px from center).
        assertEquals("wide", HybridHelpers.findEditableAt(screen, 20, 460)?.ref)
        assertEquals("wide", HybridHelpers.singleFocusedEditable(screen)?.ref)
    }

    @Test
    fun checkDoneClaim_blocks_prompt_echoes_and_premature_query_guesses() {
        val qt = HybridProgressTracker(budget = HybridBudget())
        qt.recordAction("ui.launch", "launch", "open app", countTowardStepLimit = false)
        assertEquals(
            HybridFailureReason.UNPROVEN_ANSWER,
            qt.checkDoneClaim("How many events today?", "None", isQueryGoal = true),
        )
        assertEquals(
            HybridFailureReason.UNPROVEN_ANSWER,
            qt.checkDoneClaim("What events October 27?", "mmbert_miss", isQueryGoal = true),
        )
        qt.recordAction("ui.scroll", "scroll_down", "scroll")
        assertEquals(
            HybridFailureReason.UNPROVEN_ANSWER,
            qt.checkDoneClaim("Do I have any events?", "None", isQueryGoal = true),
        )
        assertNull(qt.checkDoneClaim("How many tasks?", "3", isQueryGoal = true))
        qt.recordAction("ui.tap", "tap_event", "open event")
        assertNull(qt.checkDoneClaim("Do I have any events?", "None", isQueryGoal = true))
    }

    private fun obsWithChildren(children: List<ObservationNode>): Observation = Observation(
        id = "o1",
        timestamp = 0,
        app = "com.example.test",
        screenSize = ScreenSize(1080, 2400),
        tree = ObservationNode(ref = "root", type = "FrameLayout", id = "", text = "", visible = true, children = children),
    )

    private fun node(
        ref: String,
        type: String,
        text: String,
        l: Int,
        t: Int,
        r: Int,
        b: Int,
        clickable: Boolean = false,
    ): ObservationNode = ObservationNode(
        ref = ref,
        type = type,
        id = "",
        text = text,
        clickable = clickable,
        visible = true,
        bounds = listOf(l, t, r, b),
    )
}
