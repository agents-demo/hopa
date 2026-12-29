package com.hopa.agent.decision.hybrid

import com.hopa.agent.action.ActionExecutor
import com.hopa.agent.action.ApprovalPolicy
import com.hopa.agent.decision.Decision
import com.hopa.agent.decision.DecisionInput
import com.hopa.agent.decision.DecisionOutcome
import com.hopa.agent.decision.DecisionPolicy
import com.hopa.agent.decision.anchor.AnchorDecisionPolicy
import com.hopa.agent.decision.anchor.AnchorWithHybridFallbackPolicy
import com.hopa.agent.decision.graph.ChainDecisionPolicy
import com.hopa.agent.loop.AgentLoop
import com.hopa.agent.loop.LoopConfig
import com.hopa.catalog.data.ApprovalPolicyData
import com.hopa.catalog.store.CatalogSnapshot
import com.hopa.contracts.approval.ApprovalGateway
import com.hopa.contracts.approval.ApprovalRequest
import com.hopa.contracts.ports.Clock
import com.hopa.contracts.ports.DevicePort
import com.hopa.contracts.ports.InstalledApp
import com.hopa.contracts.turn.TurnContext
import com.hopa.contracts.wire.Action
import com.hopa.contracts.wire.Observation
import com.hopa.contracts.wire.ObservationNode
import com.hopa.contracts.wire.ScreenSize
import com.hopa.runlog.record.RunRecordFactory
import com.hopa.runlog.store.InMemoryRunRecorder
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Verifies guard precedence between [AgentLoop]'s repeat/cycle guards and
 * [HybridProgressTracker]'s Tier B escalation (review Finding #12):
 * Hybrid MUST escalate cleanly (releasing VLM weights and handing off to Tier 3)
 * BEFORE AgentLoop terminates the turn with `ErrorCodes.BLOCKED`.
 */
class HybridAgentLoopIntegrationTest {

    private class FakeClock : Clock {
        private var now = 1_000L
        override fun nowMillis(): Long = now
        override suspend fun sleep(millis: Long) {
            now += millis
        }
    }

    private class StaticOrOscillatingDevice(
        private val screenForTap: (Int) -> Observation,
    ) : DevicePort {
        private var taps = 0
        override suspend fun observe(): Observation = screenForTap(taps)
        override suspend fun tap(ref: String?, x: Int?, y: Int?) {
            taps++
        }
        override suspend fun type(text: String, ref: String?) = Unit
        override suspend fun swipe(fromX: Int, fromY: Int, toX: Int, toY: Int, velocity: Int) = Unit
        override suspend fun pressBack() = Unit
        override suspend fun pressHome() = Unit
        override suspend fun launch(packageName: String) = Unit
        override suspend fun stop(packageName: String) = Unit
        override suspend fun foreground(): String = "com.example.test"
        override suspend fun screenshot(): ByteArray? = null
        override suspend fun apps(): List<InstalledApp> = emptyList()
    }

    private class RecordingRemotePolicy : DecisionPolicy {
        override val name: String = "model"
        var calls = 0
        override suspend fun decide(input: DecisionInput): DecisionOutcome {
            calls++
            return DecisionOutcome(
                decision = Decision.Say("Remote handled escalated loop."),
                policy = name,
            )
        }
    }

    private class ScriptedVlm(private val actionForCall: (Int) -> Action) : HybridVlmPort {
        var calls = 0
        var releases = 0
        override suspend fun decideStep(
            input: DecisionInput,
            topCandidates: List<String>,
            handoffNote: String,
        ): VlmStepReply = VlmStepReply.Act(actionForCall(calls++))
        override fun release() {
            releases++
        }
    }

    @Test
    fun hybrid_noop_streak_escalates_before_agent_loop_repeat_guard_blocks() = runBlocking {
        val device = StaticOrOscillatingDevice { screen("S", "Stuck") }
        val vlm = ScriptedVlm { Action(kind = "ui.tap", ref = "b1") }
        val remote = RecordingRemotePolicy()
        val result = runLoop(device, vlm, remote, maxSteps = 8)

        assertNull(result.error, "Expected clean escalation to Tier 3, got error=${result.error}")
        assertEquals(1, remote.calls)
        assertEquals(1, vlm.releases)
        assertEquals("Remote handled escalated loop.", result.answer)
        assertTrue(
            result.handoffs.values.flatten().any { it.contains(HybridFailureReason.NO_PROGRESS_LOOP.wire) },
            "Expected NO_PROGRESS_LOOP handoff, got ${result.handoffs}",
        )
    }

    @Test
    fun hybrid_cycle_detector_escalates_before_agent_loop_two_step_cycle_guard() = runBlocking {
        val device = StaticOrOscillatingDevice { taps ->
            if (taps % 2 == 0) screen("A", "Tab A") else screen("B", "Tab B")
        }
        val vlm = ScriptedVlm { call ->
            if (call % 2 == 0) Action(kind = "ui.tap", ref = "toB") else Action(kind = "ui.tap", ref = "toA")
        }
        val remote = RecordingRemotePolicy()
        val result = runLoop(device, vlm, remote, maxSteps = 10)

        assertNull(result.error, "Expected clean cycle escalation to Tier 3, got error=${result.error}")
        assertEquals(1, remote.calls)
        assertEquals(1, vlm.releases)
        assertTrue(
            result.handoffs.values.flatten().any { it.contains(HybridFailureReason.CYCLE_DETECTED.wire) },
            "Expected CYCLE_DETECTED handoff, got ${result.handoffs}",
        )
    }

    private suspend fun runLoop(
        device: DevicePort,
        vlm: HybridVlmPort,
        remote: DecisionPolicy,
        maxSteps: Int,
    ): com.hopa.contracts.turn.TurnResult {
        val clock = FakeClock()
        val recorder = InMemoryRunRecorder()
        val executor = ActionExecutor(
            device = device,
            browser = null,
            system = null,
            sandbox = null,
            policy = { ApprovalPolicy(autonomous = true) },
            approval = object : ApprovalGateway {
                override suspend fun approve(request: ApprovalRequest): Boolean = false
            },
            recorder = recorder,
            factory = RunRecordFactory(clock),
            clock = clock,
        )
        val hybrid = HybridVlmDecisionPolicy(
            scorer = { null },
            vlm = vlm,
            budget = HybridBudget(), // Defaults must beat AgentLoop guards!
        )
        val ladder = AnchorWithHybridFallbackPolicy(
            anchor = AnchorDecisionPolicy(goal = "Do thing", apps = emptyList()),
            hybrid = hybrid,
            hasRemoteFallback = { true },
        )
        val loop = AgentLoop(
            policy = ChainDecisionPolicy(listOf(ladder, remote)),
            device = device,
            executor = executor,
            recorder = recorder,
            clock = clock,
            config = LoopConfig(maxSteps = maxSteps, settleMillis = 0),
            knowledge = CatalogSnapshot("test", emptyList(), emptyList(), ApprovalPolicyData, emptyList()),
        )
        return loop.run("run-1", "trace-1", TurnContext(goal = "Do thing", platform = "android"))
    }

    private fun screen(tag: String, label: String): Observation = Observation(
        id = "obs-$tag",
        timestamp = 0,
        screenSize = ScreenSize(1080, 2400),
        app = "com.example.test",
        tree = ObservationNode(
            ref = "root",
            type = "FrameLayout",
            visible = true,
            children = listOf(
                ObservationNode(ref = "b1", type = "Button", text = label, clickable = true, visible = true, bounds = listOf(0, 0, 200, 100)),
                ObservationNode(ref = "toB", type = "Button", text = "Go B", clickable = true, visible = true, bounds = listOf(0, 120, 200, 220)),
                ObservationNode(ref = "toA", type = "Button", text = "Go A", clickable = true, visible = true, bounds = listOf(0, 240, 200, 340)),
            ),
        ),
    )
}
