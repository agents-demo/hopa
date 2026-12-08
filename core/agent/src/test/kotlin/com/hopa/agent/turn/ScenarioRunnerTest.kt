package com.hopa.agent.turn

import com.hopa.agent.action.ActionExecutor
import com.hopa.agent.action.ApprovalPolicy
import com.hopa.agent.plan.MissionPlan
import com.hopa.agent.plan.MissionPlanStep
import com.hopa.catalog.data.ApprovalPolicyData
import com.hopa.catalog.store.CatalogSnapshot
import com.hopa.contracts.approval.ApprovalGateway
import com.hopa.contracts.approval.ApprovalRequest
import com.hopa.contracts.ports.Clock
import com.hopa.contracts.ports.DevicePort
import com.hopa.contracts.ports.InstalledApp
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
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.LocalDate

/**
 * The scenario orchestration (ADR-0037): two miniature anchor apps chained
 * by a `<result:<app>.<slot>>` placeholder - the first step's finished screen
 * carries an ETA, the second step's mission uses it. The outward question and
 * the missing-value stop are covered through the real Gmail anchor data.
 */
class ScenarioRunnerTest {
    private companion object {
        const val TEST = "com.hopa.test"
        const val TEST2 = "com.hopa.test2"
    }

    private class FakeClock : Clock {
        override fun nowMillis(): Long = 1_000L
        override suspend fun sleep(millis: Long) = Unit
    }

    private object AlwaysApprove : ApprovalGateway {
        override suspend fun approve(request: ApprovalRequest): Boolean = true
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
                fields = mapOf("eta" to Selector(by = "text", value = "ETA:", match = "prefix")),
            )
        } else {
            null
        },
    )

    private fun chainDevice(): ScriptedDevice = ScriptedDevice(
        listOf(
            screen("com.android.launcher", button("b1", "GO"), ObservationNode(text = "START")),
            screen(TEST, button("b1", "GO"), ObservationNode(text = "START")),
            screen(TEST, button("b2", "DONE"), ObservationNode(text = "MID")),
            screen(TEST, ObservationNode(text = "FINAL"), ObservationNode(text = "ETA: 42 min")),
            screen(TEST2, button("c1", "GO"), ObservationNode(text = "START")),
            screen(TEST2, button("c2", "DONE"), ObservationNode(text = "MID")),
            screen(TEST2, ObservationNode(text = "FINAL")),
        ),
    )

    private class Harness(
        val device: ScriptedDevice,
        val anchors: List<AnchorApp>,
        val asker: suspend (String, List<String>) -> String? = { _, _ -> null },
    ) {
        val recorder = InMemoryRunRecorder()
        val clock = FakeClock()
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
            approval = AlwaysApprove,
            recorder = recorder,
            factory = RunRecordFactory(clock),
            clock = clock,
        )

        fun runner(ask: suspend (String, List<String>) -> String? = asker) = ScenarioRunner(
            anchors = anchors,
            executorFor = { executor },
            recorder = recorder,
            clock = clock,
            knowledge = { knowledge },
            now = LocalDate.of(2026, 12, 8),
            ask = ask,
        )

        fun request(): TurnRequest = TurnRequest(
            goal = "goal",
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

        val outcome = harness.runner().run(harness.request(), plan)

        assertTrue(outcome.error == null, "error=${outcome.error}")
        assertEquals(listOf(TEST, TEST2), harness.device.launches)
        assertEquals(listOf("b1", "b2", "c1", "c2"), harness.device.taps)
        assertEquals(2, outcome.steps.size)
        assertEquals("SUCCESS", outcome.steps[0].status)
        assertEquals("SUCCESS", outcome.steps[1].status)
        assertEquals("ETA: 42 min", outcome.collected["eta"])
        assertTrue(outcome.answer.contains("ETA: 42 min"), outcome.answer)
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

        val outcome = harness.runner().run(harness.request(), plan)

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

        val outcome = harness.runner().run(harness.request(), plan)

        assertNotNull(outcome.error)
        assertTrue(harness.device.taps.isEmpty())
        assertTrue(harness.device.launches.isEmpty())
    }

    @Test
    fun `an unanswered send question stops the scenario without executing`() = runBlocking {
        // The real Gmail anchor without its Sent proof reaches the draft and
        // asks before the Send transition; a null answer must stop the step.
        val gmail = AnchorCatalog.load(listOf("gmail")).single().copy(verifySend = null)
        val device = ScriptedDevice(
            listOf(
                draft(gmail.packageName, app = ""),
                draft(gmail.packageName, app = gmail.packageName),
            ),
        )
        val harness = Harness(device, listOf(gmail))

        val outcome = harness.runner { _, _ -> null }.run(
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

        assertNotNull(outcome.error)
        assertEquals("NEEDS_USER", outcome.steps[0].status)
        assertFalse(device.taps.any { it == "send" })
        assertTrue(outcome.answer.contains("without an answer nothing was done"), outcome.answer)
    }

    @Test
    fun `a Yes answer sends exactly once through the anchor store`() = runBlocking {
        val gmail = AnchorCatalog.load(listOf("gmail")).single().copy(verifySend = null)
        val device = ScriptedDevice(
            listOf(
                draft(gmail.packageName, app = ""),
                draft(gmail.packageName, app = gmail.packageName),
            ),
        )
        val harness = Harness(device, listOf(gmail))
        val asked = mutableListOf<String>()

        val outcome = harness.runner { question, options ->
            asked += question
            options.first()
        }.run(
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

        assertEquals(1, asked.size)
        assertTrue(asked[0].contains("Send the email to a@b.com"), asked[0])
        // The approved Send tap ran exactly once; without the Sent proof the
        // step stays honest (never claimed sent).
        assertEquals(listOf("send"), device.taps)
        assertEquals("FAILED", outcome.steps[0].status)
        assertFalse(outcome.answer.contains("is in Sent"), outcome.answer)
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
}
