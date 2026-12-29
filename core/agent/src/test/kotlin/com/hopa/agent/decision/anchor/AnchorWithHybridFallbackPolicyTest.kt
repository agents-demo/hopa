package com.hopa.agent.decision.anchor

import com.hopa.agent.decision.Decision
import com.hopa.agent.decision.DecisionInput
import com.hopa.agent.decision.hybrid.HybridBudget
import com.hopa.agent.decision.hybrid.HybridFailureReason
import com.hopa.agent.decision.hybrid.HybridVlmDecisionPolicy
import com.hopa.agent.decision.hybrid.HybridVlmPort
import com.hopa.agent.decision.hybrid.VlmStepReply
import com.hopa.contracts.error.ErrorCodes
import com.hopa.contracts.model.ActionScorer
import com.hopa.contracts.turn.TurnContext
import com.hopa.contracts.wire.Action
import com.hopa.contracts.wire.Observation
import com.hopa.contracts.wire.ObservationNode
import com.hopa.contracts.wire.ScreenSize
import com.hopa.decision.anchor.AnchorApp
import com.hopa.decision.anchor.AnchorGraph
import com.hopa.decision.anchor.AnchorState
import com.hopa.decision.anchor.Condition
import com.hopa.decision.anchor.ParsedMission
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class AnchorWithHybridFallbackPolicyTest {

    private class FakeVlm(
        private val replies: ArrayDeque<VlmStepReply>,
    ) : HybridVlmPort {
        var calls = 0
        var released = 0

        override suspend fun decideStep(
            input: DecisionInput,
            topCandidates: List<String>,
            handoffNote: String,
        ): VlmStepReply {
            calls++
            return replies.removeFirst()
        }

        override fun release() {
            released++
        }
    }

    @Test
    fun no_path_triggers_hybrid_and_confident_mmbert_skips_lazy_vlm_load() = runBlocking {
        val vlm = FakeVlm(ArrayDeque())
        val scorer = ActionScorer { _, _, candidates ->
            FloatArray(candidates.size) { idx -> if (idx == 0) 8f else -4f }
        }
        val hybrid = HybridVlmDecisionPolicy(scorer = { scorer }, vlm = vlm)
        val policy = AnchorWithHybridFallbackPolicy(
            anchor = unknownAnchor(),
            hybrid = hybrid,
            hasRemoteFallback = { true },
        )

        val out = policy.decide(input(screen("btn1", "Continue"), step = 0))
        assertTrue(out.decision is Decision.Act)
        assertEquals("mmbert", out.policy)
        assertEquals(0, vlm.calls) // Lazy: mmBERT solved it without ever loading VLM.
        assertEquals(listOf("anchors+hybrid: anchor_no_path"), out.handoffs)
    }

    @Test
    fun vlm_failure_releases_weights_and_escalates_monotonically_to_remote() = runBlocking {
        val vlm = FakeVlm(
            ArrayDeque(
                listOf(
                    VlmStepReply.Failed(HybridFailureReason.NO_PROGRESS_LOOP, "stuck in week view"),
                ),
            ),
        )
        val flatScorer = ActionScorer { _, _, candidates -> FloatArray(candidates.size) { -10f } }
        val hybrid = HybridVlmDecisionPolicy(scorer = { flatScorer }, vlm = vlm)
        val policy = AnchorWithHybridFallbackPolicy(
            anchor = unknownAnchor(),
            hybrid = hybrid,
            hasRemoteFallback = { true },
        )

        val first = policy.decide(input(screen("b1", "Open"), step = 0))
        assertEquals(Decision.NoPath, first.decision) // Releases latch for Tier 3 remote.
        assertEquals(1, vlm.released)
        assertTrue(first.handoffs.contains("anchors+hybrid: anchor_no_path"))
        assertTrue(first.handoffs.contains("hybrid: no_progress_loop"))
        assertTrue(first.handoffs.any { it.startsWith("hybrid_summary: ") })

        // Monotone: next step skips Anchor and Hybrid completely, stays on remote.
        val second = policy.decide(input(screen("b2", "Other"), step = 1))
        assertEquals(Decision.NoPath, second.decision)
        assertEquals(1, vlm.calls)
    }

    @Test
    fun without_remote_fallback_hybrid_failure_stops_honestly_and_releases_vlm() = runBlocking {
        val vlm = FakeVlm(
            ArrayDeque(
                listOf(VlmStepReply.Failed(HybridFailureReason.NATIVE_ERROR, "model load failed")),
            ),
        )
        val hybrid = HybridVlmDecisionPolicy(scorer = { null }, vlm = vlm)
        val policy = AnchorWithHybridFallbackPolicy(
            anchor = unknownAnchor(),
            hybrid = hybrid,
            hasRemoteFallback = { false },
        )

        val out = policy.decide(input(screen("b1", "Save"), step = 0))
        val failed = out.decision as Decision.Failed
        assertEquals(ErrorCodes.BLOCKED, failed.error.code)
        assertEquals(1, vlm.released)
    }

    @Test
    fun false_done_on_mutating_goal_escalates_instead_of_claiming_success() = runBlocking {
        val vlm = FakeVlm(
            ArrayDeque(listOf(VlmStepReply.Done("Event created!"))),
        )
        val hybrid = HybridVlmDecisionPolicy(
            scorer = { null },
            vlm = vlm,
            budget = HybridBudget(),
        )
        val policy = AnchorWithHybridFallbackPolicy(
            anchor = unknownAnchor(),
            hybrid = hybrid,
            hasRemoteFallback = { true },
        )

        val out = policy.decide(input(screen("b1", "Save"), step = 0, goal = "Create a calendar event"))
        assertEquals(Decision.NoPath, out.decision)
        assertTrue(out.handoffs.any { it.contains(HybridFailureReason.PREMATURE_DONE.wire) })
        assertEquals(1, vlm.released)
    }

    @Test
    fun valid_vlm_done_releases_weights_and_completes_locally() = runBlocking {
        val vlm = FakeVlm(
            ArrayDeque(
                listOf(
                    VlmStepReply.Act(Action(kind = "ui.tap", ref = "b1")),
                    VlmStepReply.Done("Created event."),
                ),
            ),
        )
        val hybrid = HybridVlmDecisionPolicy(scorer = { null }, vlm = vlm)
        val policy = AnchorWithHybridFallbackPolicy(
            anchor = unknownAnchor(),
            hybrid = hybrid,
            hasRemoteFallback = { true },
        )

        val step1 = policy.decide(input(screen("b1", "Save"), step = 0, goal = "Create a calendar event"))
        assertTrue(step1.decision is Decision.Act)
        assertEquals(0, vlm.released)

        val step2 = policy.decide(input(screen("b2", "Saved"), step = 1, goal = "Create a calendar event"))
        val say = step2.decision as Decision.Say
        assertEquals("Created event.", say.answer)
        assertEquals(1, vlm.released)
    }

    @Test
    fun refused_anchor_error_never_escalates_to_hybrid_or_remote() = runBlocking {
        val vlm = FakeVlm(ArrayDeque())
        val hybrid = HybridVlmDecisionPolicy(scorer = { null }, vlm = vlm)
        val policy = AnchorWithHybridFallbackPolicy(
            anchor = unknownAnchor(),
            hybrid = hybrid,
            hasRemoteFallback = { true },
        )

        val refused = com.hopa.agent.decision.DecisionOutcome(
            decision = Decision.Failed(com.hopa.contracts.error.HopaError(ErrorCodes.REFUSED, "user denied")),
            policy = "anchors",
        )
        val out = policy.routeInitialAnchorOutcome(refused, lastFailureWire = "anchor_error", input = input(screen("b1", "Delete"), step = 0))
        val failed = out.decision as Decision.Failed
        assertEquals(ErrorCodes.REFUSED, failed.error.code)
        assertEquals(0, vlm.calls)
        assertEquals(0, vlm.released)
    }

    @Test
    fun ask_decision_from_anchor_stays_final() = runBlocking {
        val vlm = FakeVlm(ArrayDeque())
        val hybrid = HybridVlmDecisionPolicy(scorer = { null }, vlm = vlm)
        val policy = AnchorWithHybridFallbackPolicy(
            anchor = unknownAnchor(),
            hybrid = hybrid,
            hasRemoteFallback = { true },
        )

        val ask = com.hopa.agent.decision.DecisionOutcome(
            decision = Decision.Ask("Send this email?", listOf("Yes", "No"), needsApproval = true),
            policy = "anchors",
        )
        val out = policy.routeInitialAnchorOutcome(ask, lastFailureWire = "ask_model", input = input(screen("b1", "Send"), step = 0))
        assertTrue(out.decision is Decision.Ask)
        assertEquals(0, vlm.calls)
        assertEquals(0, vlm.released)
    }

    @Test
    fun turn_source_prefers_model_over_hybrid_for_escalated_turn() {
        assertEquals(
            com.hopa.agent.turn.TurnSource.MODEL,
            com.hopa.agent.turn.TurnRunner.sourceOf(
                graphInChain = true,
                sources = setOf("anchors", "hybrid", "model"),
            ),
        )
        assertEquals(
            com.hopa.agent.turn.TurnSource.HYBRID,
            com.hopa.agent.turn.TurnRunner.sourceOf(
                graphInChain = true,
                sources = setOf("anchors", "hybrid"),
            ),
        )
        assertEquals(
            com.hopa.agent.turn.TurnSource.HYBRID,
            com.hopa.agent.turn.TurnRunner.sourceOf(
                graphInChain = true,
                sources = setOf("anchors", "mmbert"),
            ),
        )
        assertEquals(
            com.hopa.agent.turn.TurnSource.HYBRID,
            com.hopa.agent.turn.TurnRunner.sourceOf(
                graphInChain = true,
                sources = setOf("anchors", "vlm"),
            ),
        )
    }

    @Test
    fun history_hook_and_ood_logit_floor_and_content_signature_work() = runBlocking {
        val seenHistories = mutableListOf<String>()
        val vlm = FakeVlm(ArrayDeque(listOf(VlmStepReply.Act(Action(kind = "ui.back")))))
        val hybrid = HybridVlmDecisionPolicy(
            scorer = { null },
            scoreWithHistory = { _, history, _, candidates ->
                seenHistories += history
                if (seenHistories.size == 1) {
                    // Valid strong logit: mmBERT acts and records history.
                    FloatArray(candidates.size) { idx -> if (idx == 0) 3.0f else -5.0f }
                } else {
                    // Strongly negative logits below OOD floor (-15.0): skip softmax, call VLM.
                    FloatArray(candidates.size) { idx -> if (idx == 0) -16.0f else -25.0f }
                }
            },
            minTopLogit = -15.0,
            vlm = vlm,
        )

        val s1 = screen("b1", "Open")
        val s2 = screen("b1", "Opened detail") // Same resource ref/id, different node text!
        val sig1 = hybrid.screenSignature(s1)
        val sig2 = hybrid.screenSignature(s2)
        assertTrue(sig1 != sig2, "screenSignature must detect node text changes")

        val out1 = hybrid.decide(input(s1, step = 0))
        assertTrue(out1.decision is Decision.Act)
        assertEquals(" | prior_actions: ", seenHistories[0])
        assertEquals(0, vlm.calls)

        val out2 = hybrid.decide(input(s2, step = 1))
        assertTrue(out2.decision is Decision.Act)
        assertTrue(
            seenHistories[1].startsWith(" | prior_actions: ") && seenHistories[1].contains("\"action_type\":\"click\""),
            "expected JSON prior action in history, got: ${seenHistories[1]}",
        )
        assertEquals(1, vlm.calls)
    }

    private fun unknownAnchor(): AnchorDecisionPolicy = AnchorDecisionPolicy(
        goal = "Create a calendar event",
        apps = listOf(
            AnchorApp(
                name = "testapp",
                packageName = "com.example.test",
                homeState = "home",
                missions = emptyList(),
                finishStates = setOf("home"),
                outcomes = emptyMap(),
                labelCues = emptyMap(),
                graph = AnchorGraph(
                    states = mapOf(
                        "home" to AnchorState(
                            id = "home",
                            label = "Home",
                            final = false,
                            priority = 1,
                            conditions = listOf(Condition(kind = "text", values = listOf("NEVER_MATCHES"))),
                            transitions = emptyList(),
                        ),
                    ),
                ),
                rules = emptyList(),
            ),
        ),
        mission = ParsedMission(status = "OK", kind = "test"),
    )

    private fun screen(id: String, text: String): Observation = Observation(
        id = "obs-$id",
        timestamp = 0,
        screenSize = ScreenSize(1080, 2400),
        app = "com.example.test",
        tree = ObservationNode(
            ref = "root",
            type = "FrameLayout",
            text = "",
            visible = true,
            children = listOf(
                ObservationNode(
                    ref = id,
                    type = "Button",
                    text = text,
                    clickable = true,
                    visible = true,
                    bounds = listOf(0, 0, 200, 100),
                ),
                ObservationNode(
                    ref = "other",
                    type = "Button",
                    text = "Cancel",
                    clickable = true,
                    visible = true,
                    bounds = listOf(0, 120, 200, 220),
                ),
            ),
        ),
    )

    private fun input(obs: Observation, step: Int, goal: String = "Open Settings"): DecisionInput = DecisionInput(
        context = TurnContext(goal = goal, platform = "android"),
        observation = obs,
        step = step,
    )
}
