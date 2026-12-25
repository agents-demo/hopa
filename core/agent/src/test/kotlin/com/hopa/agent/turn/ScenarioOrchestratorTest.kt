package com.hopa.agent.turn

import com.hopa.agent.action.ActionExecutor
import com.hopa.agent.action.ApprovalPolicy
import com.hopa.agent.decision.anchor.AnchorApprovalStore
import com.hopa.agent.plan.MissionPlan
import com.hopa.agent.plan.MissionPlanStep
import com.hopa.agent.plan.PlannedStep
import com.hopa.agent.plan.StepPlanner
import com.hopa.catalog.data.ApprovalPolicyData
import com.hopa.catalog.store.CatalogSnapshot
import com.hopa.contracts.approval.ApprovalGateway
import com.hopa.contracts.approval.ApprovalRequest
import com.hopa.contracts.error.ErrorCodes
import com.hopa.contracts.model.ModelUsage
import com.hopa.contracts.ports.Clock
import com.hopa.contracts.ports.DevicePort
import com.hopa.contracts.ports.InstalledApp
import com.hopa.contracts.turn.TurnResult
import com.hopa.contracts.wire.Observation
import com.hopa.contracts.wire.ObservationNode
import com.hopa.contracts.wire.ScreenSize
import com.hopa.decision.anchor.AnchorApp
import com.hopa.decision.anchor.AnchorCatalog
import com.hopa.decision.anchor.AnchorGraph
import com.hopa.decision.anchor.AnchorRule
import com.hopa.decision.anchor.AnchorState
import com.hopa.decision.anchor.AnchorTransition
import com.hopa.decision.anchor.Condition
import com.hopa.decision.anchor.MissionSpec
import com.hopa.decision.anchor.Selector
import com.hopa.decision.anchor.ValueSpec
import com.hopa.runlog.record.RunRecordFactory
import com.hopa.runlog.store.InMemoryRunRecorder
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.LocalDate

/**
 * The scenario orchestrator (ADR-0037, revised): anchor missions chained by
 * `<result:<app>.<slot>>` placeholders, apps without an anchor running in the
 * general loop, the planner interleaving plan and execute, and a suspended
 * question resuming with the person's answer.
 */
class ScenarioOrchestratorTest {
    private companion object {
        const val TEST = "com.hopa.test"
        const val TEST2 = "com.hopa.test2"
    }

    private class FakeClock : Clock {
        private var now = 1_000L
        override fun nowMillis(): Long = now
        override suspend fun sleep(millis: Long) {
            now += millis
        }
    }

    private object AlwaysApprove : ApprovalGateway {
        override suspend fun approve(request: ApprovalRequest): Boolean = true
    }

    private class RecordingDeny : ApprovalGateway {
        val requests = mutableListOf<ApprovalRequest>()

        override suspend fun approve(request: ApprovalRequest): Boolean {
            requests += request
            return false
        }
    }

    private class RecordingApprove : ApprovalGateway {
        val requests = mutableListOf<ApprovalRequest>()

        override suspend fun approve(request: ApprovalRequest): Boolean {
            requests += request
            return true
        }
    }

    private class ScriptedDevice(private val screens: List<Observation>) : DevicePort {
        private var index = 0
        val launches = mutableListOf<String>()
        val taps = mutableListOf<String>()

        override suspend fun observe(): Observation = screens[index.coerceAtMost(screens.lastIndex)]

        override suspend fun tap(ref: String?, x: Int?, y: Int?) {
            taps += ref.orEmpty()
            val screen = index
            when {
                ref == "b1" && screen == 1 -> index = 2
                ref == "b2" && screen == 2 -> index = 3
                ref == "c1" && screen == 4 -> index = 5
                ref == "c2" && screen == 5 -> index = 6
            }
        }

        override suspend fun type(text: String, ref: String?) = Unit
        override suspend fun swipe(fromX: Int, fromY: Int, toX: Int, toY: Int, velocity: Int) = Unit
        override suspend fun pressBack() = Unit
        override suspend fun pressHome() = Unit

        override suspend fun launch(packageName: String) {
            launches += packageName
            when (packageName) {
                TEST -> index = 1
                TEST2 -> index = 4
            }
        }

        override suspend fun stop(packageName: String) = Unit
        override suspend fun foreground(): String = screens[index.coerceAtMost(screens.lastIndex)].app
        override suspend fun screenshot(): ByteArray? = null
        override suspend fun apps(): List<InstalledApp> = emptyList()
    }

    private fun screen(app: String, vararg nodes: ObservationNode) = Observation(
        id = "obs",
        timestamp = 0,
        screenSize = ScreenSize(1080, 2400),
        app = app,
        tree = ObservationNode(ref = "root", type = "root", children = nodes.toList()),
    )

    private fun button(ref: String, text: String) =
        ObservationNode(ref = ref, type = "Button", text = text, clickable = true)

    private fun miniApp(id: String, packageName: String, eta: Boolean) = AnchorApp(
        id = id,
        name = id,
        packageName = packageName,
        homeState = "start",
        missions = listOf(
            MissionSpec(
                kind = "value",
                pattern = Regex("^value (?<value>.+)$", RegexOption.IGNORE_CASE),
                groups = listOf("value"),
                uniqueWords = emptyList(),
                fields = mapOf("value" to "text"),
            ),
        ),
        finishStates = setOf("final"),
        outcomes = emptyMap(),
        labelCues = emptyMap(),
        graph = AnchorGraph(
            mapOf(
                "start" to AnchorState(
                    id = "start",
                    label = "start",
                    final = false,
                    priority = 10,
                    conditions = listOf(Condition(kind = "text", values = listOf("START"))),
                    transitions = listOf(
                        AnchorTransition(
                            to = "mid",
                            op = "click",
                            target = "GO",
                            find = Selector(by = "text", value = "GO"),
                            text = null,
                            key = null,
                            approval = false,
                        ),
                    ),
                ),
                "mid" to AnchorState(
                    id = "mid",
                    label = "mid",
                    final = false,
                    priority = 20,
                    conditions = listOf(Condition(kind = "text", values = listOf("MID"))),
                    transitions = listOf(
                        AnchorTransition(
                            to = "final",
                            op = "click",
                            target = "DONE",
                            find = Selector(by = "text", value = "DONE"),
                            text = null,
                            key = null,
                            approval = false,
                        ),
                    ),
                ),
                "final" to AnchorState(
                    id = "final",
                    label = "final",
                    final = true,
                    priority = 30,
                    conditions = listOf(Condition(kind = "text", values = listOf("FINAL"))),
                    transitions = emptyList(),
                ),
            ),
        ),
        rules = listOf(
            AnchorRule(
                id = "r1",
                decision = "mid",
                intentKind = "task_word",
                intentValues = listOf("value"),
                progressKind = "last_call",
                progressValue = "start",
                probability = 0.9,
                description = "start -> mid",
            ),
            AnchorRule(
                id = "r2",
                decision = "final",
                intentKind = "task_word",
                intentValues = listOf("value"),
                progressKind = "last_call",
                progressValue = "mid",
                probability = 0.9,
                description = "mid -> final",
            ),
        ),
        collectValue = if (eta) {
            ValueSpec(
                states = setOf("final"),
                fields = mapOf("eta" to listOf(Selector(by = "text", value = "ETA:", match = "prefix"))),
            )
        } else {
            null
        },
    )

    private fun chainDevice(eta: String = "ETA: 42 min"): ScriptedDevice = ScriptedDevice(
        listOf(
            screen("com.android.launcher", button("b1", "GO"), ObservationNode(text = "START")),
            screen(TEST, button("b1", "GO"), ObservationNode(text = "START")),
            screen(TEST, button("b2", "DONE"), ObservationNode(text = "MID")),
            screen(TEST, ObservationNode(text = "FINAL"), ObservationNode(text = eta)),
            screen(TEST2, button("c1", "GO"), ObservationNode(text = "START")),
            screen(TEST2, button("c2", "DONE"), ObservationNode(text = "MID")),
            screen(TEST2, ObservationNode(text = "FINAL")),
        ),
    )

    private class Harness<D : DevicePort>(
        val device: D,
        val anchors: List<AnchorApp>,
        val asker: suspend (String, List<String>) -> String? = { _, _ -> null },
        val modelReplies: MutableMap<String, String> = mutableMapOf(),
        val approval: ApprovalGateway = AlwaysApprove,
    ) {
        val recorder = InMemoryRunRecorder()
        val clock = FakeClock()
        val approvals = AnchorApprovalStore()
        val knowledge = CatalogSnapshot(
            version = "test",
            catalog = emptyList(),
            sites = emptyList(),
            approval = ApprovalPolicyData,
            promptRules = emptyList(),
        )
        val executor = ActionExecutor(
            device = device,
            browser = null,
            system = null,
            sandbox = null,
            policy = { ApprovalPolicy() },
            approval = approval,
            recorder = recorder,
            factory = RunRecordFactory(clock),
            clock = clock,
        )
        val modelGoals = mutableListOf<String>()
        var modelStepUsage = ModelUsage()

        fun orchestrator(
            ask: suspend (String, List<String>) -> String? = asker,
            planner: StepPlanner? = null,
        ): ScenarioOrchestrator = ScenarioOrchestrator(
            anchors = anchors,
            executorFor = { executor },
            recorder = recorder,
            clock = clock,
            knowledge = { knowledge },
            now = LocalDate.of(2026, 12, 8),
            ask = ask,
            approvals = approvals,
            planner = planner,
            modelStep = ModelStepRunner { _, goal, _, _ ->
                modelGoals += goal
                val reply = modelReplies[goal] ?: "the general loop ran \"$goal\""
                TurnResult(answer = reply, usage = modelStepUsage)
            },
        )

        fun request(goal: String = "goal"): TurnRequest = TurnRequest(
            goal = goal,
            device = device,
            runId = "run-1",
            traceId = "trace-1",
            installedApps = emptyList(),
            platform = "android",
            surfaceName = "accessibility",
        )
    }

    @Test
    fun `a scenario chains two apps and hands the collected ETA to the next step`() = runBlocking {
        val anchors = listOf(miniApp("test", TEST, eta = true), miniApp("test2", TEST2, eta = false))
        val harness = Harness(chainDevice(), anchors)
        val plan = MissionPlan(
            goal = "value 42, then report it again",
            steps = listOf(
                MissionPlanStep(app = "test", kind = "value", mission = "value 42"),
                MissionPlanStep(
                    app = "test2",
                    kind = "value",
                    mission = "value <result:test.eta>",
                    needs = listOf("test.eta"),
                ),
            ),
        )

        val outcome = harness.orchestrator().run(harness.request(), plan)

        assertNull(outcome.error)
        assertEquals(listOf(TEST, TEST2), harness.device.launches)
        assertEquals(listOf("b1", "b2", "c1", "c2"), harness.device.taps)
        assertEquals(2, outcome.steps.size)
        assertEquals("SUCCESS", outcome.steps[0].status)
        assertEquals("SUCCESS", outcome.steps[1].status)
        assertEquals("ETA: 42 min", outcome.collected["eta"])
        assertTrue(outcome.answer.contains("ETA: 42 min"), outcome.answer)
    }

    @Test
    fun `a collected time range is made typable for the next mission`() = runBlocking {
        val anchors = listOf(miniApp("test", TEST, eta = true), miniApp("test2", TEST2, eta = false))
        val harness = Harness(chainDevice("ETA: 7:14 AM \u2013 8:20 AM"), anchors)
        val plan = MissionPlan(
            goal = "value 42, then report it again",
            steps = listOf(
                MissionPlanStep(app = "test", kind = "value", mission = "value 42"),
                MissionPlanStep(
                    app = "test2",
                    kind = "value",
                    mission = "value <result:test.eta>",
                    needs = listOf("test.eta"),
                ),
            ),
        )

        val outcome = harness.orchestrator().run(harness.request(), plan)

        assertNull(outcome.error)
        assertEquals("SUCCESS", outcome.steps[1].status)
        assertEquals("ETA: 7:14 AM \u2013 8:20 AM", outcome.collected["eta"])
    }

    @Test
    fun `a step whose required value never arrived stops the scenario`() = runBlocking {
        val anchors = listOf(miniApp("test", TEST, eta = false), miniApp("test2", TEST2, eta = false))
        val harness = Harness(chainDevice(), anchors)
        val plan = MissionPlan(
            goal = "value 42, then use an ETA that never came",
            steps = listOf(
                MissionPlanStep(app = "test", kind = "value", mission = "value 42"),
                MissionPlanStep(
                    app = "test2",
                    kind = "value",
                    mission = "value <result:test.eta>",
                    needs = listOf("test.eta"),
                ),
            ),
        )

        val outcome = harness.orchestrator().run(harness.request(), plan)

        assertNotNull(outcome.error)
        assertEquals(2, outcome.steps.size)
        assertEquals("SUCCESS", outcome.steps[0].status)
        assertTrue(outcome.steps[1].answer.contains("never arrived"), outcome.steps[1].answer)
        // The second app was never launched: nothing happened on its behalf.
        assertEquals(listOf(TEST), harness.device.launches)
        assertEquals(listOf("b1", "b2"), harness.device.taps)
        assertTrue(outcome.answer.contains("nothing was done"), outcome.answer)
    }

    @Test
    fun `an unparseable filled mission stops before any tap`() = runBlocking {
        val anchors = listOf(miniApp("test", TEST, eta = true))
        val harness = Harness(chainDevice(), anchors)
        val plan = MissionPlan(
            goal = "a mission the app has no pattern for",
            steps = listOf(
                MissionPlanStep(app = "test", kind = "value", mission = "fly to the moon on %monday"),
            ),
        )

        val outcome = harness.orchestrator().run(harness.request(), plan)

        assertNotNull(outcome.error)
        assertTrue(harness.device.taps.isEmpty())
        assertTrue(harness.device.launches.isEmpty())
    }

    @Test
    fun `an app without an anchor runs completely in the general loop and the chain continues`() = runBlocking {
        val anchors = listOf(miniApp("test", TEST, eta = true))
        val harness = Harness(chainDevice(), anchors)
        harness.modelReplies["book a table at Noma for two"] = "Table booked."
        val plan = MissionPlan(
            goal = "value 42, then book a table",
            steps = listOf(
                MissionPlanStep(app = "test", kind = "value", mission = "value 42"),
                MissionPlanStep(app = "opentable", kind = "mission", mission = "book a table at Noma for two"),
            ),
        )

        val outcome = harness.orchestrator().run(harness.request(), plan)

        assertNull(outcome.error)
        assertEquals(2, outcome.steps.size)
        assertEquals("SUCCESS", outcome.steps[0].status)
        // The non-anchor step ran in the general loop with the filled mission
        // as its goal, and the scenario finished afterwards.
        assertEquals(listOf("book a table at Noma for two"), harness.modelGoals)
        assertEquals("SUCCESS", outcome.steps[1].status)
        assertTrue(outcome.answer.contains("Table booked."), outcome.answer)
    }

    @Test
    fun `the planner interleaves with the anchors and its results flow back`() = runBlocking {
        val anchors = listOf(miniApp("test", TEST, eta = true))
        val harness = Harness(chainDevice(), anchors)
        val seen = mutableListOf<String>()
        val planner = StepPlanner { _, results, collected ->
            when (results.size) {
                0 -> com.hopa.agent.plan.PlanDecision(PlannedStep.Anchor(app = "test", mission = "value 42"))
                else -> {
                    seen += collected["eta"].orEmpty()
                    com.hopa.agent.plan.PlanDecision(
                        PlannedStep.Done("the ETA was ${collected["eta"].orEmpty()}"),
                    )
                }
            }
        }

        val outcome = harness.orchestrator(planner = planner).run(
            harness.request(),
            MissionPlan(goal = "value 42 and report the ETA", steps = emptyList()),
        )

        assertNull(outcome.error)
        assertEquals(1, outcome.steps.size)
        assertEquals("SUCCESS", outcome.steps[0].status)
        // The planner saw the anchor's collected value and wrote the final
        // answer from it: the agent loop waited for the anchor result.
        assertEquals(listOf("ETA: 42 min"), seen)
        assertTrue(outcome.answer.contains("the ETA was ETA: 42 min"), outcome.answer)
    }

    @Test
    fun `the planner may run the same mission twice when the goal asks for it`() = runBlocking {
        val anchors = listOf(miniApp("test", TEST, eta = false))
        val harness = Harness(chainDevice(), anchors)
        var calls = 0
        val planner = StepPlanner { _, results, _ ->
            calls++
            if (results.size < 2) {
                com.hopa.agent.plan.PlanDecision(PlannedStep.Anchor(app = "test", mission = "value 42"))
            } else {
                com.hopa.agent.plan.PlanDecision(PlannedStep.Done("done twice"))
            }
        }

        val outcome = harness.orchestrator(planner = planner).run(
            harness.request(),
            MissionPlan(goal = "do value 42 twice", steps = emptyList()),
        )

        assertNull(outcome.error)
        assertEquals(3, calls)
        assertEquals(2, outcome.steps.size)
        assertTrue(outcome.steps.all { it.status == "SUCCESS" })
    }

    @Test
    fun `a planner step for an app without an anchor runs in the general loop`() = runBlocking {
        val anchors = listOf(miniApp("test", TEST, eta = false))
        val harness = Harness(chainDevice(), anchors)
        harness.modelReplies["open the gallery and show the latest photo"] = "Latest photo opened."
        var calls = 0
        val planner = StepPlanner { _, _, _ ->
            calls++
            com.hopa.agent.plan.PlanDecision(
                if (calls == 1) {
                    PlannedStep.Model("open the gallery and show the latest photo")
                } else {
                    PlannedStep.Done("done")
                },
            )
        }

        val outcome = harness.orchestrator(planner = planner).run(
            harness.request(),
            MissionPlan(goal = "show the latest photo", steps = emptyList()),
        )

        assertNull(outcome.error)
        assertEquals(listOf("open the gallery and show the latest photo"), harness.modelGoals)
        assertEquals("SUCCESS", outcome.steps[0].status)
        assertTrue(outcome.answer.contains("Latest photo opened."), outcome.answer)
    }

    @Test
    fun `the executor card is the one Send question and the approved tap runs once`() = runBlocking {
        // The anchor does not ask its own draft question: the Send tap reaches
        // the executor's approval card once, and the Sent snapshot proves it.
        val gmail = AnchorCatalog.load(listOf("gmail")).single().copy(verifySend = null)
        val device = ScriptedDevice(
            listOf(draft(gmail.packageName, app = gmail.packageName)),
        )
        val gateway = RecordingApprove()
        val harness = Harness(device, listOf(gmail), approval = gateway)
        val asked = mutableListOf<String>()

        val outcome = harness.orchestrator(
            ask = { question, options ->
                asked += question
                options.first()
            },
        ).run(
            harness.request(),
            MissionPlan(
                goal = "send",
                steps = listOf(
                    MissionPlanStep(
                        app = gmail.id,
                        kind = "send",
                        mission = "send an email to a@b.com with subject Lunch saying see you at 1",
                        outward = true,
                    ),
                ),
            ),
        )

        assertTrue(asked.isEmpty(), "the anchor asks no question of its own")
        assertEquals(1, gateway.requests.size)
        val request = gateway.requests.single()
        assertEquals("Send this message?", request.title)
        assertEquals("send", request.action.ref)
        assertEquals(listOf("send"), device.taps)
        assertTrue(outcome.options.isEmpty())
        assertNull(outcome.pending)
        // Without the Sent proof the step stays honest (never claimed sent).
        assertEquals("FAILED", outcome.steps[0].status)
        assertFalse(outcome.answer.contains("is in Sent"), outcome.answer)
    }

    @Test
    fun `a question nobody answered suspends the scenario and the answer resumes it`() = runBlocking {
        // A delete-like approval transition still asks through the anchor and
        // suspends across turns (the Gmail Send no longer asks here).
        val anchor = approvalApp()
        val start = screen(TEST, button("go", "GO"), ObservationNode(text = "START"))
        val ready = screen(TEST, button("send", "SEND"), ObservationNode(text = "READY"))
        val done = screen(TEST, ObservationNode(text = "DONE"))
        val firstDevice = FlowDevice(listOf(start, ready, done))
        val approvals = AnchorApprovalStore()
        val clock = FakeClock()
        val plan = MissionPlan(
            goal = "send hello",
            steps = listOf(
                MissionPlanStep(app = "outward", kind = "send", mission = "send hello", outward = false),
            ),
        )

        // Nobody answers in the turn: the question ends it, nothing was sent.
        val asked = orchestratorFor(firstDevice, anchor, clock, approvals).run(
            requestFor(firstDevice),
            plan,
        )
        assertTrue(asked.options.isNotEmpty(), "the question offers the options")
        assertTrue(asked.needsApproval, "an anchor approval question is a popup")
        assertTrue(asked.answer.contains("Ready to SEND"), asked.answer)
        assertNotNull(asked.pending)
        assertEquals("outward", asked.pending?.app)
        assertEquals(listOf("go"), firstDevice.taps, "nothing was sent before the answer")

        // The person's answer resumes the reviewed step through the same store,
        // only while the reviewed screen is still on screen.
        val secondDevice = FlowDevice(listOf(ready, done))
        val resumed = orchestratorFor(secondDevice, anchor, clock, approvals).run(
            requestFor(secondDevice, goal = "Yes, go ahead"),
            plan,
            resume = asked.pending,
        )
        assertNull(resumed.error)
        assertEquals(listOf("send"), secondDevice.taps)
    }

    @Test
    fun `a denied executor approval refuses the Gmail send with one question`() = runBlocking {
        val gmail = AnchorCatalog.load(listOf("gmail")).single().copy(verifySend = null)
        val device = ScriptedDevice(
            listOf(draft(gmail.packageName, app = gmail.packageName)),
        )
        val gateway = RecordingDeny()
        val harness = Harness(device, listOf(gmail), approval = gateway)
        val plan = MissionPlan(
            goal = "send",
            steps = listOf(
                MissionPlanStep(
                    app = gmail.id,
                    kind = "send",
                    mission = "send an email to a@b.com with subject Lunch saying see you at 1",
                    outward = true,
                ),
            ),
        )

        // The Send tap reaches the executor's gate directly: one deny question,
        // no tap, no chat options, no second prompt.
        val outcome = harness.orchestrator().run(harness.request(), plan)
        assertEquals(1, gateway.requests.size)
        val request = gateway.requests.single()
        assertEquals("Send this message?", request.title)
        assertFalse(request.isPayment)
        assertEquals("ui.tap", request.action.kind)
        assertEquals("send", request.action.ref)
        assertTrue(device.taps.isEmpty())
        assertTrue(outcome.options.isEmpty())
        assertNull(outcome.pending)
        assertNull(harness.approvals.peek("Yes, send it"))

        val record = outcome.records.single()
        assertEquals("ui.tap", record.action.kind)
        assertEquals("send", record.action.ref)
        assertEquals("sensitive", record.classification)
        assertEquals(false, record.approved)
        assertFalse(record.executed)
        assertEquals(ErrorCodes.REFUSED, record.error)
        assertTrue(outcome.answer.contains("I did not run that"), outcome.answer)
        assertEquals(outcome.records, harness.recorder.records("run-1-step1"))
    }

    @Test
    fun `a failed step is reported once, not duplicated`() = runBlocking {
        val anchors = listOf(miniApp("test", TEST, eta = false), miniApp("test2", TEST2, eta = false))
        val harness = Harness(chainDevice(), anchors)
        val plan = MissionPlan(
            goal = "value 42, then use an ETA that never came",
            steps = listOf(
                MissionPlanStep(app = "test", kind = "value", mission = "value 42"),
                MissionPlanStep(
                    app = "test2",
                    kind = "value",
                    mission = "value <result:test.eta>",
                    needs = listOf("test.eta"),
                ),
            ),
        )

        val outcome = harness.orchestrator().run(harness.request(), plan)

        // The failed step appears exactly once in the report.
        assertEquals(2, outcome.steps.size)
        val failed = outcome.steps.count { it.status != "SUCCESS" }
        assertEquals(1, failed)
        val named = Regex("Step 2 \\(test2\\):").findAll(outcome.answer).count()
        assertEquals(1, named)
    }

    @Test
    fun `an anchor that loses the screen hands the same step to the general loop`() = runBlocking {
        val anchors = listOf(miniApp("test", TEST, eta = false))
        val device = ScriptedDevice(
            listOf(
                screen("com.android.launcher", button("b1", "GO"), ObservationNode(text = "START")),
                screen(TEST, ObservationNode(text = "UNKNOWN")),
            ),
        )
        val harness = Harness(device, anchors)
        harness.modelReplies["value 42"] = "Done by the general loop."
        val plan = MissionPlan(
            goal = "value 42",
            steps = listOf(MissionPlanStep(app = "test", kind = "value", mission = "value 42")),
        )

        val outcome = harness.orchestrator().run(harness.request("value 42"), plan)

        assertNull(outcome.error)
        assertEquals(listOf("value 42"), harness.modelGoals)
        assertEquals("SUCCESS", outcome.steps[0].status)
        assertTrue(outcome.answer.contains("Done by the general loop."), outcome.answer)
    }

    @Test
    fun `a planner failure on the first step falls back to the general loop`() = runBlocking {
        val anchors = listOf(miniApp("test", TEST, eta = true))
        val harness = Harness(chainDevice(), anchors)
        harness.modelReplies["value 42 and report the ETA"] = "Done via the general loop."
        val planner = StepPlanner { _, _, _ -> com.hopa.agent.plan.PlanDecision(null) }

        val outcome = harness.orchestrator(planner = planner).run(
            harness.request("value 42 and report the ETA"),
            MissionPlan(goal = "value 42 and report the ETA", steps = emptyList()),
        )

        assertNull(outcome.error)
        assertEquals(listOf("value 42 and report the ETA"), harness.modelGoals)
        assertTrue(outcome.answer.contains("Done via the general loop."), outcome.answer)
    }

    @Test
    fun `a planner that gives no step after a finished step falls back to the general loop`() = runBlocking {
        val anchors = listOf(miniApp("test", TEST, eta = true))
        val harness = Harness(chainDevice(), anchors)
        val planner = StepPlanner { _, results, _ ->
            if (results.isEmpty()) {
                com.hopa.agent.plan.PlanDecision(
                    PlannedStep.Anchor(app = "test", mission = "value 42"),
                )
            } else {
                com.hopa.agent.plan.PlanDecision(null)
            }
        }

        val outcome = harness.orchestrator(planner = planner).run(
            harness.request("value 42 then something"),
            MissionPlan(goal = "value 42 then something", steps = emptyList()),
        )

        assertNull(outcome.error)
        assertEquals("SUCCESS", outcome.steps[0].status)
        assertEquals("SUCCESS", outcome.steps.last().status)
        assertEquals(1, harness.modelGoals.size)
        assertTrue(harness.modelGoals.single().contains("value 42 then something"), outcome.answer)
        assertTrue(harness.modelGoals.single().contains("Step 1 (test):"), outcome.answer)
        assertTrue(outcome.answer.contains("the general loop ran"), outcome.answer)
    }

    @Test
    fun `a planner that never finishes stops at the step cap honestly`() = runBlocking {
        val harness = Harness(chainDevice(), emptyList())
        val planner = StepPlanner { _, results, _ ->
            com.hopa.agent.plan.PlanDecision(PlannedStep.Model("keep going ${results.size}"))
        }

        val outcome = harness.orchestrator(planner = planner).run(
            harness.request("endless goal"),
            MissionPlan(goal = "endless goal", steps = emptyList()),
        )

        assertNotNull(outcome.error)
        assertEquals(8, outcome.steps.count { it.status == "SUCCESS" })
        assertTrue(outcome.answer.contains("8 planned steps"), outcome.answer)
        assertFalse(outcome.answer.contains("all steps finished"), outcome.answer)
    }

    @Test
    fun `a planner that repeats a finished step stops honestly`() = runBlocking {
        val harness = Harness(chainDevice(), emptyList())
        val planner = StepPlanner { _, _, _ ->
            com.hopa.agent.plan.PlanDecision(PlannedStep.Model("keep going"))
        }

        val outcome = harness.orchestrator(planner = planner).run(
            harness.request("endless goal"),
            MissionPlan(goal = "endless goal", steps = emptyList()),
        )

        assertNotNull(outcome.error)
        assertEquals(1, outcome.steps.count { it.status == "SUCCESS" })
        assertEquals(1, harness.modelGoals.size)
        assertTrue(outcome.answer.contains("repeated a step"), outcome.answer)
    }

    @Test
    fun `done on the first step with nothing done falls back to the general loop`() = runBlocking {
        val harness = Harness(chainDevice(), emptyList())
        harness.modelReplies["open the gallery"] = "Latest photo opened."
        val planner = StepPlanner { _, _, _ ->
            com.hopa.agent.plan.PlanDecision(PlannedStep.Done("All done!"))
        }

        val outcome = harness.orchestrator(planner = planner).run(
            harness.request("open the gallery"),
            MissionPlan(goal = "open the gallery", steps = emptyList()),
        )

        assertNull(outcome.error)
        assertEquals(listOf("open the gallery"), harness.modelGoals)
        assertTrue(outcome.answer.contains("Latest photo opened."), outcome.answer)
        assertFalse(outcome.answer.contains("All done!"), outcome.answer)
    }

    @Test
    fun `a model step's tokens count in the scenario usage`() = runBlocking {
        val anchors = listOf(miniApp("test", TEST, eta = true))
        val harness = Harness(chainDevice(), anchors)
        harness.modelStepUsage = ModelUsage(totalTokens = 7)
        val planner = StepPlanner { _, results, _ ->
            if (results.isEmpty()) {
                com.hopa.agent.plan.PlanDecision(PlannedStep.Model("book a table"))
            } else {
                com.hopa.agent.plan.PlanDecision(PlannedStep.Done("done"))
            }
        }

        val outcome = harness.orchestrator(planner = planner).run(
            harness.request("book a table"),
            MissionPlan(goal = "book a table", steps = emptyList()),
        )

        assertNull(outcome.error)
        assertEquals(7, outcome.usage.totalTokens)
    }

    private fun draft(packageName: String, app: String) = screen(
        app,
        ObservationNode(
            ref = "send",
            type = "Button",
            id = "com.google.android.gm:id/send",
            description = "Send",
            clickable = true,
        ),
        ObservationNode(
            ref = "chip",
            type = "Button",
            id = "com.google.android.gm:id/peoplekit_chip",
            description = "Shira, a@b.com",
            clickable = true,
        ),
        ObservationNode(ref = "subject", type = "EditText", id = "com.google.android.gm:id/subject", text = "Lunch"),
        ObservationNode(ref = "editor", type = "EditText", id = "editor", text = "see you at 1"),
    )

    private class FlowDevice(
        private val screens: List<Observation>,
        private val launchTo: Int = 0,
    ) : DevicePort {
        private var index = 0
        val taps = mutableListOf<String>()
        val launches = mutableListOf<String>()

        override suspend fun observe(): Observation = screens[index.coerceAtMost(screens.lastIndex)]

        override suspend fun tap(ref: String?, x: Int?, y: Int?) {
            taps += ref.orEmpty()
            if (index < screens.lastIndex) index++
        }

        override suspend fun type(text: String, ref: String?) = Unit
        override suspend fun swipe(fromX: Int, fromY: Int, toX: Int, toY: Int, velocity: Int) = Unit
        override suspend fun pressBack() = Unit
        override suspend fun pressHome() = Unit

        override suspend fun launch(packageName: String) {
            launches += packageName
            index = launchTo
        }

        override suspend fun stop(packageName: String) = Unit
        override suspend fun foreground(): String = screens[index.coerceAtMost(screens.lastIndex)].app
        override suspend fun screenshot(): ByteArray? = null
        override suspend fun apps(): List<InstalledApp> = emptyList()
    }

    private fun outwardApp(): AnchorApp = AnchorApp(
        id = "outward",
        name = "outward",
        packageName = TEST,
        homeState = "start",
        missions = listOf(
            MissionSpec(
                kind = "send",
                pattern = Regex("^send (?<text>.+)$", RegexOption.IGNORE_CASE),
                groups = listOf("text"),
                uniqueWords = emptyList(),
                fields = mapOf("text" to "text"),
            ),
        ),
        finishStates = setOf("done"),
        outcomes = emptyMap(),
        labelCues = emptyMap(),
        graph = AnchorGraph(
            mapOf(
                "start" to AnchorState(
                    id = "start",
                    label = "start",
                    final = false,
                    priority = 10,
                    conditions = listOf(Condition(kind = "text", values = listOf("START"))),
                    transitions = listOf(
                        AnchorTransition(
                            to = "ready",
                            op = "click",
                            target = "GO",
                            find = Selector(by = "text", value = "GO"),
                            text = null,
                            key = null,
                            approval = false,
                        ),
                    ),
                ),
                "ready" to AnchorState(
                    id = "ready",
                    label = "ready",
                    final = false,
                    priority = 20,
                    conditions = listOf(Condition(kind = "text", values = listOf("READY"))),
                    transitions = listOf(
                        AnchorTransition(
                            to = "done",
                            op = "click",
                            target = "SEND",
                            find = Selector(by = "text", value = "SEND"),
                            text = null,
                            key = null,
                            approval = false,
                            outward = true,
                        ),
                    ),
                ),
                "done" to AnchorState(
                    id = "done",
                    label = "done",
                    final = true,
                    priority = 30,
                    conditions = listOf(Condition(kind = "text", values = listOf("DONE"))),
                    transitions = emptyList(),
                ),
            ),
        ),
        rules = listOf(
            AnchorRule(
                id = "r1",
                decision = "ready",
                intentKind = "task_word",
                intentValues = listOf("hello"),
                progressKind = "last_call",
                progressValue = "start",
                probability = 0.9,
                description = "start -> ready",
            ),
            AnchorRule(
                id = "r2",
                decision = "done",
                intentKind = "task_word",
                intentValues = listOf("hello"),
                progressKind = "last_call",
                progressValue = "ready",
                probability = 0.9,
                description = "ready -> done",
            ),
        ),
    )

    /** The mini outward app with its Send marked as an approval transition (a delete stands in). */
    private fun approvalApp(): AnchorApp {
        val base = outwardApp()
        val states = base.graph.states.mapValues { (_, state) ->
            state.copy(
                transitions = state.transitions.map { tr ->
                    tr.copy(approval = tr.outward, outward = false)
                },
            )
        }
        return base.copy(graph = base.graph.copy(states = states))
    }

    private fun orchestratorFor(
        device: DevicePort,
        anchor: AnchorApp,
        clock: FakeClock,
        approvals: AnchorApprovalStore,
    ): ScenarioOrchestrator {
        val recorder = InMemoryRunRecorder()
        val executor = ActionExecutor(
            device = device,
            browser = null,
            system = null,
            sandbox = null,
            policy = { ApprovalPolicy() },
            approval = AlwaysApprove,
            recorder = recorder,
            factory = RunRecordFactory(clock),
            clock = clock,
        )
        val knowledge = CatalogSnapshot(
            version = "test",
            catalog = emptyList(),
            sites = emptyList(),
            approval = ApprovalPolicyData,
            promptRules = emptyList(),
        )
        return ScenarioOrchestrator(
            anchors = listOf(anchor),
            executorFor = { executor },
            recorder = recorder,
            clock = clock,
            knowledge = { knowledge },
            now = LocalDate.of(2026, 12, 8),
            approvals = approvals,
        )
    }

    private fun requestFor(device: DevicePort, goal: String = "goal"): TurnRequest = TurnRequest(
        goal = goal,
        device = device,
        runId = "run-1",
        traceId = "trace-1",
        installedApps = emptyList(),
        platform = "android",
        surfaceName = "accessibility",
    )

    /** The Contacts screens of a real add_contact run, advanced by the actions the anchor emits. */
    private inner class ContactsDevice : DevicePort {
        private val contacts = "com.google.android.contacts"
        private val c = "com.google.android.contacts:id/"
        private var index = 0
        val taps = mutableListOf<String>()
        val typed = mutableListOf<Pair<String, String?>>()

        private fun editor(
            first: String = "First name",
            last: String = "Last name",
            phone: String = "Phone",
            focused: String = "",
            phoneFilled: Boolean = false,
        ) = screen(
            contacts,
            ObservationNode(ref = "save", type = "Button", id = c + "toolbar_button", text = "Save", clickable = true),
            ObservationNode(id = c + "contact_editor_fragment"),
            ObservationNode(text = "Create contact"),
            ObservationNode(
                ref = "first",
                type = "EditText",
                text = first,
                clickable = true,
                focused = focused == "first",
            ),
            ObservationNode(
                ref = "last",
                type = "EditText",
                text = last,
                clickable = true,
                focused = focused == "last",
            ),
            ObservationNode(
                ref = "phone",
                type = "EditText",
                text = phone,
                clickable = true,
                focused = focused == "phone",
            ),
            *if (phoneFilled) arrayOf(ObservationNode(id = c + "delete_button")) else emptyArray(),
        )

        private val screens = listOf(
            screen("com.android.launcher", ObservationNode(text = "Home")),
            screen(
                contacts,
                ObservationNode(
                    ref = "fab",
                    type = "ImageButton",
                    id = c + "floating_action_button",
                    description = "Create contact",
                    clickable = true,
                ),
                ObservationNode(
                    type = "EditText",
                    id = c + "open_search_bar",
                    text = "Search contacts",
                    clickable = true,
                ),
                ObservationNode(id = c + "nav_manage", description = "Fix & manage", clickable = true),
            ),
            editor(),
            editor(focused = "first"),
            editor(first = "Hugo"),
            editor(first = "Hugo", focused = "last"),
            editor(first = "Hugo", last = "Pereira"),
            editor(first = "Hugo", last = "Pereira", focused = "phone"),
            editor(first = "Hugo", last = "Pereira", phone = "+1 392-074-1751", phoneFilled = true),
            screen(
                contacts,
                ObservationNode(id = c + "menu_insert_or_edit", description = "Edit contact", clickable = true),
                ObservationNode(id = c + "contact_card"),
                ObservationNode(id = c + "large_title", text = "Hugo Pereira"),
            ),
        )

        override suspend fun observe(): Observation = screens[index]

        override suspend fun tap(ref: String?, x: Int?, y: Int?) {
            taps += ref.orEmpty()
            when {
                index == 1 && ref == "fab" -> index = 2
                index == 2 && ref == "first" -> index = 3
                index == 4 && ref == "last" -> index = 5
                index == 6 && ref == "phone" -> index = 7
                index == 8 && ref == "save" -> index = 9
            }
        }

        override suspend fun type(text: String, ref: String?) {
            typed += text to ref
            when {
                index == 3 && ref == "first" -> index = 4
                index == 5 && ref == "last" -> index = 6
                index == 7 && ref == "phone" -> index = 8
            }
        }

        override suspend fun swipe(fromX: Int, fromY: Int, toX: Int, toY: Int, velocity: Int) = Unit
        override suspend fun pressBack() = Unit
        override suspend fun pressHome() = Unit

        override suspend fun launch(packageName: String) {
            if (packageName == contacts) index = 1
        }

        override suspend fun stop(packageName: String) = Unit
        override suspend fun foreground(): String = screens[index].app
        override suspend fun screenshot(): ByteArray? = null
        override suspend fun apps(): List<InstalledApp> = emptyList()
    }

    @Test
    fun `the planner hands a contacts mission to the contacts anchor`() = runBlocking {
        val contacts = AnchorCatalog.load(listOf("contacts")).single()
        val device = ContactsDevice()
        val harness = Harness(device, listOf(contacts))
        val goal = "Create a new contact for Hugo Pereira. Their number is +13920741751."
        val planner = StepPlanner { _, results, _ ->
            when (results.size) {
                0 -> com.hopa.agent.plan.PlanDecision(
                    PlannedStep.Anchor(app = "contacts", mission = goal),
                )
                else -> com.hopa.agent.plan.PlanDecision(PlannedStep.Done("done"))
            }
        }

        val outcome = harness.orchestrator(planner = planner).run(
            harness.request(goal),
            MissionPlan(goal = goal, steps = emptyList()),
        )

        assertNull(outcome.error)
        assertEquals(1, outcome.steps.size)
        assertEquals("SUCCESS", outcome.steps[0].status)
        assertEquals(listOf("fab", "first", "last", "phone", "save"), device.taps)
        assertEquals(listOf("Hugo", "Pereira", "+13920741751"), device.typed.map { it.first })
        assertEquals(listOf("first", "last", "phone"), device.typed.map { it.second })
        assertTrue(outcome.stepSources.isNotEmpty(), "stepSources=${outcome.stepSources}")
        assertEquals(setOf("anchors"), outcome.stepSources.values.toSet())
        assertTrue(harness.modelGoals.isEmpty(), "the model loop ran: ${harness.modelGoals}")
        assertTrue(outcome.answer.contains("Contact detail page"), outcome.answer)
    }

    /** The Pixel Camera screens of a real capture run, advanced by the anchor's actions. */
    private inner class CameraDevice(private val video: Boolean) : DevicePort {
        private val cam = "com.android.camera2"
        private val c = "com.android.camera2:id/"
        private var index = 0
        val taps = mutableListOf<String>()

        private fun photo() = screen(
            cam,
            ObservationNode(id = c + "preview_content"),
            ObservationNode(
                ref = "shutter",
                type = "ImageView",
                id = c + "shutter_button",
                description = "Shutter",
                clickable = true,
                bounds = listOf(0, 2022, 1080, 2337),
            ),
            ObservationNode(id = c + "progress_overlay"),
            ObservationNode(
                ref = "mode-toggle",
                type = "Button",
                id = c + "accessibility_mode_toggle_button",
                description = "Toggle mode list",
                clickable = true,
                bounds = listOf(0, 128, 248, 254),
            ),
        )

        private fun modeList() = screen(
            cam,
            ObservationNode(id = c + "mode_list_layout"),
            ObservationNode(id = c + "mode_list"),
            ObservationNode(id = c + "settings_cling"),
            ObservationNode(
                id = c + "settings_button",
                description = "Settings",
                clickable = true,
                bounds = listOf(900, 1800, 1050, 1950),
            ),
            ObservationNode(
                ref = "video-row",
                type = "FrameLayout",
                description = "Switch to Video Camera",
                clickable = true,
                bounds = listOf(0, 1302, 411, 1465),
            ),
            ObservationNode(
                type = "FrameLayout",
                description = "Switch to Camera Mode",
                clickable = true,
                bounds = listOf(0, 1139, 411, 1302),
            ),
            ObservationNode(id = c + "selector_text", text = "Camera"),
            ObservationNode(id = c + "selector_text", text = "Video"),
        )

        private fun videoIdle() = screen(
            cam,
            ObservationNode(id = c + "preview_content"),
            ObservationNode(
                ref = "shutter",
                type = "ImageView",
                id = c + "shutter_button",
                description = "Shutter",
                clickable = true,
                bounds = listOf(0, 2022, 1080, 2337),
            ),
            ObservationNode(id = c + "recording_time_rect"),
            ObservationNode(
                ref = "mode-toggle",
                type = "Button",
                id = c + "accessibility_mode_toggle_button",
                description = "Toggle mode list",
                clickable = true,
                bounds = listOf(0, 128, 248, 254),
            ),
        )

        private fun recording() = screen(
            cam,
            ObservationNode(id = c + "preview_content"),
            ObservationNode(
                ref = "shutter",
                type = "ImageView",
                id = c + "shutter_button",
                description = "Shutter",
                clickable = true,
                bounds = listOf(0, 2022, 1080, 2337),
            ),
            ObservationNode(id = c + "recording_time_rect"),
            ObservationNode(id = c + "recording_time", text = "00:07"),
        )

        private val screens = buildList {
            add(screen("com.android.launcher", ObservationNode(text = "Home")))
            add(photo())
            if (video) {
                add(modeList())
                add(videoIdle())
                add(recording())
            }
        }

        override suspend fun observe(): Observation = screens[index]

        override suspend fun tap(ref: String?, x: Int?, y: Int?) {
            taps += ref ?: "$x,$y"
            if (!video) return
            val shutter = ref == "shutter" || (ref == null && x == 540 && y == 2179)
            when {
                index == 1 && ref == "mode-toggle" -> index = 2
                index == 2 && ref == "video-row" -> index = 3
                index == 3 && shutter -> index = 4
                index == 4 && shutter -> index = 3
            }
        }

        override suspend fun type(text: String, ref: String?) = Unit
        override suspend fun swipe(fromX: Int, fromY: Int, toX: Int, toY: Int, velocity: Int) = Unit
        override suspend fun pressBack() = Unit
        override suspend fun pressHome() = Unit

        override suspend fun launch(packageName: String) {
            if (packageName == cam) index = 1
        }

        override suspend fun stop(packageName: String) = Unit
        override suspend fun foreground(): String = screens[index].app
        override suspend fun screenshot(): ByteArray? = null
        override suspend fun apps(): List<InstalledApp> = emptyList()
    }

    @Test
    fun `the planner hands camera missions to the camera anchor`() = runBlocking {
        val camera = AnchorCatalog.load(listOf("camera")).single()
        val cases = listOf(
            Triple(
                false,
                "Take one photo.",
                Pair(listOf("540,2179"), "Photo captured"),
            ),
            Triple(
                true,
                "Take 7 seconds video.",
                Pair(listOf("mode-toggle", "video-row", "540,2179", "540,2179"), "Video captured"),
            ),
        )
        for ((video, goal, expected) in cases) {
            val device = CameraDevice(video)
            val harness = Harness(device, listOf(camera))
            val planner = StepPlanner { _, results, _ ->
                when (results.size) {
                    0 -> com.hopa.agent.plan.PlanDecision(
                        PlannedStep.Anchor(app = "camera", mission = goal),
                    )
                    else -> com.hopa.agent.plan.PlanDecision(PlannedStep.Done("done"))
                }
            }

            val outcome = harness.orchestrator(planner = planner).run(
                harness.request(goal),
                MissionPlan(goal = goal, steps = emptyList()),
            )

            assertNull(outcome.error, "video=$video ${outcome.error}")
            assertEquals(1, outcome.steps.size, "video=$video")
            assertEquals("SUCCESS", outcome.steps[0].status, "video=$video")
            assertEquals(expected.first, device.taps, "video=$video")
            assertEquals(setOf("anchors"), outcome.stepSources.values.toSet(), "video=$video")
            assertTrue(
                harness.modelGoals.isEmpty(),
                "video=$video model ran: ${harness.modelGoals}; answer=${outcome.answer}; " +
                    "errors=${outcome.records.map { it.error }}",
            )
            assertTrue(outcome.answer.contains(expected.second), "video=$video answer=${outcome.answer}")
        }
    }

    /** The Markor screens of a create-folder run, advanced by the actions the anchor emits. */
    private inner class MarkorDevice : DevicePort {
        private val pkg = "net.gsantner.markor"
        private val m = "net.gsantner.markor:id/"
        private var index = 0
        val taps = mutableListOf<String>()
        val typed = mutableListOf<Pair<String, String?>>()

        private fun files() = screen(
            pkg,
            ObservationNode(text = "Markor"),
            ObservationNode(
                ref = "fab",
                type = "ImageButton",
                id = m + "fab_add_new_item",
                description = "Create a new file or folder",
                clickable = true,
                bounds = listOf(891, 2001, 1038, 2148),
            ),
            ObservationNode(id = m + "ui__filesystem_dialog__list"),
            ObservationNode(id = m + "nav_notebook"),
        )

        private fun dialog(name: String = "my_note", focused: Boolean = false) = screen(
            pkg,
            ObservationNode(
                ref = "name",
                type = "EditText",
                id = m + "new_file_dialog__name",
                text = name,
                clickable = true,
                focused = focused,
                bounds = listOf(84, 498, 663, 606),
            ),
            ObservationNode(type = "EditText", id = m + "new_file_dialog__ext", text = ".md"),
            ObservationNode(
                ref = "folder",
                type = "Button",
                id = "android:id/button3",
                text = "FOLDER",
                clickable = true,
                bounds = listOf(74, 1451, 269, 1593),
            ),
            ObservationNode(type = "Button", id = "android:id/button1", text = "OK", clickable = true),
        )

        private fun filesWithFolder(name: String) = screen(
            pkg,
            ObservationNode(text = "Markor"),
            ObservationNode(
                ref = "fab",
                type = "ImageButton",
                id = m + "fab_add_new_item",
                description = "Create a new file or folder",
                clickable = true,
                bounds = listOf(891, 2001, 1038, 2148),
            ),
            ObservationNode(id = m + "ui__filesystem_dialog__list"),
            ObservationNode(id = m + "nav_notebook"),
            ObservationNode(
                ref = "folder-row",
                type = "LinearLayout",
                id = m + "opoc_filesystem_item__root",
                description = "Folder $name ",
                clickable = true,
                bounds = listOf(0, 563, 1080, 683),
                children = listOf(
                    ObservationNode(
                        ref = "folder-title",
                        type = "TextView",
                        id = m + "opoc_filesystem_item__title",
                        text = name,
                    ),
                ),
            ),
        )

        private val screens = listOf(
            screen("com.android.launcher", ObservationNode(text = "Home")),
            files(),
            dialog(),
            dialog(focused = true),
            dialog(name = "WorkNotes", focused = true),
            filesWithFolder("WorkNotes"),
        )

        override suspend fun observe(): Observation = screens[index]

        override suspend fun tap(ref: String?, x: Int?, y: Int?) {
            taps += ref.orEmpty()
            when {
                index == 1 && ref == "fab" -> index = 2
                index == 2 && ref == "name" -> index = 3
                index == 4 && ref == "folder" -> index = 5
            }
        }

        override suspend fun type(text: String, ref: String?) {
            typed += text to ref
            if (index == 3) index = 4
        }

        override suspend fun swipe(fromX: Int, fromY: Int, toX: Int, toY: Int, velocity: Int) = Unit
        override suspend fun pressBack() = Unit
        override suspend fun pressHome() = Unit

        override suspend fun launch(packageName: String) {
            if (packageName == pkg) index = 1
        }

        override suspend fun stop(packageName: String) = Unit
        override suspend fun foreground(): String = screens[index].app
        override suspend fun screenshot(): ByteArray? = null
        override suspend fun apps(): List<InstalledApp> = emptyList()
    }

    @Test
    fun `the planner hands a markor folder mission to the markor anchor`() = runBlocking {
        val markor = AnchorCatalog.load(listOf("markor")).single()
        val device = MarkorDevice()
        val harness = Harness(device, listOf(markor))
        val goal = "Create a new folder in Markor named WorkNotes."
        val planner = StepPlanner { _, results, _ ->
            when (results.size) {
                0 -> com.hopa.agent.plan.PlanDecision(
                    PlannedStep.Anchor(app = "markor", mission = goal),
                )
                else -> com.hopa.agent.plan.PlanDecision(PlannedStep.Done("done"))
            }
        }

        val outcome = harness.orchestrator(planner = planner).run(
            harness.request(goal),
            MissionPlan(goal = goal, steps = emptyList()),
        )

        assertNull(outcome.error)
        assertEquals(1, outcome.steps.size)
        assertEquals("SUCCESS", outcome.steps[0].status)
        assertEquals(listOf("fab", "name", "folder"), device.taps)
        assertEquals(listOf("WorkNotes"), device.typed.map { it.first })
        assertEquals(setOf("anchors"), outcome.stepSources.values.toSet())
        assertTrue(harness.modelGoals.isEmpty(), "the model loop ran: ${harness.modelGoals}")
        assertTrue(outcome.answer.contains("Folder created"), outcome.answer)
    }

    /** The Markor screens of a create-note run, advanced by the actions the anchor emits. */
    private inner class MarkorNoteDevice : DevicePort {
        private val pkg = "net.gsantner.markor"
        private val m = "net.gsantner.markor:id/"
        private var index = 0
        val taps = mutableListOf<String>()
        val typed = mutableListOf<Pair<String, String?>>()

        private fun files() = screen(
            pkg,
            ObservationNode(text = "Markor"),
            ObservationNode(
                ref = "fab",
                type = "ImageButton",
                id = m + "fab_add_new_item",
                description = "Create a new file or folder",
                clickable = true,
                bounds = listOf(891, 2001, 1038, 2148),
            ),
            ObservationNode(id = m + "ui__filesystem_dialog__list"),
            ObservationNode(id = m + "nav_notebook"),
        )

        private fun dialog(
            name: String = "my_note",
            nameFocused: Boolean = true,
            ext: String = ".md",
            extFocused: Boolean = false,
        ) = screen(
            pkg,
            ObservationNode(
                ref = "name",
                type = "EditText",
                id = m + "new_file_dialog__name",
                text = name,
                clickable = true,
                focused = nameFocused,
                bounds = listOf(84, 498, 663, 606),
            ),
            ObservationNode(
                ref = "ext",
                type = "EditText",
                id = m + "new_file_dialog__ext",
                text = ext,
                clickable = true,
                focused = extFocused,
                bounds = listOf(663, 498, 912, 606),
            ),
            ObservationNode(
                ref = "folder",
                type = "Button",
                id = "android:id/button3",
                text = "FOLDER",
                clickable = true,
                bounds = listOf(74, 1451, 269, 1593),
            ),
            ObservationNode(
                ref = "ok",
                type = "Button",
                id = "android:id/button1",
                text = "OK",
                clickable = true,
                bounds = listOf(838, 1451, 1006, 1593),
            ),
        )

        private fun editor(name: String, text: String = "") = screen(
            pkg,
            ObservationNode(ref = "title", id = m + "note__activity__text_note_title", text = name),
            ObservationNode(
                ref = "save",
                type = "TextView",
                id = m + "action_save",
                description = "Save",
                clickable = true,
                bounds = listOf(765, 138, 870, 264),
            ),
            ObservationNode(
                ref = "editor",
                type = "EditText",
                id = m + "document__fragment__edit__highlighting_editor",
                text = text,
                focused = true,
                bounds = listOf(0, 275, 1080, 1396),
            ),
        )

        private val screens = listOf(
            screen("com.android.launcher", ObservationNode(text = "Home")),
            files(),
            dialog(),
            dialog(name = "lunch", nameFocused = true),
            dialog(name = "lunch", nameFocused = false, extFocused = true),
            dialog(name = "lunch", nameFocused = false, ext = ".md", extFocused = true),
            editor("lunch"),
            editor("lunch", "soup"),
            editor("lunch", "soup"),
        )

        override suspend fun observe(): Observation = screens[index]

        override suspend fun tap(ref: String?, x: Int?, y: Int?) {
            taps += ref.orEmpty()
            when {
                index == 1 && ref == "fab" -> index = 2
                index == 3 && ref == "ext" -> index = 4
                index == 5 && ref == "ok" -> index = 6
                index == 7 && ref == "save" -> index = 8
            }
        }

        override suspend fun type(text: String, ref: String?) {
            typed += text to ref
            when {
                index == 2 && text == "lunch" -> index = 3
                index == 4 && text == ".md" -> index = 5
                index == 6 && text == "soup" -> index = 7
            }
        }

        override suspend fun swipe(fromX: Int, fromY: Int, toX: Int, toY: Int, velocity: Int) = Unit
        override suspend fun pressBack() = Unit
        override suspend fun pressHome() = Unit

        override suspend fun launch(packageName: String) {
            if (packageName == pkg) index = 1
        }

        override suspend fun stop(packageName: String) = Unit
        override suspend fun foreground(): String = screens[index].app
        override suspend fun screenshot(): ByteArray? = null
        override suspend fun apps(): List<InstalledApp> = emptyList()
    }

    @Test
    fun `the planner hands a markor note mission to the markor anchor`() = runBlocking {
        val markor = AnchorCatalog.load(listOf("markor")).single()
        val device = MarkorNoteDevice()
        val harness = Harness(device, listOf(markor))
        val goal = "Create a new note in Markor named lunch.md with the following text: soup"
        val planner = StepPlanner { _, results, _ ->
            when (results.size) {
                0 -> com.hopa.agent.plan.PlanDecision(
                    PlannedStep.Anchor(app = "markor", mission = goal),
                )
                else -> com.hopa.agent.plan.PlanDecision(PlannedStep.Done("done"))
            }
        }

        val outcome = harness.orchestrator(planner = planner).run(
            harness.request(goal),
            MissionPlan(goal = goal, steps = emptyList()),
        )

        assertNull(outcome.error)
        assertEquals(1, outcome.steps.size)
        assertEquals("SUCCESS", outcome.steps[0].status)
        assertEquals(
            listOf("fab", "ext", "ok", "save"),
            device.taps,
            "typed=${device.typed} steps=${outcome.records.map { "${it.action.kind}:${it.action.ref}" }}",
        )
        assertEquals(listOf("lunch", ".md", "soup"), device.typed.map { it.first })
        assertEquals(setOf("anchors"), outcome.stepSources.values.toSet())
        assertTrue(harness.modelGoals.isEmpty(), "the model loop ran: ${harness.modelGoals}")
        assertTrue(outcome.answer.contains("Note saved"), outcome.answer)
    }

    /** The Markor screens of a delete-note run with the approval question. */
    private inner class MarkorDeleteDevice : DevicePort {
        private val pkg = "net.gsantner.markor"
        private val m = "net.gsantner.markor:id/"
        private var index = 0
        val taps = mutableListOf<String>()

        private fun files(withNote: Boolean): Observation = screen(
            pkg,
            ObservationNode(text = "Markor"),
            ObservationNode(
                ref = "fab",
                type = "ImageButton",
                id = m + "fab_add_new_item",
                description = "Create a new file or folder",
                clickable = true,
                bounds = listOf(891, 2001, 1038, 2148),
            ),
            ObservationNode(id = m + "ui__filesystem_dialog__list"),
            ObservationNode(id = m + "nav_notebook"),
            *if (withNote) {
                arrayOf(
                    ObservationNode(
                        ref = "row",
                        type = "LinearLayout",
                        id = m + "opoc_filesystem_item__root",
                        description = "File bold_king_edited ",
                        clickable = true,
                        bounds = listOf(0, 563, 1080, 683),
                        children = listOf(
                            ObservationNode(
                                ref = "title",
                                type = "TextView",
                                id = m + "opoc_filesystem_item__title",
                                text = "bold_king_edited",
                            ),
                        ),
                    ),
                )
            } else {
                emptyArray<ObservationNode>()
            },
        )

        private val selected = screen(
            pkg,
            ObservationNode(
                ref = "delete",
                type = "TextView",
                id = m + "action_delete_selected_items",
                description = "Delete",
                clickable = true,
                bounds = listOf(870, 138, 975, 264),
            ),
            ObservationNode(
                ref = "rename",
                type = "TextView",
                id = m + "action_rename_selected_item",
                description = "Rename",
                clickable = true,
                bounds = listOf(660, 138, 765, 264),
            ),
            ObservationNode(
                ref = "favourite",
                type = "TextView",
                id = m + "action_favourite",
                description = "Favourite",
                clickable = true,
                bounds = listOf(555, 138, 660, 264),
            ),
        )

        private val confirm = screen(
            pkg,
            ObservationNode(
                type = "TextView",
                id = m + "alertTitle",
                text = "Confirm Delete",
            ),
            ObservationNode(
                type = "TextView",
                id = "android:id/message",
                text = "Do you really want to delete this Document?\n/storage/emulated/0/Documents/Markor/bold_king_edited",
            ),
            ObservationNode(
                ref = "ok",
                type = "Button",
                id = "android:id/button1",
                text = "OK",
                clickable = true,
                bounds = listOf(718, 1406, 886, 1548),
            ),
            ObservationNode(
                type = "Button",
                id = "android:id/button2",
                text = "CANCEL",
                clickable = true,
                bounds = listOf(516, 1406, 718, 1548),
            ),
        )

        private val screens = listOf(
            screen("com.android.launcher", ObservationNode(text = "Home")),
            files(withNote = true),
            selected,
            confirm,
            files(withNote = false),
        )

        override suspend fun observe(): Observation = screens[index]

        override suspend fun tap(ref: String?, x: Int?, y: Int?) {
            taps += ref.orEmpty()
            when {
                index == 1 && ref == "row" -> index = 2
                index == 2 && ref == "delete" -> index = 3
                index == 3 && ref == "ok" -> index = 4
            }
        }

        override suspend fun type(text: String, ref: String?) = Unit
        override suspend fun swipe(fromX: Int, fromY: Int, toX: Int, toY: Int, velocity: Int) = Unit
        override suspend fun pressBack() = Unit
        override suspend fun pressHome() = Unit

        override suspend fun launch(packageName: String) {
            if (packageName == pkg) index = 1
        }

        override suspend fun stop(packageName: String) = Unit
        override suspend fun foreground(): String = screens[index].app
        override suspend fun screenshot(): ByteArray? = null
        override suspend fun apps(): List<InstalledApp> = emptyList()
    }

    @Test
    fun `the planner hands a markor delete mission to the markor anchor with approval`() = runBlocking {
        val markor = AnchorCatalog.load(listOf("markor")).single()
        val device = MarkorDeleteDevice()
        val harness = Harness(device, listOf(markor))
        val goal = "Delete the note in Markor named bold_king_edited."
        val asked = mutableListOf<String>()
        val planner = StepPlanner { _, results, _ ->
            when (results.size) {
                0 -> com.hopa.agent.plan.PlanDecision(
                    PlannedStep.Anchor(app = "markor", mission = goal),
                )
                else -> com.hopa.agent.plan.PlanDecision(PlannedStep.Done("done"))
            }
        }

        val outcome = harness.orchestrator(
            ask = { question, options ->
                asked += question
                options.first()
            },
            planner = planner,
        ).run(
            harness.request(goal),
            MissionPlan(goal = goal, steps = emptyList()),
        )

        assertNull(outcome.error)
        assertEquals(1, outcome.steps.size)
        assertEquals("SUCCESS", outcome.steps[0].status)
        assertEquals(1, asked.size, "the delete question is asked once: $asked")
        assertTrue(asked.single().contains("Confirm Delete"), asked.single())
        assertEquals(listOf("row", "delete", "ok"), device.taps)
        assertEquals(setOf("anchors"), outcome.stepSources.values.toSet())
        assertTrue(harness.modelGoals.isEmpty(), "the model loop ran: ${harness.modelGoals}")
        assertTrue(outcome.answer.contains("Note deleted"), outcome.answer)
    }

    /** The Clock screens of a stopwatch run/pause. */
    private inner class ClockDevice : DevicePort {
        private val pkg = "com.google.android.deskclock"
        private val c = "com.google.android.deskclock:id/"
        private var index = 0
        val taps = mutableListOf<String>()

        private val home = screen(
            pkg,
            ObservationNode(id = c + "action_bar_title", text = "Clock"),
            ObservationNode(
                ref = "stopwatch-tab",
                type = "FrameLayout",
                id = c + "tab_menu_stopwatch",
                description = "Stopwatch",
                clickable = true,
                bounds = listOf(648, 2127, 864, 2337),
            ),
        )

        private val paused = screen(
            pkg,
            ObservationNode(id = c + "action_bar_title", text = "Stopwatch"),
            ObservationNode(id = c + "stopwatch_time_wrapper"),
            ObservationNode(
                ref = "fab",
                type = "Button",
                id = c + "fab",
                description = "Start",
                clickable = true,
                bounds = listOf(414, 1833, 666, 2085),
            ),
        )

        private val running = screen(
            pkg,
            ObservationNode(id = c + "action_bar_title", text = "Stopwatch"),
            ObservationNode(id = c + "stopwatch_time_wrapper"),
            ObservationNode(
                ref = "fab",
                type = "Button",
                id = c + "fab",
                description = "Pause",
                clickable = true,
                bounds = listOf(414, 1833, 666, 2085),
            ),
            ObservationNode(description = "Lap", clickable = true),
        )

        private val screens = listOf(
            screen("com.android.launcher", ObservationNode(text = "Home")),
            home,
            paused,
            running,
        )

        override suspend fun observe(): Observation = screens[index]

        override suspend fun tap(ref: String?, x: Int?, y: Int?) {
            taps += ref.orEmpty()
            when {
                index == 1 && ref == "stopwatch-tab" -> index = 2
                index == 2 && ref == "fab" -> index = 3
            }
        }

        override suspend fun type(text: String, ref: String?) = Unit
        override suspend fun swipe(fromX: Int, fromY: Int, toX: Int, toY: Int, velocity: Int) = Unit
        override suspend fun pressBack() = Unit
        override suspend fun pressHome() = Unit

        override suspend fun launch(packageName: String) {
            if (packageName == pkg) index = 1
        }

        override suspend fun stop(packageName: String) = Unit
        override suspend fun foreground(): String = screens[index].app
        override suspend fun screenshot(): ByteArray? = null
        override suspend fun apps(): List<InstalledApp> = emptyList()
    }

    @Test
    fun `the planner hands clock stopwatch missions to the clock anchor`() = runBlocking {
        val clock = AnchorCatalog.load(listOf("clock")).single()
        val cases = listOf(
            Triple("Run the stopwatch.", listOf("stopwatch-tab", "fab"), "Stopwatch running"),
            Triple("Pause the stopwatch.", listOf("stopwatch-tab"), "Stopwatch paused"),
        )
        for ((goal, expectedTaps, expectedAnswer) in cases) {
            val device = ClockDevice()
            val harness = Harness(device, listOf(clock))
            val planner = StepPlanner { _, results, _ ->
                when (results.size) {
                    0 -> com.hopa.agent.plan.PlanDecision(
                        PlannedStep.Anchor(app = "clock", mission = goal),
                    )
                    else -> com.hopa.agent.plan.PlanDecision(PlannedStep.Done("done"))
                }
            }

            val outcome = harness.orchestrator(planner = planner).run(
                harness.request(goal),
                MissionPlan(goal = goal, steps = emptyList()),
            )

            assertNull(outcome.error, goal)
            assertEquals(1, outcome.steps.size, goal)
            assertEquals("SUCCESS", outcome.steps[0].status, goal)
            assertEquals(expectedTaps, device.taps, goal)
            assertEquals(setOf("anchors"), outcome.stepSources.values.toSet(), goal)
            assertTrue(harness.modelGoals.isEmpty(), "$goal model ran: ${harness.modelGoals}")
            assertTrue(outcome.answer.contains(expectedAnswer), "$goal answer=${outcome.answer}")
        }
    }

    /** The Audio Recorder screens of a record-and-save run, with the notification ask. */
    private inner class AudioRecorderDevice(private val fileName: String) : DevicePort {
        private val pkg = "com.dimowner.audiorecorder"
        private val a = "com.dimowner.audiorecorder:id/"
        private val permission = "com.android.permissioncontroller"
        private var index = 0
        val taps = mutableListOf<String>()
        val typed = mutableListOf<Pair<String, String?>>()

        private val welcome = screen(
            pkg,
            ObservationNode(id = a + "txt_details", text = "Welcome to a simple and fast application"),
            ObservationNode(
                ref = "get-started",
                type = "Button",
                id = a + "btn_action",
                text = "Get started",
                clickable = true,
                bounds = listOf(356, 2085, 723, 2211),
            ),
        )

        private val setup = screen(
            pkg,
            ObservationNode(text = "Setup"),
            ObservationNode(
                ref = "apply",
                type = "Button",
                id = a + "btn_apply",
                text = "Apply",
                clickable = true,
                bounds = listOf(556, 2190, 1059, 2316),
            ),
            ObservationNode(id = a + "name_format"),
        )

        private val main = screen(
            pkg,
            ObservationNode(id = a + "placeholder"),
            ObservationNode(
                ref = "record",
                type = "ImageButton",
                id = a + "btn_record",
                description = "Recording: %s",
                clickable = true,
                bounds = listOf(429, 2074, 650, 2295),
            ),
            ObservationNode(id = a + "btn_records_list", clickable = true),
            ObservationNode(id = a + "btn_settings", clickable = true),
        )

        private val permissionAsk = screen(
            permission,
            ObservationNode(id = "com.android.permissioncontroller:id/grant_dialog"),
            ObservationNode(
                id = "com.android.permissioncontroller:id/permission_message",
                text = "Allow Audio Recorder to send you notifications?",
            ),
            ObservationNode(
                ref = "deny",
                type = "Button",
                id = "com.android.permissioncontroller:id/permission_deny_button",
                text = "Don\u2019t allow",
                clickable = true,
                bounds = listOf(133, 1388, 947, 1535),
            ),
        )

        private val recording = screen(
            pkg,
            ObservationNode(
                ref = "stop",
                type = "ImageButton",
                id = a + "btn_record_stop",
                clickable = true,
                bounds = listOf(671, 2113, 813, 2255),
            ),
            ObservationNode(id = a + "btn_record_delete", clickable = true),
            ObservationNode(id = a + "txt_name", text = "Recording\u2026"),
            ObservationNode(id = a + "txt_record_info", text = "0.15 Mb, M4a, 44.1kHz"),
        )

        private fun saveDialog(name: String) = screen(
            pkg,
            ObservationNode(id = a + "dialog_title", text = "New name"),
            ObservationNode(
                ref = "input",
                type = "EditText",
                id = a + "input_name",
                text = name,
                clickable = true,
                focused = true,
                bounds = listOf(123, 681, 957, 799),
            ),
            ObservationNode(
                ref = "save",
                type = "Button",
                id = a + "dialog_positive_btn",
                text = "Save",
                clickable = true,
                bounds = listOf(705, 936, 936, 1062),
            ),
        )

        private val saved = screen(
            pkg,
            ObservationNode(id = a + "txt_name", text = fileName.ifBlank { "Record-1" }),
            ObservationNode(ref = "play", id = a + "btn_play", clickable = true),
            ObservationNode(
                ref = "record",
                id = a + "btn_record",
                clickable = true,
                bounds = listOf(429, 2074, 650, 2295),
            ),
            ObservationNode(id = a + "btn_records_list", clickable = true),
        )

        private val screens = listOf(
            screen("com.android.launcher", ObservationNode(text = "Home")),
            welcome,
            setup,
            main,
            permissionAsk,
            recording,
            saveDialog("Record-1"),
            saveDialog(fileName),
            saved,
        )

        override suspend fun observe(): Observation = screens[index]

        override suspend fun tap(ref: String?, x: Int?, y: Int?) {
            taps += ref.orEmpty()
            when {
                index == 1 && ref == "get-started" -> index = 2
                index == 2 && ref == "apply" -> index = 3
                index == 3 && ref == "record" -> index = 4
                index == 4 && ref == "deny" -> index = 5
                index == 5 && ref == "stop" -> index = 6
                index == 6 && ref == "save" -> index = 8
                index == 7 && ref == "save" -> index = 8
            }
        }

        override suspend fun type(text: String, ref: String?) {
            typed += text to ref
            if (index == 6 && fileName.isNotBlank() && text == fileName) index = 7
        }

        override suspend fun swipe(fromX: Int, fromY: Int, toX: Int, toY: Int, velocity: Int) = Unit
        override suspend fun pressBack() = Unit
        override suspend fun pressHome() = Unit

        override suspend fun launch(packageName: String) {
            if (packageName == pkg) index = 1
        }

        override suspend fun stop(packageName: String) = Unit
        override suspend fun foreground(): String = screens[index].app
        override suspend fun screenshot(): ByteArray? = null
        override suspend fun apps(): List<InstalledApp> = emptyList()
    }

    @Test
    fun `the planner hands audio recorder missions to the audiorecorder anchor`() = runBlocking {
        val anchor = AnchorCatalog.load(listOf("audiorecorder")).single()
        val cases = listOf(
            Pair("Record an audio clip using Audio Recorder app and save it.", ""),
            Pair(
                "Record an audio clip and save it with name \"presentation_fGwr.m4a\" using Audio Recorder app.",
                "presentation_fGwr.m4a",
            ),
        )
        for ((goal, fileName) in cases) {
            val device = AudioRecorderDevice(fileName)
            val harness = Harness(device, listOf(anchor))
            val planner = StepPlanner { _, results, _ ->
                when (results.size) {
                    0 -> com.hopa.agent.plan.PlanDecision(
                        PlannedStep.Anchor(app = "audiorecorder", mission = goal),
                    )
                    else -> com.hopa.agent.plan.PlanDecision(PlannedStep.Done("done"))
                }
            }

            val outcome = harness.orchestrator(planner = planner).run(
                harness.request(goal),
                MissionPlan(goal = goal, steps = emptyList()),
            )

            assertNull(outcome.error, goal)
            assertEquals(1, outcome.steps.size, goal)
            assertEquals("SUCCESS", outcome.steps[0].status, goal)
            assertEquals(listOf("get-started", "apply", "record", "deny", "stop", "save"), device.taps, goal)
            assertEquals(if (fileName.isBlank()) emptyList() else listOf(fileName), device.typed.map { it.first }, goal)
            assertEquals(setOf("anchors"), outcome.stepSources.values.toSet(), goal)
            assertTrue(harness.modelGoals.isEmpty(), "$goal model ran: ${harness.modelGoals}")
            assertTrue(outcome.answer.contains("Recording saved"), "$goal answer=${outcome.answer}")
        }
    }

    /** The Android Files screens of a move-file run (source -> picker -> destination). */
    private inner class FilesMoveDevice : DevicePort {
        private val pkg = "com.google.android.documentsui"
        private val f = "com.google.android.documentsui:id/"
        private var index = 0
        val taps = mutableListOf<String>()

        private fun rootsButton() = ObservationNode(
            ref = "roots",
            type = "Button",
            description = "Show roots",
            clickable = true,
            bounds = listOf(0, 128, 147, 254),
        )

        private fun row(ref: String, name: String) = ObservationNode(
            ref = ref,
            type = "LinearLayout",
            id = f + "item_root",
            clickable = true,
            bounds = listOf(64, 678, 529, 805),
            children = listOf(
                ObservationNode(id = "android:id/title", text = name),
            ),
        )

        private fun pickerButtons() = arrayOf(
            ObservationNode(
                ref = "cancel",
                type = "Button",
                id = "android:id/button2",
                text = "CANCEL",
                clickable = true,
            ),
            ObservationNode(id = f + "pick_button_overlay", clickable = true),
            ObservationNode(
                ref = "move",
                type = "Button",
                id = "android:id/button1",
                text = "MOVE",
                clickable = true,
            ),
        )

        private val downloads = screen(
            pkg,
            ObservationNode(id = f + "dir_list"),
            ObservationNode(id = f + "breadcrumb_text", text = "Downloads"),
            ObservationNode(id = f + "header_title", text = "Files in Downloads"),
            rootsButton(),
        )

        private val roots = screen(
            pkg,
            ObservationNode(id = f + "drawer_roots"),
            ObservationNode(id = f + "roots_list"),
            ObservationNode(
                ref = "storage",
                type = "LinearLayout",
                clickable = true,
                bounds = listOf(0, 1245, 735, 1350),
                children = listOf(ObservationNode(id = "android:id/title", text = "sdk_gphone64_x86_64")),
            ),
        )

        private val storage = screen(
            pkg,
            ObservationNode(id = f + "dir_list"),
            ObservationNode(id = f + "breadcrumb_text", text = "sdk_gphone64_x86_64"),
            ObservationNode(id = f + "header_title", text = "Files on sdk_gphone64_x86_64"),
            row("source-row", "Podcasts"),
            row("dest-row", "DCIM"),
        )

        private val source = screen(
            pkg,
            ObservationNode(id = f + "dir_list"),
            ObservationNode(id = f + "breadcrumb_text", text = "sdk_gphone64_x86_64"),
            ObservationNode(id = f + "header_title", text = "Files in Podcasts"),
            row("file-row", "holiday_photos.jpg"),
            rootsButton(),
        )

        private val selected = screen(
            pkg,
            ObservationNode(id = f + "action_mode_bar"),
            ObservationNode(id = f + "action_menu_delete"),
            ObservationNode(id = f + "icon_check"),
            ObservationNode(id = f + "action_bar_title", text = "1 selected"),
            ObservationNode(id = f + "dir_list"),
        )

        private val menu = screen(
            pkg,
            ObservationNode(
                ref = "copy-to",
                type = "LinearLayout",
                clickable = true,
                children = listOf(ObservationNode(id = f + "title", text = "Copy to\u2026")),
            ),
            ObservationNode(
                ref = "move-to",
                type = "LinearLayout",
                clickable = true,
                children = listOf(ObservationNode(id = f + "title", text = "Move to\u2026")),
            ),
        )

        private fun pickerFolder(header: String, folder: ObservationNode?) = screen(
            pkg,
            ObservationNode(id = f + "dir_list"),
            ObservationNode(id = f + "breadcrumb_text", text = header.removePrefix("Files in ")),
            ObservationNode(id = f + "header_title", text = header),
            *if (folder == null) emptyArray() else arrayOf(folder),
            rootsButton(),
            *pickerButtons(),
        )

        private val pickerRoots = screen(
            pkg,
            ObservationNode(id = f + "drawer_roots"),
            ObservationNode(id = f + "roots_list"),
            ObservationNode(
                ref = "picker-storage",
                type = "LinearLayout",
                clickable = true,
                bounds = listOf(0, 254, 735, 620),
                children = listOf(ObservationNode(id = "android:id/title", text = "sdk_gphone64_x86_64")),
            ),
            *pickerButtons(),
        )

        private val pickerStorage = screen(
            pkg,
            ObservationNode(id = f + "dir_list"),
            ObservationNode(id = f + "breadcrumb_text", text = "sdk_gphone64_x86_64"),
            ObservationNode(id = f + "header_title", text = "Files on sdk_gphone64_x86_64"),
            row("picker-dest", "DCIM"),
            *pickerButtons(),
        )

        private val sourceAfter = screen(
            pkg,
            ObservationNode(id = f + "dir_list"),
            ObservationNode(id = f + "breadcrumb_text", text = "sdk_gphone64_x86_64"),
            ObservationNode(id = f + "header_title", text = "Files in Podcasts"),
            rootsButton(),
        )

        private val destination = screen(
            pkg,
            ObservationNode(id = f + "dir_list"),
            ObservationNode(id = f + "breadcrumb_text", text = "DCIM"),
            ObservationNode(id = f + "header_title", text = "Files in DCIM"),
            row("dest-file", "holiday_photos.jpg"),
            rootsButton(),
        )

        private val screens = listOf(
            screen("com.android.launcher", ObservationNode(text = "Home")),
            downloads,
            roots,
            storage,
            source,
            selected,
            menu,
            pickerFolder("Files in Downloads", null),
            pickerRoots,
            pickerStorage,
            pickerFolder("Files in DCIM", null),
            sourceAfter,
            roots,
            storage,
            destination,
        )

        override suspend fun observe(): Observation = screens[index]

        override suspend fun tap(ref: String?, x: Int?, y: Int?) {
            taps += if (ref != null) ref else "point:$x,$y"
            when {
                index == 1 && ref == "roots" -> index = 2
                index == 2 && ref == "storage" -> index = 3
                index == 3 && ref == "source-row" -> index = 4
                index == 4 && ref == "file-row" -> index = 5
                index == 5 && ref == null && x == 1017 && y == 191 -> index = 6
                index == 6 && ref == "move-to" -> index = 7
                index == 7 && ref == "roots" -> index = 8
                index == 8 && ref == "picker-storage" -> index = 9
                index == 9 && ref == "picker-dest" -> index = 10
                index == 10 && ref == "move" -> index = 11
                index == 11 && ref == "roots" -> index = 12
                index == 12 && ref == "storage" -> index = 13
                index == 13 && ref == "dest-row" -> index = 14
            }
        }

        override suspend fun type(text: String, ref: String?) = Unit
        override suspend fun swipe(fromX: Int, fromY: Int, toX: Int, toY: Int, velocity: Int) = Unit
        override suspend fun pressBack() = Unit
        override suspend fun pressHome() = Unit

        override suspend fun launch(packageName: String) {
            if (packageName == pkg) index = 1
        }

        override suspend fun stop(packageName: String) = Unit
        override suspend fun foreground(): String = screens[index].app
        override suspend fun screenshot(): ByteArray? = null
        override suspend fun apps(): List<InstalledApp> = emptyList()
    }

    @Test
    fun `the planner hands a files move mission to the files anchor`() = runBlocking {
        val files = AnchorCatalog.load(listOf("files")).single()
        val device = FilesMoveDevice()
        val harness = Harness(device, listOf(files))
        val goal = "Move the file holiday_photos.jpg from Podcasts within the sdk_gphone_x86_64 storage area " +
            "to the DCIM within the same sdk_gphone_x86_64 storage area in the Android filesystem."
        val planner = StepPlanner { _, results, _ ->
            when (results.size) {
                0 -> com.hopa.agent.plan.PlanDecision(
                    PlannedStep.Anchor(app = "files", mission = goal),
                )
                else -> com.hopa.agent.plan.PlanDecision(PlannedStep.Done("done"))
            }
        }

        val outcome = harness.orchestrator(planner = planner).run(
            harness.request(goal),
            MissionPlan(goal = goal, steps = emptyList()),
        )

        assertNull(outcome.error)
        assertEquals(1, outcome.steps.size)
        assertEquals("SUCCESS", outcome.steps[0].status)
        assertEquals(
            listOf(
                "roots",
                "storage",
                "source-row",
                "file-row",
                "point:1017,191",
                "move-to",
                "roots",
                "picker-storage",
                "picker-dest",
                "move",
                "roots",
                "storage",
                "dest-row",
            ),
            device.taps,
        )
        assertEquals(setOf("anchors"), outcome.stepSources.values.toSet())
        assertTrue(harness.modelGoals.isEmpty(), "the model loop ran: ${harness.modelGoals}")
        assertTrue(outcome.answer.contains("Destination folder list"), outcome.answer)
    }
}
