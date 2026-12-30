package com.hopa.embed

import com.hopa.agent.action.ApprovalPolicy
import com.hopa.approval.UiApprovalGateway
import com.hopa.backend.link.BackendLink
import com.hopa.backend.link.BackendState
import com.hopa.backend.link.ProcessedTaskLog
import com.hopa.backend.wire.BackendEnvelope
import com.hopa.capabilities.device.UnavailableDevicePort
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
import com.hopa.contracts.wire.Observation
import com.hopa.contracts.wire.ObservationNode
import com.hopa.contracts.wire.ScreenSize
import com.hopa.embed.link.remote.RemoteFileOutcome
import com.hopa.embed.link.remote.RemoteScreenState
import com.hopa.embed.link.remote.RemoteTaskRunner
import com.hopa.observation.source.ScreenSource
import com.hopa.observation.source.ScreenSourceDevice
import com.hopa.runlog.record.RunRecordFactory
import com.hopa.runlog.store.InMemoryRunRecorder
import com.hopa.runlog.trail.InMemoryDecisionTrail
import com.hopa.runtime.RunGate
import com.hopa.runtime.RunSource
import com.hopa.stores.AppSettings
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * A received task runs through the embedded engine path and shares its RunGate
 * with chat turns and overlay runs (003 FR-013, 006 FR-605).
 */
class EmbeddedRemoteTaskTest {
    private class FakeClock : Clock {
        override fun nowMillis(): Long = 1_000L

        override suspend fun sleep(millis: Long) = Unit
    }

    private class ScriptedModel(private val replies: List<String>) : ModelPort {
        var calls = 0
            private set

        override suspend fun complete(request: ModelRequest): ModelReply {
            val text = replies[minOf(calls, replies.lastIndex)]
            calls += 1
            return ModelReply(text, ModelUsage(totalTokens = 5))
        }
    }

    private class GateModel : ModelPort {
        val firstEntered = CompletableDeferred<Unit>()
        val releaseFirst = CompletableDeferred<Unit>()
        val calls = AtomicInteger()

        override suspend fun complete(request: ModelRequest): ModelReply {
            val call = calls.incrementAndGet()
            if (call == 1) {
                firstEntered.complete(Unit)
                releaseFirst.await()
                return ModelReply(done("first"))
            }
            return ModelReply(done("second"))
        }
    }

    private class HeldTapModel : ModelPort {
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        private val calls = AtomicInteger()

        override suspend fun complete(request: ModelRequest): ModelReply {
            if (calls.getAndIncrement() == 0) {
                entered.complete(Unit)
                release.await()
                return ModelReply("""{"kind":"ui.tap","ref":"e1"}""")
            }
            return ModelReply(done("Done."))
        }
    }

    private object AllowAll : ApprovalGateway {
        override suspend fun approve(request: ApprovalRequest): Boolean = true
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

    private class RecordingListener : TurnListener {
        val done = mutableListOf<TurnSummary>()
        private val doneSignals = mutableMapOf<String, CompletableDeferred<TurnSummary>>()

        fun signalDone(turnId: String): CompletableDeferred<TurnSummary> {
            val signal = doneSignals.getOrPut(turnId) { CompletableDeferred() }
            done.firstOrNull { it.turnId == turnId }?.let { if (!signal.isCompleted) signal.complete(it) }
            return signal
        }

        override fun onProgress(turnId: String, line: String) = Unit

        override fun onApproval(turnId: String, approval: ApprovalView) = Unit

        override fun onApprovalClosed(turnId: String, requestId: String, outcome: String) = Unit

        override fun onDone(turnId: String, summary: TurnSummary) {
            done += summary
            doneSignals[turnId]?.let { if (!it.isCompleted) it.complete(summary) }
        }
    }

    private class Fixture(
        model: ModelPort,
        val device: FakeDevice = FakeDevice(listOf(labelled("Wi-Fi"), labelled("Wi-Fi on"))),
    ) {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val gate = RunGate()
        val link = RecordingLink()
        val log = log()
        val started = AtomicInteger()
        val finished = AtomicInteger()
        val services = AtomicInteger()
        val surfaces = AtomicInteger()

        private val clock = FakeClock()
        private val recorder = InMemoryRunRecorder()
        private val gateway = UiApprovalGateway(timeoutMillis = 50)
        private val container = EngineContainer(
            model = model,
            fallbackModel = null,
            browser = null,
            system = null,
            comparisons = null,
            policy = { ApprovalPolicy() },
            approval = gateway,
            recorder = recorder,
            factory = RunRecordFactory(clock),
            clock = clock,
            providerCalls = null,
            recipes = null,
            knowledge = { snapshot },
            decisions = null,
            commands = null,
            graphs = null,
            treeScorer = { null },
            treeRankerEnabled = { false },
            onTreeOutcome = {},
            trail = InMemoryDecisionTrail(),
            installedApps = { emptyList() },
        )
        private val settings = AppSettings(
            provider = "openai",
            endpoint = "https://api.example.com/v1",
            model = "test-model",
            instantCommands = false,
            replaySkills = false,
            stepSource = "model",
            screenPath = "auto",
            accessibilityAllowed = true,
        )
        private val executor = EmbeddedTurnExecutor(
            container = container,
            config = EngineConfig(),
            context = {
                EmbeddedTurnContext(
                    device = device,
                    surfaceName = "accessibility",
                    screenAccess = true,
                    settings = settings,
                )
            },
        )
        val host = EmbeddedTurnHost(
            scope = scope,
            dispatch = { task -> task() },
            modelState = { ModelState.READY },
            screenAccess = { true },
            nowMillis = { clock.nowMillis() },
            gateway = gateway,
            executor = executor,
            runGate = gate,
        )
        val engine = HopaEngine.create(
            statusSource = object : EngineStatusSource {
                override fun model(): ModelState = ModelState.READY

                override fun screenAccess(): Boolean = true

                override fun hiddenScreen(): Boolean = false
            },
            host = host,
        )
        val runner = RemoteTaskRunner(
            deviceId = { "d1" },
            link = { link },
            processed = log,
            settings = { settings },
            contentKey = { null },
            surfaces = {
                surfaces.incrementAndGet()
                accessibilitySurface(device)
            },
            screen = {
                RemoteScreenState(
                    screenOn = true,
                    keyguardLocked = false,
                    accessibilityOn = true,
                    accessibilityBound = true,
                )
            },
            runGate = gate,
            foreground = { true },
            startService = { services.incrementAndGet() },
            stopService = {},
            postApproval = {},
            releaseSurface = {},
            run = { request -> EmbeddedRemoteRun.execute(container, EngineConfig(), request) },
            receiveFile = { RemoteFileOutcome.Failed("E_AGENT", false, "not used") },
            taskStarted = { started.incrementAndGet() },
            taskFinished = { finished.incrementAndGet() },
        )

        fun close() {
            scope.cancel()
        }
    }

    @Test
    fun `a delivered remote task runs through the embedded engine and answers from it`() = runBlocking {
        val device = FakeDevice(listOf(labelled("Wi-Fi"), labelled("Wi-Fi on")))
        val fixture = Fixture(
            model = ScriptedModel(
                listOf(
                    """{"kind":"ui.tap","ref":"e1"}""",
                    done("Wi-Fi is on."),
                ),
            ),
            device = device,
        )
        try {
            fixture.runner.handle(delivery("t-engine"))

            assertEquals(
                listOf("task.ack", "task.progress", "task.result"),
                fixture.link.frames.map { it.type },
            )
            assertEquals(
                "Wi-Fi is on.",
                fixture.link.frames.last().body["summary"]?.jsonPrimitive?.contentOrNull,
            )
            assertEquals(listOf("e1"), device.taps)
            assertEquals(1, fixture.surfaces.get())
            assertEquals(1, fixture.started.get())
            assertEquals(1, fixture.finished.get())
            assertEquals(1, fixture.services.get())
            assertFalse(fixture.gate.state.value.busy)
            assertFalse(fixture.host.isBusy)
        } finally {
            fixture.close()
        }
    }

    @Test
    fun `a remote task waits while an overlay run holds the shared gate`() = runBlocking {
        val fixture = Fixture(model = ScriptedModel(listOf(done("Done."))))
        try {
            assertTrue(fixture.gate.claim("overlay run", RunSource.OVERLAY))
            val job = fixture.scope.launch { fixture.runner.handle(delivery("t-overlay")) }
            withTimeout(5_000) { while (fixture.link.frames.none { it.type == "task.ack" }) delay(10) }
            delay(100)

            assertEquals(listOf("task.ack"), fixture.link.frames.map { it.type })
            assertEquals(0, fixture.surfaces.get())
            // Acceptance brackets the wait with taskStarted, not the claim.
            assertEquals(1, fixture.started.get())
            assertEquals(0, fixture.finished.get())
            assertTrue(fixture.host.isBusy)

            fixture.gate.finish()
            withTimeout(5_000) { job.join() }

            assertEquals(
                listOf("task.ack", "task.progress", "task.result"),
                fixture.link.frames.map { it.type },
            )
            assertEquals(1, fixture.surfaces.get())
            assertEquals(1, fixture.started.get())
            assertEquals(1, fixture.finished.get())
            assertFalse(fixture.host.isBusy)
        } finally {
            fixture.close()
        }
    }

    @Test
    fun `a remote task waits while a chat turn holds the shared gate`() = runBlocking {
        val model = GateModel()
        val fixture = Fixture(model = model)
        try {
            val listener = RecordingListener()
            val chatDone = listener.signalDone("t1")
            fixture.engine.startTurn("t1", "chat", listener)
            model.firstEntered.await()
            assertTrue(fixture.gate.state.value.busy)
            assertEquals(RunSource.CHAT, fixture.gate.state.value.source)

            val job = fixture.scope.launch { fixture.runner.handle(delivery("t-remote")) }
            withTimeout(5_000) { while (fixture.link.frames.none { it.type == "task.ack" }) delay(10) }
            delay(100)

            assertEquals(1, model.calls.get())
            assertEquals(0, fixture.surfaces.get())
            assertEquals(1, fixture.started.get())
            assertEquals(0, fixture.finished.get())
            assertEquals(listOf("task.ack"), fixture.link.frames.map { it.type })
            assertTrue(listener.done.isEmpty())

            model.releaseFirst.complete(Unit)
            val chat = withTimeout(5_000) { chatDone.await() }
            withTimeout(5_000) { job.join() }

            assertEquals("first", chat.answer)
            assertEquals(2, model.calls.get())
            assertEquals(
                "second",
                fixture.link.frames.last().body["summary"]?.jsonPrimitive?.contentOrNull,
            )
            assertEquals(1, fixture.finished.get())
            assertFalse(fixture.gate.state.value.busy)
        } finally {
            fixture.close()
        }
    }

    @Test
    fun `a chat turn waits and an overlay is refused while a remote task holds the shared gate`() = runBlocking {
        val model = GateModel()
        val fixture = Fixture(model = model)
        try {
            val job = fixture.scope.launch { fixture.runner.handle(delivery("t-remote")) }
            model.firstEntered.await()
            assertTrue(fixture.gate.state.value.busy)
            assertEquals(RunSource.DELIVERY, fixture.gate.state.value.source)
            assertTrue(fixture.host.isBusy)

            // An overlay cannot start while the delivery owns the phone.
            assertFalse(fixture.gate.claim("overlay ask", RunSource.OVERLAY))

            val listener = RecordingListener()
            val chatDone = listener.signalDone("t2")
            fixture.engine.startTurn("t2", "hello", listener)
            delay(100)

            assertEquals(1, model.calls.get())
            assertTrue(listener.done.isEmpty())
            assertTrue(fixture.host.isBusy)

            model.releaseFirst.complete(Unit)
            withTimeout(5_000) { job.join() }
            val chat = withTimeout(5_000) { chatDone.await() }

            assertEquals("second", chat.answer)
            assertEquals(2, model.calls.get())
            assertEquals(
                "first",
                fixture.link.frames.last().body["summary"]?.jsonPrimitive?.contentOrNull,
            )
            assertFalse(fixture.gate.state.value.busy)
            assertFalse(fixture.host.isBusy)
        } finally {
            fixture.close()
        }
    }

    @Test
    fun `stopping the embedded run service cancels a delivered remote run`() = runBlocking {
        val model = HeldTapModel()
        val fixture = Fixture(model = model)
        try {
            val job = fixture.scope.launch { fixture.runner.handle(delivery("t-stop")) }
            model.entered.await()
            assertTrue(fixture.gate.state.value.busy)
            assertEquals(RunSource.DELIVERY, fixture.gate.state.value.source)

            fixture.host.stopAll()
            assertTrue(fixture.gate.isCancelled())
            model.release.complete(Unit)
            withTimeout(5_000) { job.join() }

            assertEquals(0, fixture.device.taps.size)
            assertEquals(
                "Stopped.",
                fixture.link.frames.last().body["summary"]?.jsonPrimitive?.contentOrNull,
            )
            assertEquals(1, fixture.started.get())
            assertEquals(1, fixture.finished.get())
            assertFalse(fixture.gate.state.value.busy)
            assertFalse(fixture.host.isBusy)
        } finally {
            fixture.close()
        }
    }

    private companion object {
        const val SETTINGS = "com.android.settings"

        val snapshot = CatalogSnapshot(
            version = "test",
            catalog = emptyList(),
            sites = emptyList(),
            approval = ApprovalPolicyData,
            promptRules = emptyList(),
        )

        fun done(say: String): String =
            """{"say":"$say","done":true,"needUser":false}"""

        fun delivery(id: String): BackendEnvelope = BackendEnvelope(
            id = "e-$id",
            type = "task.create",
            ts = 0,
            trace = "trace-$id",
            from = "server",
            to = "d1",
            task = id,
            body = buildJsonObject { put("goal", "open settings") },
        )

        fun log(): ProcessedTaskLog {
            var stored: Map<String, Long> = emptyMap()
            return ProcessedTaskLog(load = { stored }, save = { stored = it })
        }

        fun accessibilitySurface(device: DevicePort): ScreenSourceDevice = ScreenSourceDevice(
            sources = listOf(ScreenSource("accessibility", device, budgetMs = 50)),
            fallback = UnavailableDevicePort(),
        )

        fun labelled(text: String): Observation = Observation(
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
    }
}

private class RecordingLink : BackendLink {
    val frames = CopyOnWriteArrayList<BackendEnvelope>()
    override val state = MutableStateFlow<BackendState>(BackendState.Disconnected)
    override var onTask: (suspend (BackendEnvelope) -> Unit)? = null
    override var onApproval: (suspend (BackendEnvelope) -> Unit)? = null

    override fun start(scope: CoroutineScope) = Unit
    override suspend fun stop() = Unit
    override suspend fun send(frame: BackendEnvelope) {
        frames += frame
    }

    override suspend fun ack(task: BackendEnvelope) {
        frames += task.copy(id = "ack-${task.task}", type = "task.ack")
    }

    override suspend fun ping() = Unit
}
