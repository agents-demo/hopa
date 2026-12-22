package com.hopa.agent.turn

import com.hopa.agent.action.ActionExecutor
import com.hopa.agent.action.ApprovalPolicy
import com.hopa.agent.decision.StepPolicy
import com.hopa.agent.plan.PlanDecision
import com.hopa.agent.plan.PlannedStep
import com.hopa.agent.plan.SingleAppTaskBreaker
import com.hopa.agent.plan.StepPlanner
import com.hopa.catalog.data.ApprovalPolicyData
import com.hopa.catalog.store.CatalogSnapshot
import com.hopa.contracts.approval.ApprovalGateway
import com.hopa.contracts.approval.ApprovalRequest
import com.hopa.contracts.model.ModelPort
import com.hopa.contracts.model.ModelReply
import com.hopa.contracts.model.ModelRequest
import com.hopa.contracts.model.ModelUsage
import com.hopa.contracts.ports.Clock
import com.hopa.contracts.ports.DevicePort
import com.hopa.contracts.ports.InstalledApp
import com.hopa.contracts.ports.SystemPort
import com.hopa.contracts.wire.Observation
import com.hopa.contracts.wire.ObservationNode
import com.hopa.contracts.wire.ScreenSize
import com.hopa.decision.anchor.AnchorCatalog
import com.hopa.decision.task.AppTaskTool
import com.hopa.runlog.record.RunRecordFactory
import com.hopa.runlog.store.InMemoryRunRecorder
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * End to end single-app turn (ADR-0037, revised): the model break prompt
 * returns `{app, task, arguments}`; the one-app tool reads the JSON catalog
 * (Maps search -> deeplink) and the anchor verifies the landing state. All
 * actions still go through ActionExecutor.
 */
class SingleAppTaskTurnTest {
    private companion object {
        const val MAPS = "com.google.android.apps.maps"
        const val LAUNCHER = "com.android.launcher"
    }

    private class FakeClock : Clock {
        override fun nowMillis(): Long = 1_000L
        override suspend fun sleep(millis: Long) = Unit
    }

    private object AlwaysApprove : ApprovalGateway {
        override suspend fun approve(request: ApprovalRequest): Boolean = true
    }

    private class ScriptedModel(private val reply: String) : ModelPort {
        var calls = 0
            private set

        override suspend fun complete(request: ModelRequest): ModelReply {
            calls += 1
            return ModelReply(reply, ModelUsage(totalTokens = 11))
        }
    }

    private class ScriptedSteps : StepPolicy {
        override suspend fun next(request: ModelRequest): ModelReply =
            error("the general model must not be called for a single-app task")
    }

    private class MapDevice(private val screens: List<Observation>) : DevicePort {
        var index = 0
        val launched = mutableListOf<String>()

        override suspend fun observe(): Observation = screens[index.coerceAtMost(screens.lastIndex)]
        override suspend fun tap(ref: String?, x: Int?, y: Int?) = Unit
        override suspend fun type(text: String, ref: String?) = Unit
        override suspend fun swipe(fromX: Int, fromY: Int, toX: Int, toY: Int, velocity: Int) = Unit
        override suspend fun pressBack() = Unit
        override suspend fun pressHome() = Unit
        override suspend fun launch(packageName: String) {
            launched += packageName
            if (packageName == MAPS) index = 1
        }

        override suspend fun stop(packageName: String) = Unit
        override suspend fun foreground(): String = observe().app
        override suspend fun screenshot(): ByteArray? = null
        override suspend fun apps(): List<InstalledApp> = emptyList()
    }

    private fun screen(app: String, vararg nodes: ObservationNode) = Observation(
        id = "obs-${nodes.size}",
        timestamp = 1L,
        screenSize = ScreenSize(width = 1080, height = 2400),
        app = app,
        tree = ObservationNode(type = "root", children = nodes.toList()),
    )

    private fun mapsHome() = screen(
        MAPS,
        ObservationNode(
            ref = "e1",
            id = "$MAPS:id/explore_tab_strip_button",
            text = "Explore",
            clickable = true,
        ),
        ObservationNode(ref = "e2", id = "$MAPS:id/search_omnibox_text_box", text = "Search here"),
    )

    private fun mapsResults() = screen(
        MAPS,
        ObservationNode(ref = "r1", id = "$MAPS:id/search_list_layout"),
        ObservationNode(
            ref = "r2",
            description = "More filters",
            text = "More filters",
            clickable = true,
        ),
    )

    @Test
    fun `the break prompt hands a structured task to the tool which opens the deeplink`() = runBlocking {
        val device = MapDevice(
            listOf(
                screen(LAUNCHER, ObservationNode(ref = "l1", text = "Home")),
                mapsHome(),
                mapsResults(),
            ),
        )
        val recorder = InMemoryRunRecorder()
        val clock = FakeClock()
        val opened = mutableListOf<String>()
        val system = object : SystemPort {
            override suspend fun setAlarm(hour: Int, minute: Int, label: String) = Unit
            override suspend fun setTimer(seconds: Int, label: String) = Unit
            override suspend fun addEvent(
                title: String,
                startMillis: Long,
                endMillis: Long,
                description: String,
                appPackage: String,
            ) = Unit
            override suspend fun openLink(url: String) {
                opened += url
                device.index = 2
            }

            override suspend fun share(text: String) = Unit
            override suspend fun sendMessage(target: String, text: String) = Unit
            override suspend fun call(number: String) = Unit
            override suspend fun delete(query: String) = Unit
            override suspend fun uninstall(packageName: String) = Unit
        }
        val executor = ActionExecutor(
            device = device,
            browser = null,
            system = system,
            sandbox = null,
            policy = { ApprovalPolicy() },
            approval = AlwaysApprove,
            recorder = recorder,
            factory = RunRecordFactory(clock),
            clock = clock,
        )
        val tool = AppTaskTool()
        val model = ScriptedModel(
            """{"app":"maps","task":"search","arguments":{"query":"coffee near me"}}""",
        )
        val knowledge = CatalogSnapshot(
            version = "test",
            catalog = emptyList(),
            sites = emptyList(),
            approval = ApprovalPolicyData,
            promptRules = emptyList(),
        )
        val runner = TurnRunner(
            steps = ScriptedSteps(),
            executorFor = { executor },
            recorder = recorder,
            clock = clock,
            knowledge = { knowledge },
            anchors = AnchorCatalog.load(listOf("maps")),
            taskBreaker = SingleAppTaskBreaker(model, tool),
            taskTool = tool,
        )
        val request = TurnRequest(
            goal = "search for coffee near me on Maps",
            device = device,
            runId = "run-single",
            traceId = "trace-single",
            platform = "android",
            surfaceName = "accessibility",
        )

        val outcome = runner.run(request)

        assertEquals(TurnSource.SCENARIO, outcome.source)
        assertNull(outcome.error, outcome.answer)
        assertEquals(
            listOf(
                "https://www.google.com/maps/search/?api=1&query=coffee%20near%20me",
            ),
            opened,
        )
        assertEquals(listOf("ui.launch", "system.openLink"), outcome.records.map { it.action.kind })
        assertEquals(11, outcome.usage.totalTokens)
        assertTrue(outcome.answer.contains("Done"), outcome.answer)
    }

    @Test
    fun `a wired planner owns planning instead of the single-app break prompt`() = runBlocking {
        val device = MapDevice(
            listOf(screen(LAUNCHER, ObservationNode(ref = "l1", text = "Home"))),
        )
        val recorder = InMemoryRunRecorder()
        val clock = FakeClock()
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
        val tool = AppTaskTool()
        val breakerModel = ScriptedModel(
            """{"app":"camera","task":"take_photo","arguments":{}}""",
        )
        var plannerCalls = 0
        val planner = StepPlanner { _, results, _ ->
            plannerCalls += 1
            if (results.isEmpty()) {
                PlanDecision(PlannedStep.Model("take a photo and send picture to yoni"))
            } else {
                PlanDecision(PlannedStep.Done("planned by the orchestrator"))
            }
        }
        val knowledge = CatalogSnapshot(
            version = "test",
            catalog = emptyList(),
            sites = emptyList(),
            approval = ApprovalPolicyData,
            promptRules = emptyList(),
        )
        val steps = object : StepPolicy {
            override suspend fun next(request: ModelRequest): ModelReply = ModelReply(
                """{"say":"planned by the orchestrator","done":true,"needUser":false}""",
                ModelUsage(totalTokens = 1),
            )
        }
        val runner = TurnRunner(
            steps = steps,
            executorFor = { executor },
            recorder = recorder,
            clock = clock,
            knowledge = { knowledge },
            anchors = AnchorCatalog.load() + AnchorCatalog.load(listOf("camera")),
            planner = planner,
            taskBreaker = SingleAppTaskBreaker(breakerModel, tool),
            taskTool = tool,
        )
        val request = TurnRequest(
            goal = "make a photo and send picture to yoni",
            device = device,
            runId = "run-planner",
            traceId = "trace-planner",
            platform = "android",
            surfaceName = "accessibility",
        )

        val outcome = runner.run(request)

        assertEquals(0, breakerModel.calls)
        assertEquals(2, plannerCalls)
        assertEquals(TurnSource.SCENARIO, outcome.source)
        assertTrue(outcome.answer.contains("planned by the orchestrator"), outcome.answer)
    }
}
