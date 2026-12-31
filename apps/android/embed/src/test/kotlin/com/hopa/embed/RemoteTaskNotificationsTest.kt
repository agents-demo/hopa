package com.hopa.embed

import com.hopa.agent.action.ApprovalPolicy
import com.hopa.backend.link.BackendLink
import com.hopa.backend.link.BackendState
import com.hopa.backend.link.ProcessedTaskLog
import com.hopa.backend.wire.BackendEnvelope
import com.hopa.capabilities.device.UnavailableDevicePort
import com.hopa.catalog.data.ApprovalPolicyData
import com.hopa.catalog.store.CatalogSnapshot
import com.hopa.contracts.approval.ApprovalGateway
import com.hopa.contracts.approval.ApprovalRequest
import com.hopa.contracts.error.ErrorCodes
import com.hopa.contracts.error.HopaError
import com.hopa.contracts.model.ModelPort
import com.hopa.contracts.model.ModelReply
import com.hopa.contracts.model.ModelRequest
import com.hopa.contracts.model.ModelUsage
import com.hopa.contracts.ports.Clock
import com.hopa.contracts.ports.DevicePort
import com.hopa.contracts.ports.InstalledApp
import com.hopa.contracts.turn.TurnResult
import com.hopa.contracts.wire.Action
import com.hopa.contracts.wire.Observation
import com.hopa.contracts.wire.ObservationNode
import com.hopa.contracts.wire.RunRecord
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
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * T214: the embedded remote-task path reports its lifecycle to
 * [BackendListener.onRemoteTask] and names the sender in approval titles.
 */
class RemoteTaskNotificationsTest {
    private data class TaskEvent(
        val taskId: String,
        val from: DeviceView,
        val state: String,
        val summary: String?,
    )

    private class RecordingListener(private val throwOnEvent: Boolean = false) : BackendListener {
        val events = CopyOnWriteArrayList<TaskEvent>()
        val attempts = AtomicInteger()

        override fun onDeviceWaiting(device: DeviceView) = Unit

        override fun onRemoteTask(taskId: String, from: DeviceView, state: String, summary: String?) {
            attempts.incrementAndGet()
            if (throwOnEvent) throw IllegalStateException("listener failed")
            events += TaskEvent(taskId, from, state, summary)
        }
    }

    private class FixedClock : Clock {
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

    private class FakeDevice(private val screens: List<Observation>) : DevicePort {
        private var index = 0

        override suspend fun observe(): Observation = screens[index.coerceAtMost(screens.lastIndex)]

        override suspend fun tap(ref: String?, x: Int?, y: Int?) {
            if (index < screens.lastIndex) index += 1
        }

        override suspend fun type(text: String, ref: String?) = Unit

        override suspend fun swipe(fromX: Int, fromY: Int, toX: Int, toY: Int, velocity: Int) = Unit

        override suspend fun pressBack() = Unit

        override suspend fun pressHome() = Unit

        override suspend fun launch(packageName: String) = Unit

        override suspend fun stop(packageName: String) = Unit

        override suspend fun foreground(): String = "com.android.settings"

        override suspend fun screenshot(): ByteArray? = null

        override suspend fun apps(): List<InstalledApp> = emptyList()
    }

    private class StubDevice : DevicePort {
        override suspend fun observe(): Observation = Observation(
            id = "obs-test",
            timestamp = 0,
            screenSize = ScreenSize(width = 1080, height = 2400),
            tree = ObservationNode(type = "root"),
        )

        override suspend fun tap(ref: String?, x: Int?, y: Int?) = Unit
        override suspend fun type(text: String, ref: String?) = Unit
        override suspend fun swipe(fromX: Int, fromY: Int, toX: Int, toY: Int, velocity: Int) = Unit
        override suspend fun pressBack() = Unit
        override suspend fun pressHome() = Unit
        override suspend fun launch(packageName: String) = Unit
        override suspend fun stop(packageName: String) = Unit
        override suspend fun foreground(): String = "com.android.settings"
        override suspend fun screenshot(): ByteArray? = null
        override suspend fun apps(): List<InstalledApp> = emptyList()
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

    private class EventFixture(
        val listenerRef: AtomicReference<BackendListener?> = AtomicReference(null),
        val runGate: RunGate = RunGate(),
        val runContext: RemoteRunContext = RemoteRunContext(),
        gateWaitTimeoutMs: Long = 25_000L,
        screen: RemoteScreenState = RemoteScreenState(true, false, true, true),
        device: DevicePort = StubDevice(),
        sender: DeviceView = DeviceView(
            deviceId = "d3",
            name = "DigitalMate server",
            platform = "digitalmate-server",
            thisDevice = false,
            hasKey = false,
            reachable = true,
        ),
        run: suspend (com.hopa.embed.link.remote.RemoteRunRequest) -> TurnResult?,
    ) {
        val link = RecordingLink()
        val log = processedLog()
        val events = RemoteTaskEvents(
            listener = { listenerRef.get() },
            senderView = { id -> if (id == sender.deviceId) sender else remoteSenderFallbackView(id) },
        )
        val runner = RemoteTaskRunner(
            deviceId = { "d1" },
            link = { link },
            processed = log,
            settings = {
                AppSettings(
                    instantCommands = false,
                    replaySkills = false,
                    stepSource = "model",
                    screenPath = "auto",
                    accessibilityAllowed = true,
                )
            },
            contentKey = { null },
            surfaces = { accessibilitySurface(device) },
            screen = { screen },
            runGate = runGate,
            foreground = { true },
            startService = {},
            stopService = {},
            postApproval = {},
            releaseSurface = {},
            run = run,
            receiveFile = { RemoteFileOutcome.Failed("E_AGENT", false, "not used") },
            events = events,
            runContext = runContext,
            gateWaitTimeoutMs = gateWaitTimeoutMs,
        )
    }

    @Test
    fun `a delivered task reports received running and done with a truncated summary`() = runBlocking {
        val listener = RecordingListener()
        val fixture = EventFixture(
            listenerRef = AtomicReference(listener),
            run = { TurnResult("x".repeat(2500)) },
        )

        fixture.runner.handle(delivery("t-done", from = "d3"))

        assertEquals(listOf("received", "running", "done"), listener.events.map { it.state })
        val done = listener.events.last()
        assertEquals("t-done", done.taskId)
        assertEquals(2000, done.summary?.length)
        assertEquals("d3", done.from.deviceId)
        assertEquals("DigitalMate server", done.from.name)
        assertEquals("digitalmate-server", done.from.platform)
        assertFalse(done.from.thisDevice)
        assertFalse(done.from.toString().contains("token"))
        assertEquals(
            "task.result",
            fixture.link.frames.last().type,
        )

        // A duplicate delivery is acked but emits no second sequence.
        fixture.runner.handle(delivery("t-done", from = "d3"))
        assertEquals(3, listener.events.size)
    }

    @Test
    fun `a remote approval reports waiting_approval then done when allowed`() = runBlocking {
        val listener = RecordingListener()
        val captured = CopyOnWriteArrayList<ApprovalRequest>()
        val gateway = object : ApprovalGateway {
            override suspend fun approve(request: ApprovalRequest): Boolean {
                captured += request
                return true
            }
        }
        val approval = approvalRequest("Allow this action?")
        lateinit var labeled: RemoteTaskApprovalGateway
        val fixture = EventFixture(
            listenerRef = AtomicReference(listener),
            run = {
                val allowed = labeled.approve(approval)
                TurnResult(if (allowed) "Done." else "I did not run that.")
            },
        )
        labeled = RemoteTaskApprovalGateway(gateway, fixture.runContext)

        fixture.runner.handle(delivery("t-allow", from = "d3"))

        assertEquals(
            listOf("received", "running", "waiting_approval", "done"),
            listener.events.map { it.state },
        )
        assertEquals("Allow this action? · from DigitalMate server", captured.single().title)
        assertEquals("Done.", listener.events.last().summary)
    }

    @Test
    fun `a denied remote approval reports waiting_approval then denied and keeps the E_POLICY reply`() = runBlocking {
        val listener = RecordingListener()
        val gateway = object : ApprovalGateway {
            override suspend fun approve(request: ApprovalRequest): Boolean = false
        }
        val approval = approvalRequest("Allow this action?")
        lateinit var labeled: RemoteTaskApprovalGateway
        val fixture = EventFixture(
            listenerRef = AtomicReference(listener),
            run = {
                val allowed = labeled.approve(approval)
                if (allowed) {
                    TurnResult("Done.")
                } else {
                    TurnResult(
                        answer = "I did not run that.",
                        records = listOf(deniedRecord("run-t-deny")),
                    )
                }
            },
        )
        labeled = RemoteTaskApprovalGateway(gateway, fixture.runContext)

        fixture.runner.handle(delivery("t-deny", from = "d3"))

        assertEquals(
            listOf("received", "running", "waiting_approval", "denied"),
            listener.events.map { it.state },
        )
        val reply = fixture.link.frames.last()
        assertEquals("task.error", reply.type)
        assertEquals("E_POLICY", reply.body["code"]?.jsonPrimitive?.contentOrNull)
        assertFalse(reply.body["retryable"]?.jsonPrimitive?.contentOrNull?.toBoolean() ?: true)
        assertTrue(listener.events.last().summary.orEmpty().contains("approval"))
    }

    @Test
    fun `a REFUSED turn result reports denied with the same E_POLICY reply`() = runBlocking {
        val listener = RecordingListener()
        val fixture = EventFixture(
            listenerRef = AtomicReference(listener),
            run = {
                TurnResult(
                    answer = "I did not run that.",
                    error = HopaError(ErrorCodes.REFUSED, "approval denied"),
                )
            },
        )

        fixture.runner.handle(delivery("t-refused", from = "d3"))

        assertEquals(listOf("received", "running", "denied"), listener.events.map { it.state })
        val reply = fixture.link.frames.last()
        assertEquals("task.error", reply.type)
        assertEquals("E_POLICY", reply.body["code"]?.jsonPrimitive?.contentOrNull)
    }

    @Test
    fun `a failing remote task reports failed with a safe summary`() = runBlocking {
        val listener = RecordingListener()
        val fixture = EventFixture(
            listenerRef = AtomicReference(listener),
            run = {
                TurnResult(
                    answer = "The model failed with sk-secret-token",
                    error = HopaError(ErrorCodes.MODEL, "api key sk-secret-token"),
                )
            },
        )

        fixture.runner.handle(delivery("t-fail", from = "d3"))

        assertEquals(listOf("received", "running", "failed"), listener.events.map { it.state })
        val failed = listener.events.last()
        assertEquals("The task failed.", failed.summary)
        assertFalse(failed.summary.orEmpty().contains("sk-secret"))
        val reply = fixture.link.frames.last()
        assertEquals("E_MODEL", reply.body["code"]?.jsonPrimitive?.contentOrNull)
    }

    @Test
    fun `timed out busy and refused tasks report failed`() = runBlocking {
        val timeoutListener = RecordingListener()
        val timeoutFixture = EventFixture(
            listenerRef = AtomicReference(timeoutListener),
            run = { null },
        )
        timeoutFixture.runner.handle(delivery("t-timeout", from = "d3"))
        assertEquals(listOf("received", "running", "failed"), timeoutListener.events.map { it.state })
        assertEquals("the run did not finish in time", timeoutListener.events.last().summary)
        assertEquals("E_BUDGET", timeoutFixture.link.frames.last().body["code"]?.jsonPrimitive?.contentOrNull)

        val busyListener = RecordingListener()
        val busyGate = RunGate().apply { claim("chat", RunSource.CHAT) }
        val busyFixture = EventFixture(
            listenerRef = AtomicReference(busyListener),
            runGate = busyGate,
            gateWaitTimeoutMs = 50,
            run = { TurnResult("Done.") },
        )
        busyFixture.runner.handle(delivery("t-busy", from = "d3"))
        assertEquals(listOf("received", "failed"), busyListener.events.map { it.state })
        assertTrue(busyListener.events.last().summary.orEmpty().contains("busy"))
        assertEquals("E_DEVICE", busyFixture.link.frames.last().body["code"]?.jsonPrimitive?.contentOrNull)

        val refusedListener = RecordingListener()
        val refusedFixture = EventFixture(
            listenerRef = AtomicReference(refusedListener),
            screen = RemoteScreenState(true, true, true, true),
            run = { TurnResult("Done.") },
        )
        refusedFixture.runner.handle(delivery("t-locked", from = "d3"))
        assertEquals(listOf("received", "failed"), refusedListener.events.map { it.state })
        assertTrue(refusedListener.events.last().summary.orEmpty().contains("locked"))
        assertEquals("E_DEVICE", refusedFixture.link.frames.last().body["code"]?.jsonPrimitive?.contentOrNull)
    }

    @Test
    fun `listener exceptions never break the run`() = runBlocking {
        val listener = RecordingListener(throwOnEvent = true)
        val fixture = EventFixture(
            listenerRef = AtomicReference(listener),
            run = { TurnResult("Done.") },
        )

        fixture.runner.handle(delivery("t-throw", from = "d3"))

        assertEquals(
            listOf("task.ack", "task.progress", "task.result"),
            fixture.link.frames.map { it.type },
        )
        assertEquals("Done.", fixture.link.frames.last().body["summary"]?.jsonPrimitive?.contentOrNull)
        assertEquals(3, listener.attempts.get())
        assertTrue(listener.events.isEmpty())
    }

    @Test
    fun `listener set and unset controls remote task events`() = runBlocking {
        val holder = AtomicReference<BackendListener?>(null)
        val listener = RecordingListener()
        val fixture = EventFixture(
            listenerRef = holder,
            run = { TurnResult("Done.") },
        )

        fixture.runner.handle(delivery("t-off", from = "d3"))
        assertTrue(listener.events.isEmpty())

        holder.set(listener)
        fixture.runner.handle(delivery("t-on", from = "d3"))
        assertEquals(listOf("received", "running", "done"), listener.events.map { it.state })

        holder.set(null)
        fixture.runner.handle(delivery("t-off-2", from = "d3"))
        assertEquals(3, listener.events.size)
    }

    @Test
    fun `a remote task approval names the sender and local approvals keep their title`() = runBlocking {
        val listener = RecordingListener()
        val captured = CopyOnWriteArrayList<ApprovalRequest>()
        val gateway = object : ApprovalGateway {
            override suspend fun approve(request: ApprovalRequest): Boolean {
                captured += request
                return true
            }
        }
        val context = RemoteRunContext()
        val clock = FixedClock()
        val container = EngineContainer(
            model = ScriptedModel(
                listOf(
                    """{"kind":"payment.checkout","ref":"e1"}""",
                    """{"say":"Paid.","done":true,"needUser":false}""",
                ),
            ),
            policy = { ApprovalPolicy() },
            approval = RemoteTaskApprovalGateway(gateway, context),
            recorder = InMemoryRunRecorder(),
            factory = RunRecordFactory(clock),
            clock = clock,
            knowledge = { snapshot },
            treeScorer = { null },
            treeRankerEnabled = { false },
            trail = InMemoryDecisionTrail(),
            installedApps = { emptyList() },
        )
        val device = FakeDevice(listOf(paymentScreen()))
        val fixture = EventFixture(
            listenerRef = AtomicReference(listener),
            runContext = context,
            device = device,
            run = { request -> EmbeddedRemoteRun.execute(container, EngineConfig(), request) },
        )

        fixture.runner.handle(delivery("t-title", from = "d3"))

        assertEquals(
            listOf("received", "running", "waiting_approval", "done"),
            listener.events.map { it.state },
        )
        assertEquals("Confirm payment · from DigitalMate server", captured.single().title)

        // With no remote run active the same decorator leaves a local title alone.
        val localCaptured = CopyOnWriteArrayList<ApprovalRequest>()
        val localGateway = object : ApprovalGateway {
            override suspend fun approve(request: ApprovalRequest): Boolean {
                localCaptured += request
                return true
            }
        }
        RemoteTaskApprovalGateway(localGateway, context).approve(approvalRequest("Confirm payment"))
        assertEquals("Confirm payment", localCaptured.single().title)
    }

    private companion object {
        val snapshot = CatalogSnapshot(
            version = "test",
            catalog = emptyList(),
            sites = emptyList(),
            approval = ApprovalPolicyData,
            promptRules = emptyList(),
        )

        fun processedLog(): ProcessedTaskLog {
            var stored: Map<String, Long> = emptyMap()
            return ProcessedTaskLog(load = { stored }, save = { stored = it })
        }

        fun delivery(id: String, from: String = "d3"): BackendEnvelope = BackendEnvelope(
            id = "e-$id",
            type = "task.create",
            ts = 0,
            trace = "trace-$id",
            from = from,
            to = "d1",
            task = id,
            body = buildJsonObject { put("goal", "open settings") },
        )

        fun approvalRequest(title: String): ApprovalRequest = ApprovalRequest(
            title = title,
            body = "HOPA wants to tap on this phone.",
            amount = "",
            merchant = "",
            consequence = "",
            isPayment = false,
            action = Action(kind = "ui.tap", ref = "e1"),
        )

        fun deniedRecord(runId: String): RunRecord = RunRecord(
            runId = runId,
            step = 0,
            traceId = "trace-t-deny",
            action = Action(kind = "ui.tap", ref = "e1"),
            classification = "payment",
            approved = false,
            observationHash = "sha256:0",
            verified = false,
            executed = false,
            error = ErrorCodes.REFUSED,
            prevHash = "sha256:0",
            hash = "sha256:1",
        )

        fun accessibilitySurface(device: DevicePort): ScreenSourceDevice = ScreenSourceDevice(
            sources = listOf(ScreenSource("accessibility", device, budgetMs = 50)),
            fallback = UnavailableDevicePort(),
        )

        fun paymentScreen(): Observation = Observation(
            id = "obs-payment",
            timestamp = 1L,
            screenSize = ScreenSize(width = 1080, height = 2400),
            text = "Merchant: Coffee\nTotal $25\nPay now",
            tree = ObservationNode(
                ref = "e1",
                type = "Button",
                text = "Pay now",
            ),
        )
    }
}
