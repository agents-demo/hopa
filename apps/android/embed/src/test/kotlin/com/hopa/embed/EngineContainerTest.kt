package com.hopa.embed

import com.hopa.agent.action.ApprovalPolicy
import com.hopa.agent.turn.TurnSource
import com.hopa.catalog.data.ApprovalPolicyData
import com.hopa.catalog.store.CatalogSnapshot
import com.hopa.contracts.approval.ApprovalGateway
import com.hopa.contracts.approval.ApprovalRequest
import com.hopa.contracts.error.ErrorCodes
import com.hopa.contracts.model.ModelMessage
import com.hopa.contracts.model.ModelPort
import com.hopa.contracts.model.ModelReply
import com.hopa.contracts.model.ModelRequest
import com.hopa.contracts.model.ModelUsage
import com.hopa.contracts.ports.Clock
import com.hopa.contracts.ports.DevicePort
import com.hopa.contracts.ports.InstalledApp
import com.hopa.contracts.wire.Observation
import com.hopa.contracts.wire.ObservationNode
import com.hopa.contracts.wire.ScreenSize
import com.hopa.runlog.record.RunRecordFactory
import com.hopa.runlog.store.InMemoryRunRecorder
import com.hopa.runlog.trail.InMemoryDecisionTrail
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import kotlin.reflect.full.primaryConstructor

class EngineContainerTest {
    private class FakeClock : Clock {
        override fun nowMillis(): Long = 1_000L

        override suspend fun sleep(millis: Long) = Unit
    }

    private class ScriptedModel(private val replies: List<String>) : ModelPort {
        private var calls = 0

        override suspend fun complete(request: ModelRequest): ModelReply {
            val text = replies[minOf(calls, replies.lastIndex)]
            calls += 1
            return ModelReply(text, ModelUsage(totalTokens = 5))
        }
    }

    private object AllowAll : ApprovalGateway {
        override suspend fun approve(request: ApprovalRequest): Boolean = true
    }

    private object DenyAll : ApprovalGateway {
        override suspend fun approve(request: ApprovalRequest): Boolean = false
    }

    private class FakeDevice(private val screens: List<Observation>) : DevicePort {
        private var index = 0
        val taps = mutableListOf<String>()

        override suspend fun observe(): Observation = screens[index.coerceAtMost(screens.lastIndex)]

        override suspend fun tap(ref: String?, x: Int?, y: Int?) {
            taps += ref ?: "$x,$y"
            if (index < screens.lastIndex) index += 1
        }

        override suspend fun type(text: String, ref: String?) = Unit

        override suspend fun swipe(fromX: Int, fromY: Int, toX: Int, toY: Int, velocity: Int) = Unit

        override suspend fun pressBack() = Unit

        override suspend fun pressHome() = Unit

        override suspend fun launch(packageName: String) = Unit

        override suspend fun stop(packageName: String) = Unit

        override suspend fun foreground(): String = SETTINGS

        override suspend fun screenshot(): ByteArray? = null

        override suspend fun apps(): List<InstalledApp> = emptyList()
    }

    private val snapshot = CatalogSnapshot(
        version = "test",
        catalog = emptyList(),
        sites = emptyList(),
        approval = ApprovalPolicyData,
        promptRules = emptyList(),
    )

    private fun container(
        model: ModelPort = ScriptedModel(listOf("""{"say":"done","done":true}""")),
        trail: InMemoryDecisionTrail = InMemoryDecisionTrail(),
        installedApps: suspend () -> List<InstalledApp> = { emptyList() },
        approval: ApprovalGateway = AllowAll,
        policy: () -> ApprovalPolicy = { ApprovalPolicy() },
    ): Pair<EngineContainer, InMemoryRunRecorder> {
        val clock = FakeClock()
        val recorder = InMemoryRunRecorder()
        return EngineContainer(
            model = model,
            policy = policy,
            approval = approval,
            recorder = recorder,
            factory = RunRecordFactory(clock),
            clock = clock,
            knowledge = { snapshot },
            treeScorer = { null },
            treeRankerEnabled = { true },
            trail = trail,
            installedApps = installedApps,
        ) to recorder
    }

    @Test
    fun `request carries device history installed apps and platform`() = runBlocking {
        val device = FakeDevice(emptyList())
        val history = listOf(ModelMessage("user", "Open Settings"))
        val apps = listOf(InstalledApp("com.android.settings", "Settings"))
        val (engine, _) = container(installedApps = { apps })

        val request = engine.request(
            goal = "Open Settings",
            device = device,
            runId = "run-1",
            traceId = "trace-1",
            history = history,
        )

        assertEquals("Open Settings", request.goal)
        assertSame(device, request.device)
        assertEquals("run-1", request.runId)
        assertEquals("trace-1", request.traceId)
        assertEquals(history, request.history)
        assertEquals(apps, request.installedApps)
        assertEquals("android", request.platform)
    }

    @Test
    fun `request returns no installed apps when the catalogue fails`() = runBlocking {
        val (engine, _) = container(installedApps = { error("package manager down") })

        val request = engine.request(
            goal = "Open Settings",
            device = FakeDevice(emptyList()),
            runId = "run-1",
            traceId = "trace-1",
        )

        assertTrue(request.installedApps.isEmpty())
    }

    @Test
    fun `a turn runs through the extracted wiring`() = runBlocking {
        val device = FakeDevice(listOf(labelled("Wi-Fi"), labelled("Wi-Fi on")))
        val trail = InMemoryDecisionTrail()
        val model = ScriptedModel(
            listOf(
                """{"kind":"ui.tap","ref":"e1"}""",
                """{"say":"Wi-Fi is on.","done":true,"needUser":false}""",
            ),
        )
        val (engine, recorder) = container(model = model, trail = trail)
        val request = engine.request(
            goal = "Turn on Wi-Fi",
            device = device,
            runId = "run-1",
            traceId = "trace-1",
        ).copy(surfaceName = "accessibility")

        val outcome = engine.runner().run(request)

        assertEquals(TurnSource.MODEL, outcome.source)
        assertEquals("Wi-Fi is on.", outcome.answer)
        assertEquals(1, outcome.executed)
        assertEquals(1, outcome.verified)
        assertEquals("test", outcome.knowledgeVersion)
        assertEquals(listOf("e1"), device.taps)
        assertTrue(trail.of("run-1").isNotEmpty())
        assertTrue(recorder.all().isNotEmpty())
    }

    @Test
    fun `runner is cached so a pending approval survives to the next turn`() = runBlocking {
        val (engine, _) = container()

        assertSame(engine.runner(), engine.runner())
    }

    @Test
    fun `the approval policy is a required constructor parameter`() {
        val policy = EngineContainer::class.primaryConstructor!!
            .parameters
            .single { it.name == "policy" }

        assertFalse(
            policy.isOptional,
            "policy must be supplied so a caller cannot silently drop autonomy and trusted apps",
        )
    }

    @Test
    fun `a denied approval blocks the step and records it as refused`() = runBlocking {
        val device = FakeDevice(listOf(labelled("Wi-Fi")))
        val model = ScriptedModel(
            listOf(
                """{"kind":"payment.checkout","ref":"e1"}""",
                """{"say":"I did not run that.","done":true,"needUser":false}""",
            ),
        )
        val (engine, recorder) = container(model = model, approval = DenyAll)
        val request = engine.request(
            goal = "Buy the item",
            device = device,
            runId = "run-denied",
            traceId = "trace-denied",
        ).copy(surfaceName = "accessibility")

        val outcome = engine.runner().run(request)

        assertTrue(device.taps.isEmpty())
        assertEquals(0, outcome.executed)
        val record = recorder.all().single()
        assertFalse(record.executed)
        assertEquals(false, record.approved)
        assertEquals(ErrorCodes.REFUSED, record.error)
    }

    private fun labelled(text: String): Observation = Observation(
        id = "obs-$text",
        timestamp = 1L,
        screenSize = ScreenSize(width = 1080, height = 2400),
        tree = ObservationNode(
            type = "root",
            children = listOf(
                ObservationNode(
                    ref = "e1",
                    type = "TextView",
                    text = text,
                    id = "android:id/title",
                ),
            ),
        ),
    )

    private companion object {
        const val SETTINGS = "com.android.settings"
    }
}
