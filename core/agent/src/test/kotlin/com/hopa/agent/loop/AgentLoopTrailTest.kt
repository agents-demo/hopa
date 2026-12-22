package com.hopa.agent.loop

import com.hopa.agent.action.ActionExecutor
import com.hopa.agent.action.ApprovalPolicy
import com.hopa.agent.decision.Decision
import com.hopa.agent.decision.DecisionInput
import com.hopa.agent.decision.DecisionOutcome
import com.hopa.agent.decision.DecisionPolicy
import com.hopa.agent.decision.DecisionRuntime
import com.hopa.agent.decision.graph.ChainDecisionPolicy
import com.hopa.agent.decision.graph.SayDecisionPolicy
import com.hopa.agent.decision.model.ModelDecisionPolicy
import com.hopa.agent.decision.model.ModelStepPolicy
import com.hopa.catalog.testing.TestCatalog
import com.hopa.contracts.error.ErrorCodes
import com.hopa.contracts.model.ModelPort
import com.hopa.contracts.model.ModelReply
import com.hopa.contracts.model.ModelRequest
import com.hopa.contracts.model.ModelUsage
import com.hopa.contracts.testing.FakeApproval
import com.hopa.contracts.testing.FakeClock
import com.hopa.contracts.testing.FakeDevice
import com.hopa.contracts.turn.TurnContext
import com.hopa.contracts.wire.Action
import com.hopa.contracts.wire.Observation
import com.hopa.contracts.wire.ObservationNode
import com.hopa.contracts.wire.ScreenSize
import com.hopa.decision.ActionClass
import com.hopa.decision.ConformanceStatus
import com.hopa.decision.DecisionContext
import com.hopa.decision.DecisionCoordinator
import com.hopa.decision.DecisionLayer
import com.hopa.decision.DecisionMode
import com.hopa.decision.DecisionRegistry
import com.hopa.decision.LatencyClass
import com.hopa.decision.LayerDecision
import com.hopa.decision.LayerMetadata
import com.hopa.decision.LayerStatus
import com.hopa.decision.Verb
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
    fun an_alternating_two_step_loop_is_stopped_and_explained() {
        val trail = InMemoryDecisionTrail()
        val loop = loop(
            Scripted(listOf(TAP, TAP_B, TAP, TAP_B, TAP, TAP_B, TAP, TAP_B)),
            trail,
        )

        runBlocking { loop.run("run-c", "trace-c", TurnContext("tap it")) { false } }

        val last = trail.of("run-c").last()
        assertEquals(DecisionPoint.GUARD, last.point)
        assertEquals("repeated_action_cycle", last.reason)
        assertEquals("stop", last.chosen)
    }

    @Test
    fun reopening_the_same_row_after_back_is_skipped_with_other_rows() {
        val trail = InMemoryDecisionTrail()
        val device = FakeDevice(
            observation = Observation(
                id = "obs-list",
                timestamp = 1,
                screenSize = ScreenSize(1080, 2400),
                tree = ObservationNode(
                    type = "root",
                    children = listOf(
                        ObservationNode(
                            ref = "e1",
                            text = "tough_frog_2023_08_05.txt",
                            type = "LinearLayout",
                            clickable = true,
                        ),
                        ObservationNode(
                            ref = "e2",
                            text = "proud_cat_edited.txt",
                            type = "LinearLayout",
                            clickable = true,
                        ),
                    ),
                ),
            ),
        )
        val loop = loop(
            Scripted(listOf(TAP_E1, BACK, TAP_E1, BACK, TAP_E1, "Done.")),
            trail,
            device = device,
        )

        val result = runBlocking {
            loop.run("run-back-cycle", "trace-back-cycle", TurnContext("merge notes")) { false }
        }

        assertEquals("Done.", result.answer)
        assertEquals(listOf("e1", "e1", "e2"), device.tappedRefs)
        val guard = trail.of("run-back-cycle").first { it.reason == "reopened_row_replaced" }
        assertEquals("rewrite", guard.chosen)
        assertTrue(guard.alternatives.any { it.contains("reopened after back") })
        assertTrue(guard.alternatives.any { it.contains("proud_cat_edited.txt") })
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

    @Test
    fun an_allowed_payment_notes_who_allowed_it() {
        val trail = InMemoryDecisionTrail()
        val loop = loop(Scripted(listOf(PAY, "Done.")), trail, approval = FakeApproval(allow = true))

        runBlocking { loop.run("run-a", "trace-a", TurnContext("pay the order")) { false } }

        val approval = trail.of("run-a").single { it.point == DecisionPoint.APPROVAL }
        assertEquals("person", approval.by)
        assertEquals("allow", approval.chosen)
        assertEquals("approved", approval.reason)
        assertEquals(
            "This payment step needed approval and you, on the pc allowed it.",
            approval.why,
        )
    }

    @Test
    fun a_declined_payment_notes_why_the_turn_stopped() {
        val trail = InMemoryDecisionTrail()
        val loop = loop(Scripted(listOf(PAY, "Done.")), trail, approval = FakeApproval(allow = false))

        runBlocking { loop.run("run-d", "trace-d", TurnContext("pay the order")) { false } }

        val entries = trail.of("run-d")
        assertEquals(listOf(DecisionPoint.PROPOSE, DecisionPoint.APPROVAL), entries.map { it.point })
        val approval = entries.last()
        assertEquals("refuse", approval.chosen)
        assertEquals("declined", approval.reason)
        assertTrue(approval.why.endsWith("so the turn stopped."), approval.why)
    }

    @Test
    fun a_parser_rewrite_keeps_the_original_action_as_the_alternative() {
        val trail = InMemoryDecisionTrail()
        val loop = loop(Scripted(listOf(NAVIGATE, "Done.")), trail)

        runBlocking {
            loop.run("run-p", "trace-p", TurnContext("navigate to Dizengoff 100, Tel Aviv")) { false }
        }

        val rewrite = trail.of("run-p").single { it.point == DecisionPoint.REWRITE }
        assertEquals("code:model", rewrite.by)
        assertEquals("action_rewritten", rewrite.reason)
        assertEquals("The proposed step was adjusted to fit the goal.", rewrite.why)
        assertTrue(
            rewrite.chosen.startsWith("system.openLink https://www.google.com/maps/dir/"),
            rewrite.chosen,
        )
        assertTrue(
            rewrite.alternatives.single().startsWith("system.openLink google.navigation:"),
            rewrite.alternatives.single(),
        )
        assertTrue(rewrite.alternatives.single().endsWith(": replaced"), rewrite.alternatives.single())
    }

    @Test
    fun a_loop_rewrite_names_the_rule_that_changed_the_step() {
        val trail = InMemoryDecisionTrail()
        val navigation = object : DecisionPolicy {
            override val name = "command"
            override suspend fun decide(input: DecisionInput) = DecisionOutcome(
                Decision.Act(
                    Action(
                        kind = "system.openLink",
                        url = "google.navigation:q=Dizengoff+100",
                    ),
                ),
                policy = name,
            )
        }
        val loop = loop(navigation, trail, config = LoopConfig(maxSteps = 1))

        runBlocking {
            loop.run("run-l", "trace-l", TurnContext("navigate to Dizengoff 100")) { false }
        }

        val rewrite = trail.of("run-l").single { it.point == DecisionPoint.REWRITE }
        assertEquals("code:MapsLink", rewrite.by)
        assertEquals("action_rewritten", rewrite.reason)
        assertEquals("A maps link opens the place directly instead of searching.", rewrite.why)
        assertTrue(rewrite.chosen.contains("https://www.google.com/maps/dir/"), rewrite.chosen)
        assertEquals(
            listOf("system.openLink google.navigation:q=Dizengoff+100: replaced"),
            rewrite.alternatives,
        )
    }

    @Test
    fun an_applied_layer_notes_its_vote_and_the_others() {
        val trail = InMemoryDecisionTrail()
        val decisions = DecisionRuntime(
            coordinator = DecisionCoordinator(
                DecisionRegistry(
                    listOf(
                        layer("waiter", LayerStatus.DEFAULT, Verb.WAIT, "not_yet_settled"),
                        layer("ally", LayerStatus.SHADOW, Verb.ACT, "looks_ready"),
                    ),
                ),
            ),
            mode = { DecisionMode.Automatic },
            shadow = { true },
            applies = { true },
        )
        val loop = loop(Scripted(listOf(TAP, "Done.")), trail, decisions = decisions)

        runBlocking { loop.run("run-w", "trace-w", TurnContext("tap it")) { false } }

        val entry = trail.of("run-w").single { it.point == DecisionPoint.LAYER }
        assertEquals("waiter", entry.by)
        assertEquals("wait", entry.chosen)
        assertEquals("not_yet_settled", entry.reason)
        assertEquals("test says WAIT", entry.why)
        assertEquals(listOf("ally: act (looks_ready)"), entry.alternatives)
    }

    @Test
    fun a_trial_layer_that_disagrees_is_noted_but_does_not_decide() {
        val trail = InMemoryDecisionTrail()
        val decisions = DecisionRuntime(
            coordinator = DecisionCoordinator(
                DecisionRegistry(listOf(layer("asking", LayerStatus.DEFAULT, Verb.ASK, "always_ask"))),
            ),
            mode = { DecisionMode.Automatic },
            shadow = { false },
            applies = { false },
        )
        val loop = loop(Scripted(listOf(TAP, "Done.")), trail, decisions = decisions)

        val result = runBlocking { loop.run("run-t", "trace-t", TurnContext("tap it")) { false } }

        val entry = trail.of("run-t").single { it.point == DecisionPoint.LAYER }
        assertEquals("decision layers", entry.by)
        assertEquals("proceed", entry.chosen)
        assertEquals("layer_disagreed_not_applied", entry.reason)
        assertEquals(listOf("asking: ask (always_ask)"), entry.alternatives)
        assertEquals(1, result.records.size)
    }

    @Test
    fun a_turn_over_its_token_budget_notes_where_it_stopped() {
        val trail = InMemoryDecisionTrail()
        val loop = loop(
            Scripted(listOf(TAP, "Done."), usage = ModelUsage(totalTokens = 5)),
            trail,
            maxTokensPerTurn = 1,
        )

        val result = runBlocking {
            loop.run("run-b", "trace-b", TurnContext("tap it")) { false }
        }

        val guard = trail.of("run-b").single()
        assertEquals(DecisionPoint.GUARD, guard.point)
        assertEquals("stop", guard.chosen)
        assertEquals("token_budget", guard.reason)
        assertEquals("This turn spent more than its 1-token budget.", guard.why)
        assertEquals(ErrorCodes.BUDGET, result.error?.code)
    }

    private fun layer(id: String, status: LayerStatus, verb: Verb, reason: String): DecisionLayer =
        object : DecisionLayer {
            override val metadata = LayerMetadata(
                id = id,
                version = "1.0.0",
                latency = LatencyClass.MICRO,
                decidesUpTo = ActionClass.CHANGE,
                status = status,
                conformance = ConformanceStatus.PASSED,
                author = "test",
                summary = "a layer that says $verb",
            )

            override suspend fun decide(context: DecisionContext): LayerDecision =
                LayerDecision(verb, reason, 0.9, "test says $verb")
        }

    private fun loop(
        model: Scripted,
        trail: InMemoryDecisionTrail,
        approval: FakeApproval = FakeApproval(),
        decisions: DecisionRuntime? = null,
        maxTokensPerTurn: Int = 0,
        device: FakeDevice = FakeDevice(),
    ): AgentLoop = loop(
        ModelDecisionPolicy(steps = ModelStepPolicy(model), knowledge = { TestCatalog.value }),
        trail,
        approval,
        decisions,
        maxTokensPerTurn,
        device = device,
    )

    private fun loop(
        policy: DecisionPolicy,
        trail: InMemoryDecisionTrail,
        approval: FakeApproval = FakeApproval(),
        decisions: DecisionRuntime? = null,
        maxTokensPerTurn: Int = 0,
        config: LoopConfig = LoopConfig(),
        device: FakeDevice = FakeDevice(),
    ): AgentLoop {
        val recorder = InMemoryRunRecorder()
        val clock = FakeClock()
        return AgentLoop(
            policy = policy,
            device = device,
            executor = ActionExecutor(
                device = device,
                browser = null,
                system = null,
                sandbox = null,
                policy = { ApprovalPolicy() },
                approval = approval,
                recorder = recorder,
                factory = RunRecordFactory(clock),
                clock = clock,
            ),
            recorder = recorder,
            clock = clock,
            knowledge = TestCatalog.value,
            webAvailable = false,
            decisions = decisions,
            maxTokensPerTurn = maxTokensPerTurn,
            trail = trail,
            config = config,
        )
    }

    private class Scripted(
        private val replies: List<String>,
        private val usage: ModelUsage = ModelUsage(),
    ) : ModelPort {
        private var calls = 0

        override suspend fun complete(request: ModelRequest): ModelReply {
            val text = replies.getOrElse(calls) { replies.last() }
            calls += 1
            return ModelReply(text = text, usage = usage)
        }
    }

    private companion object {
        const val WEB_NAVIGATE =
            """{"schemaVersion":"1","kind":"web.navigate","url":"https://ynet.co.il","timeoutMs":3000}"""
        const val TAP = """{"schemaVersion":"1","kind":"ui.tap","x":10,"y":10}"""
        const val TAP_B = """{"schemaVersion":"1","kind":"ui.tap","x":20,"y":20}"""
        const val TAP_E1 = """{"schemaVersion":"1","kind":"ui.tap","ref":"e1","timeoutMs":3000}"""
        const val BACK = """{"schemaVersion":"1","kind":"ui.back","timeoutMs":3000}"""
        const val PAY = """{"schemaVersion":"1","kind":"payment.checkout","ref":"e9","timeoutMs":3000}"""
        const val NAVIGATE =
            """{"schemaVersion":"1","kind":"system.openLink","url":"google.navigation:q=Dizengoff+100"}"""
    }
}
