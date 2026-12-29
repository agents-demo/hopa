package com.hopa.agent.decision.hybrid

import com.hopa.agent.decision.Decision
import com.hopa.agent.decision.DecisionInput
import com.hopa.contracts.error.ErrorCodes
import com.hopa.contracts.model.ActionScorer
import com.hopa.contracts.turn.TurnContext
import com.hopa.contracts.wire.Action
import com.hopa.contracts.wire.Observation
import com.hopa.contracts.wire.ObservationNode
import com.hopa.contracts.wire.ScreenSize
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class HybridChainDecisionPolicyTest {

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
    fun confident_mmbert_acts_in_chain_without_remote_or_vlm() = runBlocking {
        val vlm = FakeVlm(ArrayDeque())
        val scorer = ActionScorer { _, _, candidates ->
            FloatArray(candidates.size) { idx -> if (idx == 0) 8f else -4f }
        }
        val policy = HybridChainDecisionPolicy(
            hybrid = HybridVlmDecisionPolicy(scorer = { scorer }, vlm = vlm),
            hasRemoteFallback = { true },
        )

        val out = policy.decide(input(step = 0))
        assertTrue(out.decision is Decision.Act)
        assertEquals("mmbert", out.policy)
        assertEquals(0, vlm.calls)
        policy.close()
        assertEquals(1, vlm.released)
    }

    @Test
    fun vlm_step_reports_vlm_policy_name() = runBlocking {
        val vlm = FakeVlm(ArrayDeque(listOf(VlmStepReply.Act(Action(kind = "ui.tap", ref = "e1")))))
        val policy = HybridChainDecisionPolicy(
            hybrid = HybridVlmDecisionPolicy(scorer = { null }, vlm = vlm),
            hasRemoteFallback = { true },
        )

        val out = policy.decide(input(step = 0))
        assertTrue(out.decision is Decision.Act)
        assertEquals("vlm", out.policy)
        assertEquals(1, vlm.calls)
    }

    @Test
    fun escalation_releases_vlm_latches_and_hands_off_with_no_path() = runBlocking {
        val vlm = FakeVlm(
            ArrayDeque(
                listOf(
                    VlmStepReply.Failed(HybridFailureReason.NO_PROGRESS_LOOP, "stuck"),
                ),
            ),
        )
        val flatScorer = ActionScorer { _, _, candidates -> FloatArray(candidates.size) { -10f } }
        val policy = HybridChainDecisionPolicy(
            hybrid = HybridVlmDecisionPolicy(scorer = { flatScorer }, vlm = vlm),
            hasRemoteFallback = { true },
        )

        val first = policy.decide(input(step = 0))
        assertEquals(Decision.NoPath, first.decision)
        assertEquals(1, vlm.released)
        assertTrue(first.handoffs.contains("hybrid: no_progress_loop"))
        assertTrue(first.handoffs.any { it.startsWith("hybrid_summary: ") })

        // Monotone latch: subsequent steps skip Hybrid completely.
        val second = policy.decide(input(step = 1))
        assertEquals(Decision.NoPath, second.decision)
        assertEquals(1, vlm.calls)
        assertEquals(listOf("hybrid: no_progress_loop"), second.handoffs)
    }

    @Test
    fun escalation_without_remote_fails_honestly() = runBlocking {
        val vlm = FakeVlm(
            ArrayDeque(
                listOf(
                    VlmStepReply.Failed(HybridFailureReason.EXPLICIT_FAILURE, "cannot do"),
                ),
            ),
        )
        val flatScorer = ActionScorer { _, _, candidates -> FloatArray(candidates.size) { -10f } }
        val policy = HybridChainDecisionPolicy(
            hybrid = HybridVlmDecisionPolicy(scorer = { flatScorer }, vlm = vlm),
            hasRemoteFallback = { false },
        )

        val out = policy.decide(input(step = 0))
        assertTrue(out.decision is Decision.Failed)
        assertEquals(ErrorCodes.BLOCKED, (out.decision as Decision.Failed).error.code)
        assertEquals(1, vlm.released)
    }

    private fun input(step: Int): DecisionInput = DecisionInput(
        context = TurnContext(goal = "Add an expense in Pro Expense", platform = "android"),
        step = step,
        observation = Observation(
            id = "obs-$step",
            timestamp = 0,
            app = "com.arduia.expense",
            screenSize = ScreenSize(1080, 2400),
            tree = ObservationNode(
                ref = "root",
                type = "FrameLayout",
                text = "",
                visible = true,
                children = listOf(
                    ObservationNode(
                        ref = "e1",
                        type = "Button",
                        text = "Add",
                        clickable = true,
                        visible = true,
                        bounds = listOf(0, 0, 200, 100),
                    ),
                    ObservationNode(
                        ref = "e2",
                        type = "Button",
                        text = "Cancel",
                        clickable = true,
                        visible = true,
                        bounds = listOf(0, 120, 200, 220),
                    ),
                ),
            ),
        ),
    )
}
