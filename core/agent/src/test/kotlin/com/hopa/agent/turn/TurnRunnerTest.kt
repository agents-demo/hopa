package com.hopa.agent.turn

import com.hopa.agent.action.ActionExecutor
import com.hopa.agent.action.ApprovalPolicy
import com.hopa.agent.decision.DecisionRuntime
import com.hopa.agent.decision.StepPolicy
import com.hopa.agent.goal.Checkpoint
import com.hopa.agent.plan.PlanSource
import com.hopa.agent.plan.PlannedStep
import com.hopa.agent.plan.StepPlanner
import com.hopa.agent.recipe.RecipeStore
import com.hopa.catalog.data.ApprovalPolicyData
import com.hopa.catalog.store.CatalogSnapshot
import com.hopa.contracts.approval.ApprovalGateway
import com.hopa.contracts.approval.ApprovalRequest
import com.hopa.contracts.error.ErrorCodes
import com.hopa.contracts.model.ModelReply
import com.hopa.contracts.model.ModelRequest
import com.hopa.contracts.model.ModelUsage
import com.hopa.contracts.ports.Clock
import com.hopa.contracts.ports.DevicePort
import com.hopa.contracts.ports.InstalledApp
import com.hopa.contracts.testing.FakeApproval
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
import com.hopa.decision.DecisionRun
import com.hopa.decision.LatencyClass
import com.hopa.decision.LayerDecision
import com.hopa.decision.LayerMetadata
import com.hopa.decision.LayerStatus
import com.hopa.decision.Verb
import com.hopa.decision.anchor.AnchorApp
import com.hopa.decision.anchor.AnchorCatalog
import com.hopa.decision.classifier.IntentClassifier
import com.hopa.decision.graph.GraphCatalog
import com.hopa.decision.graph.HandGraphSource
import com.hopa.runlog.record.RunRecordFactory
import com.hopa.runlog.store.InMemoryRunRecorder
import com.hopa.runlog.trail.DecisionEntry
import com.hopa.runlog.trail.DecisionPoint
import com.hopa.runlog.trail.InMemoryDecisionTrail
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

private const val SETTINGS = "com.android.settings"

class TurnRunnerTest {
    @TempDir
    lateinit var folder: File

    // ── Fakes ─────────────────────────────────────────────────────────────────

    private class FakeClock : Clock {
        override fun nowMillis(): Long = 1_000L

        override suspend fun sleep(millis: Long) = Unit
    }

    private class FakeGraph(
        private val steps: List<com.hopa.decision.graph.GraphStep>,
        private val planned: com.hopa.decision.graph.GraphTarget? = null,
    ) : com.hopa.decision.graph.GraphStepSource {
        private var index = 0

        override fun next(observation: Observation, goal: String): com.hopa.decision.graph.GraphStep? {
            return steps.getOrNull(index++)
        }

        override fun target(goal: String): com.hopa.decision.graph.GraphTarget? = planned
    }

    private class ScriptedPolicy(private val replies: List<String>) : StepPolicy {
        var calls: Int = 0
            private set
        val requests = mutableListOf<ModelRequest>()

        override suspend fun next(request: ModelRequest): ModelReply {
            check(replies.isNotEmpty()) { "the model must not be called in this test" }
            requests += request
            val text = replies[minOf(calls, replies.lastIndex)]
            calls += 1
            return ModelReply(text, ModelUsage(totalTokens = 5))
        }
    }

    /** A local provider that is down, not one that answers badly. */
    private class FailingPolicy : StepPolicy {
        var calls: Int = 0
            private set

        override suspend fun next(request: ModelRequest): ModelReply {
            calls += 1
            throw java.io.IOException("the local model is down")
        }
    }

    /** A provider that never answers inside the turn's deadline. */
    private class SlowPolicy : StepPolicy {
        override suspend fun next(request: ModelRequest): ModelReply {
            delay(10_000)
            return ModelReply("", ModelUsage())
        }
    }

    private object AlwaysApprove : ApprovalGateway {
        override suspend fun approve(request: ApprovalRequest): Boolean = true
    }

    private class FakeDevice(screens: List<Observation>) : DevicePort {
        private val screens = screens
        private var index = 0

        var observed: Int = 0
            private set
        val taps = mutableListOf<String>()
        val launches = mutableListOf<String>()

        override suspend fun observe(): Observation {
            observed += 1
            return screens[index.coerceAtMost(screens.lastIndex)]
        }

        override suspend fun tap(ref: String?, x: Int?, y: Int?) {
            taps += ref ?: "$x,$y"
            advance()
        }

        override suspend fun type(text: String, ref: String?) = advance()

        override suspend fun swipe(fromX: Int, fromY: Int, toX: Int, toY: Int, velocity: Int) = advance()

        override suspend fun pressBack() = advance()

        override suspend fun pressHome() = advance()

        override suspend fun launch(packageName: String) {
            launches += packageName
        }

        override suspend fun stop(packageName: String) = Unit

        override suspend fun foreground(): String = SETTINGS

        override suspend fun screenshot(): ByteArray? = null

        override suspend fun apps(): List<InstalledApp> = emptyList()

        private fun advance() {
            if (index < screens.lastIndex) {
                index += 1
            }
        }
    }

    private class Harness(
        screens: List<Observation>,
        replies: List<String> = emptyList(),
        fallbackReplies: List<String>? = null,
        plan: List<String>? = null,
        store: RecipeStore? = null,
        commands: Boolean = false,
        anchors: List<AnchorApp> = emptyList(),
        decisions: com.hopa.agent.decision.DecisionRuntime? = null,
        graphs: com.hopa.decision.graph.GraphStepSource? = null,
        failingModel: Boolean = false,
        slowModel: Boolean = false,
        approval: ApprovalGateway = AlwaysApprove,
        val trail: InMemoryDecisionTrail = InMemoryDecisionTrail(),
        planner: StepPlanner? = null,
    ) {
        val device = FakeDevice(screens)
        val policy = ScriptedPolicy(replies)
        val failing = FailingPolicy()
        val slow = SlowPolicy()
        val fallback = fallbackReplies?.let { ScriptedPolicy(it) }
        private val knowledge = CatalogSnapshot(
            version = "test",
            catalog = emptyList(),
            sites = emptyList(),
            approval = ApprovalPolicyData,
            promptRules = emptyList(),
        )
        private val clock = FakeClock()
        private val recorder = InMemoryRunRecorder()
        private val executor = ActionExecutor(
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
        val runner = TurnRunner(
            steps = when {
                failingModel -> failing
                slowModel -> slow
                else -> policy
            },
            fallbackSteps = fallback,
            executorFor = { executor },
            recorder = recorder,
            clock = clock,
            recipes = store,
            plans = plan?.let { planned -> PlanSource { planned } },
            knowledge = { knowledge },
            commands = if (commands) IntentClassifier() else null,
            decisions = decisions,
            graphs = graphs,
            anchors = anchors,
            planner = planner,
            trail = trail,
        )

        fun request(
            goal: String,
            planFirst: Boolean = false,
            planApproved: Boolean = false,
            checkpoints: List<Checkpoint> = emptyList(),
            surfaceAvailable: Boolean = true,
            surfaceError: String = "",
            cloudFallback: Boolean = false,
            screenCharLimit: Int = 0,
        ): TurnRequest = TurnRequest(
            goal = goal,
            device = device,
            runId = "run-1",
            traceId = "trace-1",
            installedApps = listOf(InstalledApp(SETTINGS, "Settings")),
            platform = "android",
            surfaceName = "accessibility",
            checkpoints = checkpoints,
            planFirst = planFirst,
            planApproved = planApproved,
            surfaceAvailable = surfaceAvailable,
            surfaceError = surfaceError,
            cloudFallback = cloudFallback,
            screenCharLimit = screenCharLimit,
        )
    }

    private fun labelled(text: String): Observation = observation(
        ObservationNode(
            ref = "e1",
            type = "TextView",
            text = text,
            id = "android:id/title",
        ),
    )

    private fun observation(vararg nodes: ObservationNode): Observation = Observation(
        id = "obs-${nodes.joinToString { it.text }}",
        timestamp = 1L,
        screenSize = ScreenSize(width = 1080, height = 2400),
        tree = ObservationNode(type = "root", children = nodes.toList()),
    )

    private fun store(): RecipeStore = RecipeStore(File(folder, "recipes.txt"))

    // ── Tests ─────────────────────────────────────────────────────────────────

    @Test
    fun a_plan_comes_back_before_anything_is_tapped() = runBlocking {
        val harness = Harness(
            screens = listOf(labelled("Settings")),
            plan = listOf("Open Settings", "Tap Connections"),
        )

        val outcome = harness.runner.run(harness.request("Open connections", planFirst = true))

        assertEquals(TurnSource.PLAN, outcome.source)
        assertEquals(listOf("Open Settings", "Tap Connections"), outcome.pendingPlan)
        assertEquals(0, harness.device.observed)
        assertNull(outcome.error)
    }

    @Test
    fun a_plan_gate_with_no_source_says_so_instead_of_running() = runBlocking {
        val harness = Harness(screens = listOf(labelled("Settings")))

        val outcome = harness.runner.run(harness.request("Open connections", planFirst = true))

        assertEquals(TurnSource.PLAN, outcome.source)
        assertTrue(outcome.pendingPlan.isEmpty())
        assertEquals(ErrorCodes.MODEL, outcome.error?.code)
        assertEquals(0, harness.policy.calls)
        assertEquals(0, harness.device.observed)
    }

    @Test
    fun a_goal_the_anchors_cover_skips_the_plan_gate() = runBlocking {
        // The anchors write the steps already; asking the model for a plan of a
        // covered goal would be slower and less predictable (the same rule the
        // hand-written graphs follow). This is the documented fast path.
        val harness = Harness(
            screens = listOf(labelled("Settings")),
            plan = listOf("Open Gmail", "Tap Compose"),
            anchors = AnchorCatalog.load(listOf("gmail")),
        )

        val outcome = harness.runner.run(harness.request("Check my gmail", planFirst = true))

        assertNotEquals(TurnSource.PLAN, outcome.source)
        assertTrue(outcome.pendingPlan.isEmpty())
    }

    @Test
    fun an_unavailable_surface_stops_the_turn_and_the_model_is_not_asked() = runBlocking {
        val harness = Harness(screens = listOf(labelled("Settings")))

        val outcome = harness.runner.run(
            harness.request(
                "Turn on Wi-Fi",
                surfaceAvailable = false,
                surfaceError = "accessibility is off",
            ),
        )

        assertEquals(TurnSource.UNAVAILABLE, outcome.source)
        assertEquals(ErrorCodes.DEVICE, outcome.error?.code)
        assertEquals("accessibility is off", outcome.surfaceError)
        assertEquals(0, harness.policy.calls)
        assertEquals(0, harness.device.observed)
    }

    @Test
    fun a_stored_recipe_runs_without_the_model() = runBlocking {
        val store = store()
        store.save(
            goal = "Turn on Wi-Fi",
            steps = listOf(
                Action(kind = "ui.launch", app = SETTINGS),
                Action(kind = "ui.tap", ref = "e1"),
            ),
            anchors = listOf("", "TextView|text=wi-fi|id=android:id/title"),
        )
        val harness = Harness(screens = listOf(labelled("Wi-Fi")), store = store)

        val outcome = harness.runner.run(harness.request("Turn on Wi-Fi"))

        assertEquals(TurnSource.RECIPE, outcome.source)
        assertEquals(2, outcome.replaySteps.size)
        assertEquals(0, harness.policy.calls)
        assertEquals(listOf(SETTINGS), harness.device.launches)
        assertEquals(listOf("e1"), harness.device.taps)
        assertTrue(outcome.answer.startsWith("Repeated the 2 steps"))
    }

    @Test
    fun a_model_turn_is_answered_and_its_steps_are_saved() = runBlocking {
        val store = store()
        val harness = Harness(
            screens = listOf(labelled("Wi-Fi"), labelled("Wi-Fi on")),
            replies = listOf(
                """{"kind":"ui.tap","ref":"e1"}""",
                """{"say":"Wi-Fi is on.","done":true,"needUser":false}""",
            ),
            store = store,
        )

        val outcome = harness.runner.run(harness.request("Turn on Wi-Fi"))

        assertEquals(TurnSource.MODEL, outcome.source)
        assertEquals("Wi-Fi is on.", outcome.answer)
        assertEquals(1, outcome.executed)
        assertEquals(1, outcome.verified)
        assertTrue(outcome.recipeSaved)
        assertEquals("test", outcome.knowledgeVersion)
        val recipe = store.find("Turn on Wi-Fi")
        assertEquals(1, recipe?.steps?.size)
        assertEquals("TextView|text=wi-fi|id=android:id/title", recipe?.anchorAt(0))
    }

    @Test
    fun an_invalid_step_is_reported_and_nothing_is_saved() = runBlocking {
        val store = store()
        val harness = Harness(
            screens = listOf(labelled("Wi-Fi")),
            replies = listOf("""{"kind":"ui.tap"}"""),
            store = store,
        )

        val outcome = harness.runner.run(harness.request("Tap something"))

        assertEquals(ErrorCodes.SCHEMA, outcome.error?.code)
        assertTrue(outcome.records.isEmpty())
        assertFalse(outcome.recipeSaved)
        assertNull(store.find("Tap something"))
    }

    @Test
    fun a_turn_that_ends_on_a_refusal_is_not_stored_as_a_recipe() = runBlocking {
        val store = store()
        val harness = Harness(
            screens = listOf(labelled("Wi-Fi"), labelled("Checkout")),
            replies = listOf(
                """{"kind":"ui.tap","ref":"e1"}""",
                """{"kind":"payment.checkout","ref":"e1"}""",
            ),
            store = store,
            approval = FakeApproval(allow = false),
        )

        val outcome = harness.runner.run(harness.request("Buy Wi-Fi"))

        assertEquals(2, outcome.records.size)
        assertEquals(ErrorCodes.REFUSED, outcome.records.last().error)
        assertEquals("I did not run that.", outcome.answer)
        assertFalse(outcome.recipeSaved)
        assertNull(store.find("Buy Wi-Fi"))
    }

    @Test
    fun a_met_checkpoint_lets_the_recipe_be_saved() = runBlocking {
        val store = store()
        val harness = Harness(
            screens = listOf(labelled("Wi-Fi"), labelled("Wi-Fi on")),
            replies = listOf(
                """{"kind":"ui.tap","ref":"e1"}""",
                """{"say":"Wi-Fi is on.","done":true,"needUser":false}""",
            ),
            store = store,
        )

        val outcome = harness.runner.run(
            harness.request("Turn on Wi-Fi", checkpoints = listOf(Checkpoint("Wi-Fi on"))),
        )

        assertTrue(outcome.checkpoints?.complete == true)
        assertTrue(outcome.recipeSaved)
    }

    @Test
    fun a_missing_checkpoint_keeps_the_recipe_out_of_the_store() = runBlocking {
        val store = store()
        val harness = Harness(
            screens = listOf(labelled("Wi-Fi"), labelled("Wi-Fi on")),
            replies = listOf(
                """{"kind":"ui.tap","ref":"e1"}""",
                """{"say":"Wi-Fi is on.","done":true,"needUser":false}""",
            ),
            store = store,
        )

        val outcome = harness.runner.run(
            harness.request("Turn on Wi-Fi", checkpoints = listOf(Checkpoint("Bluetooth"))),
        )

        assertFalse(outcome.checkpoints?.complete == true)
        assertFalse(outcome.recipeSaved)
        assertNull(store.find("Turn on Wi-Fi"))
    }

    @Test
    fun a_tap_on_a_label_less_node_is_not_stored_as_a_recipe() = runBlocking {
        val store = store()
        val harness = Harness(
            screens = listOf(
                observation(
                    ObservationNode(ref = "e1", type = "View"),
                    ObservationNode(ref = "e2", type = "TextView", text = "Settings"),
                ),
                observation(
                    ObservationNode(ref = "e1", type = "View"),
                    ObservationNode(ref = "e2", type = "TextView", text = "Settings opened"),
                ),
            ),
            replies = listOf(
                """{"kind":"ui.tap","ref":"e1"}""",
                """{"say":"Opened.","done":true,"needUser":false}""",
            ),
            store = store,
        )

        val outcome = harness.runner.run(harness.request("Open settings"))

        assertEquals(1, outcome.executed)
        assertFalse(outcome.recipeSaved)
        assertNull(store.find("Open settings"))
    }

    @Test
    fun the_classic_model_flow_is_untouched_when_decisions_are_off() = runBlocking {
        val votes = mutableListOf<DecisionRun>()
        val asking = object : DecisionLayer {
            override val metadata = LayerMetadata(
                id = "asking",
                version = "1.0.0",
                latency = LatencyClass.MICRO,
                decidesUpTo = ActionClass.DANGEROUS,
                status = LayerStatus.DEFAULT,
                conformance = ConformanceStatus.PASSED,
                author = "test",
                summary = "asks about everything",
            )

            override suspend fun decide(context: DecisionContext): LayerDecision =
                LayerDecision(Verb.ASK, "always_ask", 0.9, "asking")
        }
        val decisions = DecisionRuntime(
            coordinator = DecisionCoordinator(DecisionRegistry(listOf(asking))),
            mode = { DecisionMode.Off },
            shadow = { false },
            sink = { _, run -> votes += run },
            applies = { true },
        )
        val harness = Harness(
            screens = listOf(labelled("Settings"), labelled("Connections")),
            replies = listOf(
                """{"kind":"ui.tap","ref":"e1"}""",
                """{"say":"Done.","done":true,"needUser":false}""",
            ),
            decisions = decisions,
        )

        val outcome = harness.runner.run(harness.request("Open settings"))

        assertEquals(TurnSource.MODEL, outcome.source)
        assertEquals("Done.", outcome.answer)
        assertEquals(1, outcome.executed)
        assertEquals(listOf("e1"), harness.device.taps)
        assertEquals(0, votes.size)
    }

    @Test
    fun a_canonical_command_runs_without_the_model() = runBlocking {
        val harness = Harness(
            screens = listOf(labelled("Settings")),
            replies = emptyList(),
            commands = true,
        )

        val outcome = harness.runner.run(harness.request("open settings"))

        assertEquals(TurnSource.COMMAND, outcome.source)
        assertEquals(listOf(SETTINGS), harness.device.launches)
        assertEquals("Opened Settings.", outcome.answer)
        assertEquals(0, harness.policy.calls)
        assertEquals(1, outcome.executed)
    }

    @Test
    fun a_known_graph_runs_without_the_model() = runBlocking {
        val step = com.hopa.decision.graph.GraphStep(
            graph = "Settings",
            node = "start",
            action = Action(kind = "ui.launch", app = SETTINGS),
            answer = "Opened Settings.",
            done = true,
        )
        val harness = Harness(
            screens = listOf(labelled("Home")),
            replies = emptyList(),
            graphs = FakeGraph(listOf(step)),
        )

        val outcome = harness.runner.run(harness.request("open settings"))

        assertEquals(TurnSource.GRAPH, outcome.source)
        assertEquals("Opened Settings.", outcome.answer)
        assertEquals(listOf(SETTINGS), harness.device.launches)
        assertEquals(0, harness.policy.calls)
    }

    @Test
    fun a_written_path_goes_before_a_command() = runBlocking {
        val clock = "com.sec.android.app.clockpackage"
        val step = com.hopa.decision.graph.GraphStep(
            graph = "Clock",
            node = "start",
            action = Action(kind = "ui.launch", app = clock),
            answer = "Opened Alarms.",
            done = true,
        )
        val harness = Harness(
            screens = listOf(labelled("Home")),
            replies = emptyList(),
            commands = true,
            graphs = FakeGraph(
                listOf(step),
                com.hopa.decision.graph.GraphTarget(clock, "Clock", completes = true),
            ),
        )

        val request = harness.request("open clock").copy(
            installedApps = listOf(InstalledApp(SETTINGS, "Settings"), InstalledApp(clock, "Clock")),
        )
        val outcome = harness.runner.run(request)

        assertEquals(TurnSource.GRAPH, outcome.source)
        assertEquals(listOf(clock), harness.device.launches)
        assertEquals(0, harness.policy.calls)
    }

    @Test
    fun graph_only_never_answers_with_a_command() = runBlocking {
        val harness = Harness(
            screens = listOf(labelled("Settings")),
            replies = emptyList(),
            commands = true,
            graphs = FakeGraph(emptyList()),
        )

        val outcome = harness.runner.run(
            harness.request("open settings").copy(graphFallback = false),
        )

        assertEquals(TurnSource.GRAPH, outcome.source)
        assertEquals(emptyList<String>(), harness.device.launches)
        assertEquals(0, harness.policy.calls)
    }

    @Test
    fun a_known_graph_skips_the_plan_gate() = runBlocking {
        val step = com.hopa.decision.graph.GraphStep(
            graph = "Settings",
            node = "start",
            action = Action(kind = "ui.launch", app = SETTINGS),
            answer = "Opened Settings.",
            done = true,
        )
        val harness = Harness(
            screens = listOf(labelled("Home")),
            replies = emptyList(),
            plan = listOf("Open Settings", "Tap Connections"),
            graphs = FakeGraph(
                listOf(step),
                com.hopa.decision.graph.GraphTarget(SETTINGS, "Settings", completes = true),
            ),
        )

        val outcome = harness.runner.run(harness.request("open settings", planFirst = true))

        assertEquals(TurnSource.GRAPH, outcome.source)
        assertTrue(outcome.pendingPlan.isEmpty())
        assertEquals(listOf(SETTINGS), harness.device.launches)
    }

    @Test
    fun a_graph_miss_falls_through_to_the_model() = runBlocking {
        val harness = Harness(
            screens = listOf(labelled("Home")),
            replies = listOf("All done."),
            graphs = FakeGraph(emptyList()),
        )

        val outcome = harness.runner.run(harness.request("open settings"))

        assertEquals(TurnSource.MODEL, outcome.source)
        assertEquals(1, harness.policy.calls)
    }

    @Test
    fun graph_only_refuses_a_goal_without_a_written_path() = runBlocking {
        val harness = Harness(
            screens = listOf(labelled("Home")),
            replies = listOf("All done."),
            graphs = FakeGraph(emptyList()),
        )

        val outcome = harness.runner.run(
            harness.request("open settings").copy(graphFallback = false),
        )

        assertEquals(TurnSource.GRAPH, outcome.source)
        assertEquals(0, harness.policy.calls)
        assertEquals(ErrorCodes.BLOCKED, outcome.error?.code)
        assertTrue(outcome.answer.contains("Auto or Model", ignoreCase = true))
    }

    @Test
    fun the_graph_path_can_be_switched_off() = runBlocking {
        val step = com.hopa.decision.graph.GraphStep(
            graph = "Settings",
            node = "start",
            action = Action(kind = "ui.launch", app = SETTINGS),
            answer = "Opened Settings.",
            done = true,
        )
        val harness = Harness(
            screens = listOf(labelled("Home")),
            replies = listOf("All done."),
            graphs = FakeGraph(listOf(step)),
        )

        val outcome = harness.runner.run(harness.request("open settings").copy(useGraphs = false))

        assertEquals(TurnSource.MODEL, outcome.source)
        assertEquals(emptyList<String>(), harness.device.launches)
    }

    @Test
    fun a_canonical_command_skips_the_plan_gate() = runBlocking {
        val harness = Harness(
            screens = listOf(labelled("Settings")),
            replies = emptyList(),
            plan = listOf("Open Settings", "Tap Connections"),
            commands = true,
        )

        val outcome = harness.runner.run(harness.request("open settings", planFirst = true))

        assertEquals(TurnSource.COMMAND, outcome.source)
        assertEquals(listOf(SETTINGS), harness.device.launches)
        assertEquals(0, harness.policy.calls)
        assertTrue(outcome.pendingPlan.isEmpty())
    }

    @Test
    fun an_unrecognized_goal_still_uses_the_model() = runBlocking {
        val harness = Harness(
            screens = listOf(labelled("Settings")),
            replies = listOf("All done."),
            commands = true,
        )

        val outcome = harness.runner.run(harness.request("buy bread"))

        assertEquals(TurnSource.MODEL, outcome.source)
        assertEquals(1, harness.policy.calls)
    }

    @Test
    fun the_command_path_can_be_switched_off() = runBlocking {
        val harness = Harness(
            screens = listOf(labelled("Settings")),
            replies = listOf("All done."),
            commands = true,
        )

        val outcome = harness.runner.run(
            harness.request("open settings").copy(instantCommands = false),
        )

        assertEquals(TurnSource.MODEL, outcome.source)
        assertEquals(1, harness.policy.calls)
    }

    @Test
    fun back_is_a_command_too() = runBlocking {
        val harness = Harness(
            screens = listOf(labelled("Settings")),
            replies = emptyList(),
            commands = true,
        )

        val outcome = harness.runner.run(harness.request("back"))

        assertEquals(TurnSource.COMMAND, outcome.source)
        assertEquals("ui.back", outcome.records.single().action.kind)
    }

    @Test
    fun a_failed_local_model_stays_failed_without_consent() = runBlocking {
        val harness = Harness(
            screens = listOf(labelled("Settings")),
            fallbackReplies = listOf("""{"say":"API answer.","done":true,"needUser":false}"""),
            failingModel = true,
        )

        val outcome = harness.runner.run(harness.request("Open Wi-Fi"))

        assertNotNull(outcome.error)
        assertEquals(1, harness.failing.calls)
        assertEquals(0, harness.fallback!!.calls)
        assertFalse(outcome.answer.contains("API answer"))
    }

    @Test
    fun consent_lets_the_api_finish_a_failed_local_turn() = runBlocking {
        val harness = Harness(
            screens = listOf(labelled("Settings")),
            fallbackReplies = listOf("""{"say":"API answer.","done":true,"needUser":false}"""),
            failingModel = true,
        )

        val outcome = harness.runner.run(harness.request("Open Wi-Fi", cloudFallback = true))

        assertNull(outcome.error)
        assertEquals("API answer.", outcome.answer)
        assertEquals(1, harness.failing.calls)
        assertEquals(1, harness.fallback!!.calls)
        assertEquals(TurnSource.MODEL, outcome.source)
    }

    @Test
    fun a_local_turn_gets_a_bounded_screen() = runBlocking {
        val long = "x".repeat(2_000)
        val harness = Harness(
            screens = listOf(observation(ObservationNode(ref = "e1", type = "TextView", text = long))),
            replies = listOf("""{"say":"Done.","done":true,"needUser":false}"""),
        )

        harness.runner.run(harness.request("Read the screen", screenCharLimit = 200))

        val screen = harness.policy.requests.first().messages
            .first { it.content.contains("SCREEN TRUNCATED") }
        assertTrue(screen.content.length < 400)
    }

    @Test
    fun a_model_turn_names_the_tree_input() = runBlocking {
        val harness = Harness(
            screens = listOf(labelled("Settings")),
            replies = listOf("""{"say":"Done.","done":true,"needUser":false}"""),
        )

        val outcome = harness.runner.run(harness.request("Read the screen"))

        assertEquals("uia-tree", outcome.modelInput)
    }

    private fun scenarioGoal(): String = "Find public transport route from 'Haifa Duchifat 8' to " +
        "'Tel-Aviv Arlozorov 22'. Send the ETA to recipient@example.com"

    @Test
    fun a_goal_with_an_old_template_shape_is_routed_by_the_planner_not_a_template() = runBlocking {
        // The old regex-triggered scenario templates are gone: a prompt that
        // used to match one goes through the configured planner instead.
        var planned = 0
        val planner = StepPlanner { _, _, _ ->
            planned += 1
            com.hopa.agent.plan.PlanDecision(PlannedStep.Done("planned, not templated"))
        }
        val harness = Harness(
            screens = listOf(labelled("Settings")),
            anchors = AnchorCatalog.load(),
            replies = emptyList(),
            planner = planner,
        )

        val outcome = harness.runner.run(harness.request(scenarioGoal()))

        assertEquals(TurnSource.SCENARIO, outcome.source)
        assertEquals(1, planned)
        assertEquals(0, harness.device.launches.size)
        assertEquals(0, harness.policy.calls)
    }

    @Test
    fun a_carried_outward_scenario_still_asks_for_the_plan_first() = runBlocking {
        val plan = com.hopa.agent.plan.MissionPlan(
            goal = scenarioGoal(),
            steps = listOf(
                com.hopa.agent.plan.MissionPlanStep(
                    app = "gmail",
                    kind = "send",
                    mission = "send an email to a@b.com with subject ETA saying 12:30",
                    outward = true,
                ),
            ),
        )
        val harness = Harness(
            screens = listOf(labelled("Settings")),
            anchors = AnchorCatalog.load(),
        )

        val outcome = harness.runner.run(
            harness.request(scenarioGoal()).copy(scenarioPlan = plan),
        )

        assertEquals(TurnSource.PLAN, outcome.source)
        assertEquals(1, outcome.pendingPlan.size)
        assertEquals(0, harness.device.launches.size)
        assertEquals(0, harness.policy.calls)
    }

    @Test
    fun a_carried_approved_scenario_runs_every_action_through_the_gate() = runBlocking {
        val plan = com.hopa.agent.plan.MissionPlan(
            goal = scenarioGoal(),
            steps = listOf(
                com.hopa.agent.plan.MissionPlanStep(
                    app = "maps",
                    kind = "navigate",
                    mission = "navigate from Haifa Duchifat 8 to Tel-Aviv Arlozorov 22",
                    outward = false,
                ),
            ),
        )
        val harness = Harness(
            screens = listOf(labelled("Settings")),
            anchors = AnchorCatalog.load(),
            replies = emptyList(),
        )

        val outcome = harness.runner.run(
            harness.request(scenarioGoal(), planApproved = true).copy(scenarioPlan = plan),
        )

        assertEquals(TurnSource.SCENARIO, outcome.source)
        // The first step launches Maps through the gate; the fake screen never
        // becomes Maps, so the step stops honestly. No action ran outside the
        // gate and no model was asked behind the anchor.
        assertNotNull(outcome.error)
        assertEquals(1, harness.device.launches.size)
        assertEquals(0, harness.policy.calls)
    }

    @Test
    fun a_scenario_goal_with_the_path_off_falls_to_the_model() = runBlocking {
        val harness = Harness(
            screens = listOf(labelled("Settings")),
            anchors = AnchorCatalog.load(),
            replies = listOf("""{"say":"Done.","done":true,"needUser":false}"""),
        )

        val outcome = harness.runner.run(
            harness.request(scenarioGoal()).copy(scenarioPlans = false),
        )

        assertEquals(TurnSource.MODEL, outcome.source)
        assertEquals(1, harness.policy.calls)
    }

    // ── The planner-orchestrated path (ADR-0037, revised) ────────────────────

    @Test
    fun a_planner_route_an_anchor_step_and_a_model_step_and_ends_with_its_answer() = runBlocking {
        val plannerCalls = mutableListOf<String>()
        val planner = StepPlanner { _, results, _ ->
            when (results.size) {
                0 -> com.hopa.agent.plan.PlanDecision(
                    PlannedStep.Model("turn on Wi-Fi").also { plannerCalls += "model" },
                )
                else -> com.hopa.agent.plan.PlanDecision(
                    PlannedStep.Done("all done").also { plannerCalls += "done" },
                )
            }
        }
        val harness = Harness(
            screens = listOf(labelled("Wi-Fi"), labelled("Wi-Fi on")),
            replies = listOf(
                """{"kind":"ui.tap","ref":"e1"}""",
                """{"say":"Wi-Fi is on.","done":true,"needUser":false}""",
            ),
            planner = planner,
        )

        val outcome = harness.runner.run(harness.request("Turn on Wi-Fi"))

        assertEquals(TurnSource.SCENARIO, outcome.source)
        assertEquals(listOf("model", "done"), plannerCalls)
        // The non-anchor goal ran in the general loop (the model answered it),
        // and the planner's final answer closed the turn.
        assertEquals(listOf("e1"), harness.device.taps)
        assertTrue(outcome.answer.contains("Wi-Fi is on."), outcome.answer)
        assertTrue(outcome.answer.contains("all done"), outcome.answer)
        assertNull(outcome.error)
    }

    @Test
    fun a_planner_model_step_is_not_hijacked_by_a_hand_written_graph() = runBlocking {
        val graphStep = com.hopa.decision.graph.GraphStep(
            graph = "Camera",
            node = "start",
            action = Action(kind = "ui.launch", app = "com.android.camera", timeoutMs = 8_000),
            answer = "Opened Camera.",
            done = true,
        )
        val plannerCalls = mutableListOf<String>()
        val planner = StepPlanner { _, results, _ ->
            if (results.isEmpty()) {
                plannerCalls += "model"
                com.hopa.agent.plan.PlanDecision(
                    PlannedStep.Model("take a photo and send the picture on WhatsApp"),
                )
            } else {
                plannerCalls += "done"
                com.hopa.agent.plan.PlanDecision(PlannedStep.Done("all done"))
            }
        }
        val harness = Harness(
            screens = listOf(labelled("Home")),
            replies = listOf("""{"say":"I will send the picture on WhatsApp.","done":true,"needUser":false}"""),
            graphs = FakeGraph(listOf(graphStep)),
            planner = planner,
        )

        val outcome = harness.runner.run(harness.request("make a photo and send picture to yoni"))

        assertEquals(TurnSource.SCENARIO, outcome.source)
        assertEquals(listOf("model", "done"), plannerCalls)
        assertTrue(harness.device.launches.isEmpty(), "graph_v1 must not launch the camera for a planner block")
        assertTrue(harness.policy.calls > 0, "the model must drive the planner's model step")
        assertTrue(outcome.answer.contains("I will send the picture on WhatsApp."), outcome.answer)
    }

    @Test
    fun a_planner_route_an_anchor_mission_and_the_anchor_executes_it() = runBlocking {
        val plannerCalls = mutableListOf<String>()
        val planner = StepPlanner { _, results, _ ->
            if (results.isEmpty()) {
                plannerCalls += "anchor"
                com.hopa.agent.plan.PlanDecision(
                    PlannedStep.Anchor(
                        app = "gmail",
                        mission = "send an email to a@b.com with subject Lunch saying see you at 1",
                    ),
                )
            } else {
                plannerCalls += "done"
                com.hopa.agent.plan.PlanDecision(PlannedStep.Done("the planner answered"))
            }
        }
        val gmail = AnchorCatalog.load(listOf("gmail")).single().copy(verifySend = null)
        val harness = Harness(
            screens = listOf(draftScreen(gmail.packageName)),
            anchors = listOf(gmail),
            planner = planner,
        )

        val outcome = harness.runner.run(harness.request("send an email to a@b.com"))

        // The anchor taps Send directly; the executor card is the single
        // question (AlwaysApprove here), and without the Sent proof the step
        // fails honestly instead of claiming the mail is in Sent.
        assertEquals(TurnSource.SCENARIO, outcome.source)
        assertEquals(listOf("anchor"), plannerCalls)
        assertTrue(outcome.options.isEmpty())
        assertEquals(listOf("send"), harness.device.taps)
        assertNotNull(outcome.error)
        assertFalse(outcome.answer.contains("is in Sent"), outcome.answer)
    }

    private fun approvalOnlyGmail(): AnchorApp {
        val gmail = AnchorCatalog.load(listOf("gmail")).single().copy(verifySend = null)
        val states = gmail.graph.states.mapValues { (_, state) ->
            state.copy(
                transitions = state.transitions.map { tr ->
                    tr.copy(approval = tr.outward, outward = false)
                },
            )
        }
        return gmail.copy(graph = gmail.graph.copy(states = states))
    }

    @Test
    fun a_suspended_scenario_question_resumes_only_in_its_conversation() = runBlocking {
        val gmail = approvalOnlyGmail()
        val planner = StepPlanner { _, results, _ ->
            if (results.isEmpty()) {
                com.hopa.agent.plan.PlanDecision(
                    PlannedStep.Anchor(
                        app = "gmail",
                        mission = "send an email to a@b.com with subject Lunch saying see you at 1",
                    ),
                )
            } else {
                com.hopa.agent.plan.PlanDecision(PlannedStep.Done("the planner answered"))
            }
        }
        val harness = Harness(
            screens = listOf(draftScreen(gmail.packageName)),
            anchors = listOf(gmail),
            planner = planner,
        )

        // The first turn in conversation c1 ends with the question; nothing tapped.
        val asked = harness.runner.run(
            harness.request("send an email to a@b.com").copy(conversationId = "c1"),
        )
        assertEquals(TurnSource.SCENARIO, asked.source)
        assertEquals(listOf("Yes, go ahead", "No, cancel"), asked.options)
        assertTrue(harness.device.taps.isEmpty())

        // The same answer in another conversation must not resume c1's step.
        harness.runner.run(harness.request("Yes, go ahead").copy(conversationId = "c2"))
        assertTrue(harness.device.taps.isEmpty())

        // The answer in c1 resumes its reviewed step through c1's store.
        val resumed = harness.runner.run(
            harness.request("Yes, go ahead").copy(conversationId = "c1"),
        )
        assertEquals(TurnSource.SCENARIO, resumed.source)
        assertEquals(listOf("send"), harness.device.taps)
    }

    private fun draftScreen(packageName: String): Observation = Observation(
        id = "obs-draft",
        timestamp = 1L,
        screenSize = ScreenSize(width = 1080, height = 2400),
        app = packageName,
        tree = ObservationNode(
            type = "root",
            children = listOf(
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
                ObservationNode(
                    ref = "subject",
                    type = "EditText",
                    id = "com.google.android.gm:id/subject",
                    text = "Lunch",
                ),
                ObservationNode(ref = "editor", type = "EditText", id = "editor", text = "see you at 1"),
            ),
        ),
    )

    @Test
    fun a_scenario_turn_notes_its_source_in_the_trail() = runBlocking {
        val planner = StepPlanner { _, _, _ ->
            com.hopa.agent.plan.PlanDecision(PlannedStep.Done("done by the planner"))
        }
        val harness = Harness(
            screens = listOf(labelled("Settings")),
            replies = listOf("""{"say":"Done.","done":true,"needUser":false}"""),
            planner = planner,
        )

        harness.runner.run(harness.request("anything"))

        val entry = harness.trail.of("run-1").single { it.point == DecisionPoint.SOURCE }
        assertEquals("scenario", entry.chosen)
        assertEquals("source_scenario", entry.reason)
    }

    // ── The decision trail ────────────────────────────────────────────────────

    @Test
    fun a_model_turn_notes_which_source_answered() = runBlocking {
        val harness = Harness(
            screens = listOf(labelled("Settings")),
            replies = listOf("""{"say":"Done.","done":true,"needUser":false}"""),
        )

        harness.runner.run(harness.request("Read the screen"))

        val entry = harness.trail.of("run-1").single { it.point == DecisionPoint.SOURCE }
        assertEquals(DecisionEntry.TURN_LEVEL, entry.step)
        assertEquals("turn", entry.by)
        assertEquals("model", entry.chosen)
        assertEquals("source_model", entry.reason)
        assertEquals("The model chose the steps, one screen at a time.", entry.why)
    }

    @Test
    fun a_plan_first_turn_notes_the_plan_and_nothing_else() = runBlocking {
        val harness = Harness(
            screens = listOf(labelled("Settings")),
            plan = listOf("Open Settings", "Tap Connections"),
        )

        harness.runner.run(harness.request("Open connections", planFirst = true))

        val entry = harness.trail.of("run-1").single()
        assertEquals(DecisionEntry.TURN_LEVEL, entry.step)
        assertEquals(DecisionPoint.PLAN, entry.point)
        assertEquals("plan first", entry.chosen)
        assertEquals("plan_first", entry.reason)
        assertEquals(listOf("run now: waits for your approval"), entry.alternatives)
    }

    @Test
    fun a_turn_without_a_screen_notes_why_it_did_not_start() = runBlocking {
        val harness = Harness(screens = listOf(labelled("Settings")))

        harness.runner.run(
            harness.request(
                "Turn on Wi-Fi",
                surfaceAvailable = false,
                surfaceError = "accessibility is off",
            ),
        )

        val entry = harness.trail.of("run-1").single()
        assertEquals(DecisionPoint.END, entry.point)
        assertEquals("stop", entry.chosen)
        assertEquals("no_surface", entry.reason)
        assertEquals(
            "No screen answered, so the turn did not start: accessibility is off",
            entry.why,
        )
    }

    @Test
    fun a_timed_out_turn_notes_the_timeout() = runBlocking {
        val harness = Harness(screens = listOf(labelled("Settings")), slowModel = true)

        val outcome = harness.runner.run(harness.request("Turn on Wi-Fi").copy(timeoutMillis = 100))

        assertEquals(ErrorCodes.TIMEOUT, outcome.error?.code)
        val entry = harness.trail.of("run-1").single { it.point == DecisionPoint.SOURCE }
        assertEquals("timed_out", entry.reason)
        assertTrue(entry.why.endsWith("The turn ran out of time."), entry.why)
    }

    @Test
    fun a_hand_graph_goal_does_not_call_the_planner() = runBlocking {
        var plannerCalls = 0
        val planner = StepPlanner { _, _, _ ->
            plannerCalls += 1
            com.hopa.agent.plan.PlanDecision(PlannedStep.Model("unused"))
        }
        val settings = Observation(
            id = "obs-settings",
            timestamp = 1L,
            screenSize = ScreenSize(width = 1080, height = 2400),
            app = SETTINGS,
            tree = ObservationNode(
                type = "root",
                children = listOf(
                    ObservationNode(ref = "title", type = "TextView", text = "Settings"),
                    ObservationNode(
                        ref = "wifi",
                        type = "TextView",
                        text = "Wi-Fi",
                        clickable = true,
                        bounds = listOf(100, 200, 900, 260),
                    ),
                ),
            ),
        )
        val harness = Harness(
            screens = listOf(settings),
            graphs = HandGraphSource(GraphCatalog.load()),
            planner = planner,
        )

        val outcome = harness.runner.run(harness.request("open wifi settings"))

        assertEquals(0, plannerCalls)
        assertEquals(0, harness.policy.calls)
        assertEquals(TurnSource.GRAPH, outcome.source)
        assertTrue(outcome.answer.contains("Opened Wi-Fi settings."), outcome.answer)
    }

    @Test
    fun planner_first_calls_the_planner_before_a_hand_graph_goal() = runBlocking {
        val plannerCalls = mutableListOf<String>()
        val planner = StepPlanner { _, results, _ ->
            if (results.isEmpty()) {
                plannerCalls += "model"
                com.hopa.agent.plan.PlanDecision(PlannedStep.Model("open wifi settings"))
            } else {
                plannerCalls += "done"
                com.hopa.agent.plan.PlanDecision(PlannedStep.Done("planned first"))
            }
        }
        val settings = Observation(
            id = "obs-settings",
            timestamp = 1L,
            screenSize = ScreenSize(width = 1080, height = 2400),
            app = SETTINGS,
            tree = ObservationNode(
                type = "root",
                children = listOf(
                    ObservationNode(ref = "title", type = "TextView", text = "Settings"),
                    ObservationNode(
                        ref = "wifi",
                        type = "TextView",
                        text = "Wi-Fi",
                        clickable = true,
                        bounds = listOf(100, 200, 900, 260),
                    ),
                ),
            ),
        )
        val harness = Harness(
            screens = listOf(settings),
            graphs = HandGraphSource(GraphCatalog.load()),
            replies = listOf("""{"say":"Model handled it.","done":true,"needUser":false}"""),
            planner = planner,
        )

        val outcome = harness.runner.run(
            harness.request("open wifi settings").copy(plannerFirst = true),
        )

        assertEquals(listOf("model", "done"), plannerCalls)
        assertTrue(harness.policy.calls > 0)
        assertEquals(TurnSource.SCENARIO, outcome.source)
        assertTrue(outcome.answer.contains("Model handled it."), outcome.answer)
    }

    @Test
    fun a_command_goal_runs_without_the_planner_or_the_model() = runBlocking {
        var plannerCalls = 0
        val planner = StepPlanner { _, _, _ ->
            plannerCalls += 1
            com.hopa.agent.plan.PlanDecision(PlannedStep.Model("unused"))
        }
        val harness = Harness(
            screens = listOf(labelled("Settings")),
            commands = true,
            planner = planner,
        )

        val outcome = harness.runner.run(harness.request("open settings"))

        assertEquals(0, plannerCalls)
        assertEquals(0, harness.policy.calls)
        assertEquals(TurnSource.COMMAND, outcome.source)
        assertEquals(listOf(SETTINGS), harness.device.launches)
    }

    @Test
    fun a_stored_recipe_still_replays_with_the_planner_wired() = runBlocking {
        val store = store()
        store.save(
            goal = "Turn on Wi-Fi",
            steps = listOf(
                Action(kind = "ui.launch", app = SETTINGS),
                Action(kind = "ui.tap", ref = "e1"),
            ),
            anchors = listOf("", "TextView|text=wi-fi|id=android:id/title"),
        )
        var plannerCalls = 0
        val planner = StepPlanner { _, _, _ ->
            plannerCalls += 1
            com.hopa.agent.plan.PlanDecision(PlannedStep.Model("unused"))
        }
        val harness = Harness(screens = listOf(labelled("Wi-Fi")), store = store, planner = planner)

        val outcome = harness.runner.run(harness.request("Turn on Wi-Fi"))

        assertEquals(0, plannerCalls)
        assertEquals(0, harness.policy.calls)
        assertEquals(TurnSource.RECIPE, outcome.source)
    }

    @Test
    fun an_approved_plan_runs_its_steps_without_replanning() = runBlocking {
        var plannerCalls = 0
        val planner = StepPlanner { _, _, _ ->
            plannerCalls += 1
            com.hopa.agent.plan.PlanDecision(PlannedStep.Model("unused"))
        }
        val harness = Harness(
            screens = listOf(labelled("Settings")),
            replies = listOf("""{"say":"Table booked.","done":true,"needUser":false}"""),
            planner = planner,
        )
        val approved = com.hopa.agent.plan.AppPlan.of(
            goal = "book a table at Noma",
            lines = listOf("book a table at Noma"),
            installed = emptyList(),
        ).approve()

        val outcome = harness.runner.run(
            harness.request("book a table at Noma", planApproved = true).copy(appPlan = approved),
        )

        assertEquals(0, plannerCalls)
        assertEquals(TurnSource.SCENARIO, outcome.source)
        assertTrue(outcome.answer.contains("Table booked."), outcome.answer)
    }

    @Test
    fun a_clean_scenario_turn_saves_a_recipe_and_the_next_turn_replays_it() = runBlocking {
        val store = store()
        var plannerCalls = 0
        val planner = StepPlanner { _, results, _ ->
            plannerCalls += 1
            if (results.isEmpty()) {
                com.hopa.agent.plan.PlanDecision(PlannedStep.Model("Turn on Wi-Fi"))
            } else {
                com.hopa.agent.plan.PlanDecision(PlannedStep.Done("Wi-Fi is on."))
            }
        }
        val harness = Harness(
            screens = listOf(labelled("Wi-Fi"), labelled("Wi-Fi on")),
            replies = listOf(
                """{"kind":"ui.tap","ref":"e1"}""",
                """{"say":"Wi-Fi is on.","done":true,"needUser":false}""",
            ),
            store = store,
            planner = planner,
        )

        val first = harness.runner.run(harness.request("Turn on Wi-Fi"))

        assertEquals(TurnSource.SCENARIO, first.source)
        assertEquals(2, plannerCalls)
        assertTrue(first.recipeSaved)
        assertNotNull(store.find("Turn on Wi-Fi"))

        var replayPlannerCalls = 0
        val replayPlanner = StepPlanner { _, _, _ ->
            replayPlannerCalls += 1
            com.hopa.agent.plan.PlanDecision(PlannedStep.Model("unused"))
        }
        val replay = Harness(
            screens = listOf(labelled("Wi-Fi")),
            store = store,
            planner = replayPlanner,
        )
        val second = replay.runner.run(replay.request("Turn on Wi-Fi"))

        assertEquals(TurnSource.RECIPE, second.source)
        assertEquals(0, replayPlannerCalls)
        assertEquals(0, replay.policy.calls)
    }

    @Test
    fun graph_only_mode_lets_the_anchor_launch_its_app() = runBlocking {
        var plannerCalls = 0
        val planner = StepPlanner { _, _, _ ->
            plannerCalls += 1
            com.hopa.agent.plan.PlanDecision(PlannedStep.Model("unused"))
        }
        val harness = Harness(
            screens = listOf(labelled("Settings")),
            graphs = HandGraphSource(GraphCatalog.load()),
            anchors = AnchorCatalog.load(listOf("gmail")),
            planner = planner,
        )

        val outcome = harness.runner.run(
            harness.request("check my gmail inbox").copy(graphFallback = false),
        )

        assertEquals(0, plannerCalls)
        assertEquals(0, harness.policy.calls)
        assertTrue(
            harness.device.launches.contains("com.google.android.gm"),
            "${harness.device.launches} answer=${outcome.answer} error=${outcome.error} " +
                "handoffs=${outcome.handoffs} steps=${outcome.stepSources}",
        )
    }

    @Test
    fun a_list_delete_goal_runs_list_delete_without_the_planner_or_an_anchor() = runBlocking {
        val plannerCalls = mutableListOf<String>()
        val planner = StepPlanner { _, _, _ ->
            plannerCalls += "planned"
            com.hopa.agent.plan.PlanDecision(PlannedStep.Done("the planner must not run"))
        }
        val row = ObservationNode(
            type = "View",
            clickable = true,
            bounds = listOf(0, 0, 1080, 180),
            children = listOf(
                ObservationNode(text = "Tuition Fees"),
                ObservationNode(text = "2023 Oct 9"),
                ObservationNode(text = "417.55"),
                ObservationNode(text = "$"),
                ObservationNode(
                    ref = "del1",
                    type = "ImageView",
                    description = "delete icon",
                    clickable = true,
                    bounds = listOf(925, 50, 1017, 140),
                ),
                ObservationNode(text = "Delete"),
            ),
        )
        val confirm = ObservationNode(ref = "confirm", type = "Button", text = "CONFIRM", clickable = true)
        val harness = Harness(
            screens = listOf(observation(row), observation(confirm)),
            anchors = AnchorCatalog.load(listOf("pro_expense")),
            planner = planner,
        )

        val outcome = harness.runner.run(
            harness.request("Delete the following expenses from pro expense: Tuition Fees."),
        )

        assertEquals(0, plannerCalls.size)
        assertEquals(0, harness.policy.calls)
        assertEquals(listOf("del1", "confirm"), harness.device.taps)
        assertTrue(outcome.stepSources.values.any { it == "list-delete" }, outcome.stepSources.toString())
        assertTrue(outcome.answer.contains("Deleted the requested rows"), outcome.answer)
    }
}
