package com.hopa.agent.loop

import com.hopa.agent.action.ActionExecutor
import com.hopa.agent.action.ApprovalPolicy
import com.hopa.agent.decision.Decision
import com.hopa.agent.decision.DecisionInput
import com.hopa.agent.decision.DecisionOutcome
import com.hopa.agent.decision.DecisionPolicy
import com.hopa.agent.decision.graph.ChainDecisionPolicy
import com.hopa.agent.decision.graph.SayDecisionPolicy
import com.hopa.agent.decision.model.ModelDecisionPolicy
import com.hopa.agent.decision.model.ModelStepPolicy
import com.hopa.catalog.testing.TestCatalog
import com.hopa.contracts.model.ModelPort
import com.hopa.contracts.model.ModelReply
import com.hopa.contracts.model.ModelRequest
import com.hopa.contracts.model.ModelUsage
import com.hopa.contracts.testing.FakeApproval
import com.hopa.contracts.testing.FakeClock
import com.hopa.contracts.testing.FakeDevice
import com.hopa.contracts.turn.TurnContext
import com.hopa.contracts.wire.Action
import com.hopa.runlog.record.RunRecordFactory
import com.hopa.runlog.store.InMemoryRunRecorder
import com.hopa.runlog.trail.DecisionPoint
import com.hopa.runlog.trail.InMemoryDecisionTrail
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** The loop notes every decision of a turn, including the ones that ran nothing. */
class AgentLoopTrailTest {

    @Test
    fun a_refused_web_step_leaves_a_proposal_a_guard_and_an_end() {
        val trail = InMemoryDecisionTrail()
        val loop = loop(Scripted(listOf(WEB_NAVIGATE, "Done.")), trail)

        runBlocking { loop.run("run-t", "trace-t", TurnContext("open ynet")) { false } }

        val entries = trail.of("run-t")
        assertEquals(
            listOf(DecisionPoint.PROPOSE, DecisionPoint.GUARD, DecisionPoint.END),
            entries.map { it.point },
        )
        assertEquals("no_web_surface", entries[1].reason)
        assertTrue(entries[1].alternatives.single().startsWith("web.navigate"))
        assertEquals("answered", entries[2].reason)
    }

    @Test
    fun the_same_step_three_times_is_stopped_and_explained() {
        val trail = InMemoryDecisionTrail()
        val loop = loop(Scripted(listOf(TAP)), trail)

        runBlocking { loop.run("run-r", "trace-r", TurnContext("tap it")) { false } }

        val last = trail.of("run-r").last()
        assertEquals(DecisionPoint.GUARD, last.point)
        assertEquals("repeated_action", last.reason)
        assertEquals("stop", last.chosen)
    }

    @Test
    fun a_chain_names_the_rungs_that_had_no_path() {
        val none = object : DecisionPolicy {
            override val name = "anchors"
            override suspend fun decide(input: DecisionInput) = DecisionOutcome(Decision.NoPath)
        }
        val chain = ChainDecisionPolicy(listOf(none, SayDecisionPolicy(answer = "Hi.")))

        val outcome = runBlocking {
            chain.decide(DecisionInput(context = TurnContext("hi"), observation = null, step = 0))
        }

        assertEquals(listOf("anchors"), outcome.passed)
    }

    @Test
    fun a_finishing_action_also_notes_the_end() {
        val trail = InMemoryDecisionTrail()
        val finisher = object : DecisionPolicy {
            override val name = "command"
            override suspend fun decide(input: DecisionInput) =
                DecisionOutcome(Decision.Act(Action(kind = "ui.back"), then = "Done."), policy = name)
        }
        val loop = loop(finisher, trail)

        runBlocking { loop.run("run-e", "trace-e", TurnContext("go back")) { false } }

        val entries = trail.of("run-e")
        assertEquals(listOf(DecisionPoint.PROPOSE, DecisionPoint.END), entries.map { it.point })
        assertEquals("answered", entries.last().reason)
        assertEquals("Done.", entries.last().why)
    }

    private fun loop(model: Scripted, trail: InMemoryDecisionTrail): AgentLoop =
        loop(ModelDecisionPolicy(steps = ModelStepPolicy(model), knowledge = { TestCatalog.value }), trail)

    private fun loop(policy: DecisionPolicy, trail: InMemoryDecisionTrail): AgentLoop {
        val recorder = InMemoryRunRecorder()
        val clock = FakeClock()
        val device = FakeDevice()
        return AgentLoop(
            policy = policy,
            device = device,
            executor = ActionExecutor(
                device = device,
                browser = null,
                system = null,
                sandbox = null,
                policy = { ApprovalPolicy() },
                approval = FakeApproval(),
                recorder = recorder,
                factory = RunRecordFactory(clock),
                clock = clock,
            ),
            recorder = recorder,
            clock = clock,
            knowledge = TestCatalog.value,
            webAvailable = false,
            trail = trail,
        )
    }

    private class Scripted(private val replies: List<String>) : ModelPort {
        private var calls = 0

        override suspend fun complete(request: ModelRequest): ModelReply {
            val text = replies.getOrElse(calls) { replies.last() }
            calls += 1
            return ModelReply(text = text, usage = ModelUsage())
        }
    }

    private companion object {
        const val WEB_NAVIGATE =
            """{"schemaVersion":"1","kind":"web.navigate","url":"https://ynet.co.il","timeoutMs":3000}"""
        const val TAP = """{"schemaVersion":"1","kind":"ui.tap","x":10,"y":10}"""
    }
}
