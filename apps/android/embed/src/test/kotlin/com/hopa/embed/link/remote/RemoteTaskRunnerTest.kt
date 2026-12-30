package com.hopa.embed.link.remote

import com.hopa.runtime.RunGate
import com.hopa.runtime.RunSource
import com.hopa.backend.link.TaskDraft
import com.hopa.backend.wire.BackendEnvelope
import com.hopa.backend.link.BackendLink
import com.hopa.backend.link.BackendState
import com.hopa.backend.link.ProcessedTaskLog
import com.hopa.capabilities.device.UnavailableDevicePort
import com.hopa.contracts.wire.Action
import com.hopa.contracts.error.ErrorCodes
import com.hopa.contracts.error.HopaError
import com.hopa.contracts.wire.Observation
import com.hopa.contracts.wire.ObservationNode
import com.hopa.contracts.wire.RunRecord
import com.hopa.contracts.wire.ScreenSize
import com.hopa.contracts.turn.TurnResult
import com.hopa.observation.source.ScreenSource
import com.hopa.observation.source.ScreenSourceDevice
import com.hopa.contracts.ports.DevicePort
import com.hopa.contracts.ports.InstalledApp
import com.hopa.stores.AppSettings
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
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

class RemoteTaskRunnerTest {
    @Test
    fun `a locked phone is acked before it is refused`() = runBlocking {
        val fixture = Fixture(locked = true, foreground = false)

        fixture.runner.handle(delivery("t-locked"))

        assertEquals(listOf("task.ack", "task.error"), fixture.link.frames.map { it.type })
        val error = fixture.link.frames[1]
        assertEquals("E_DEVICE", error.body["code"]?.jsonPrimitive?.contentOrNull)
        assertEquals(
            "phone is locked; send it again when you pick it up",
            error.body["message"]?.jsonPrimitive?.contentOrNull,
        )
        assertEquals("true", error.body["retryable"]?.jsonPrimitive?.contentOrNull)
        // A refusal has nothing to approve, even when HOPA is not visible.
        assertEquals(0, fixture.approvals)
        // A refusal never claims the id, so the advised resend can run.
        assertTrue(fixture.log.claim("t-locked"))
        assertFalse(fixture.runGate.state.value.busy)
        assertEquals(0, fixture.runs)
    }

    @Test
    fun `a phone with no surface says what to set up`() = runBlocking {
        val fixture = Fixture(
            locked = false,
            foreground = false,
            surface = { noSurface() },
        )

        fixture.runner.handle(delivery("t-nothing"))

        assertEquals(listOf("task.ack", "task.error"), fixture.link.frames.map { it.type })
        val message = fixture.link.frames[1].body["message"]?.jsonPrimitive?.contentOrNull
        assertTrue(message.orEmpty().contains("hidden screen"))
        assertEquals(0, fixture.approvals)
        assertEquals(0, fixture.runs)
    }

    @Test
    fun `a busy phone is acked and awaits the shared gate before a surface is opened`() = runBlocking {
        val fixture = Fixture(locked = false, busy = true)

        val job = launch(Dispatchers.Default) { fixture.runner.handle(delivery("t-busy")) }
        withTimeout(5_000) {
            while (fixture.link.frames.none { it.type == "task.ack" } || fixture.started == 0) delay(10)
        }
        delay(100)

        assertEquals(listOf("task.ack"), fixture.link.frames.map { it.type })
        assertEquals(0, fixture.resolutions)
        assertEquals(0, fixture.runs)
        assertEquals(1, fixture.started)
        assertEquals(0, fixture.finished)
        // The flag belongs to the turn that was already running, not to this one.
        assertTrue(fixture.runGate.state.value.busy)

        fixture.runGate.finish()
        withTimeout(5_000) { job.join() }

        assertEquals(
            listOf("task.ack", "task.progress", "task.result"),
            fixture.link.frames.map { it.type },
        )
        assertEquals(1, fixture.resolutions)
        assertEquals(1, fixture.runs)
        assertEquals(1, fixture.started)
        assertEquals(1, fixture.finished)
        assertFalse(fixture.runGate.state.value.busy)
    }

    @Test
    fun `a wait longer than the gate timeout is refused as retryable`() = runBlocking {
        val fixture = Fixture(locked = false, busy = true, gateWaitTimeoutMs = 100)

        fixture.runner.handle(delivery("t-busy-timeout"))

        assertEquals(listOf("task.ack", "task.error"), fixture.link.frames.map { it.type })
        val error = fixture.link.frames[1]
        assertEquals("E_DEVICE", error.body["code"]?.jsonPrimitive?.contentOrNull)
        assertEquals("true", error.body["retryable"]?.jsonPrimitive?.contentOrNull)
        assertEquals(1, fixture.started)
        assertEquals(1, fixture.finished)
        assertEquals(0, fixture.runs)
        assertEquals(0, fixture.resolutions)
        // The other holder still owns the gate; the timed-out waiter did not release it.
        assertTrue(fixture.runGate.state.value.busy)
        assertTrue(fixture.log.claim("t-busy-timeout"))
    }

    @Test
    fun `cancelling a task while it waits finishes the bracket and sends an error`() = runBlocking {
        val fixture = Fixture(locked = false, busy = true)
        val job = launch(Dispatchers.Default) { fixture.runner.handle(delivery("t-wait-cancel")) }
        withTimeout(5_000) {
            while (fixture.link.frames.none { it.type == "task.ack" } || fixture.started == 0) delay(10)
        }

        job.cancelAndJoin()

        assertEquals(1, fixture.started)
        assertEquals(1, fixture.finished)
        assertTrue(fixture.runGate.state.value.busy)
        assertEquals(listOf("task.ack", "task.error"), fixture.link.frames.map { it.type })
        val error = fixture.link.frames[1]
        assertEquals("E_DEVICE", error.body["code"]?.jsonPrimitive?.contentOrNull)
        assertEquals("true", error.body["retryable"]?.jsonPrimitive?.contentOrNull)
        assertEquals(0, fixture.runs)
        assertTrue(fixture.log.claim("t-wait-cancel"))
    }

    @Test
    fun `a run posts one progress, one result and the approval notice`() = runBlocking {
        val fixture = Fixture(locked = false, foreground = false)

        fixture.runner.handle(delivery("t-run"))

        assertEquals(
            listOf("task.ack", "task.progress", "task.result"),
            fixture.link.frames.map { it.type },
        )
        assertEquals("Done.", fixture.link.frames[2].body["summary"]?.jsonPrimitive?.contentOrNull)
        assertEquals(1, fixture.approvals)
        assertEquals(1, fixture.started)
        assertEquals(1, fixture.finished)
        assertEquals(1, fixture.services)
        assertTrue(fixture.busySeen)
        assertFalse(fixture.runGate.state.value.busy)
    }

    @Test
    fun `an admin action answers status-only with no progress and the answer stays local`() = runBlocking {
        val fixture = Fixture(locked = false, foreground = false)

        fixture.runner.handle(adminActionDelivery("t-admin"))

        assertEquals(
            listOf("task.ack", "task.result"),
            fixture.link.frames.map { it.type },
        )
        val reply = fixture.link.frames[1]
        assertEquals("task.result", reply.type)
        assertEquals("true", reply.body["plaintext"]?.jsonPrimitive?.contentOrNull)
        assertEquals(null, reply.body["summary"]?.jsonPrimitive?.contentOrNull)
        // The turn still ran under the approval policy; its answer stays local
        // (the Fixture's run result is the history/notification payload), not in the reply.
        assertEquals(1, fixture.runs)
        assertEquals(1, fixture.approvals)
        assertTrue(fixture.busySeen)
        assertEquals(1, fixture.started)
        assertEquals(1, fixture.finished)
    }

    @Test
    fun `a failing admin action replies with the stable code and no answer text`() = runBlocking {
        val fixture = Fixture(
            locked = false,
            foreground = false,
            result = TurnResult(
                answer = "The model failed with a private detail.",
                error = HopaError(ErrorCodes.MODEL, "a private failure detail"),
            ),
        )

        fixture.runner.handle(adminActionDelivery("t-admin-fail"))

        assertEquals(listOf("task.ack", "task.error"), fixture.link.frames.map { it.type })
        val reply = fixture.link.frames[1]
        assertEquals("task.error", reply.type)
        assertEquals("E_MODEL", reply.body["code"]?.jsonPrimitive?.contentOrNull)
        // The message is the stable code, never the answer or the failure
        // detail, so `relay()` persists nothing a device produced.
        assertEquals("E_MODEL", reply.body["message"]?.jsonPrimitive?.contentOrNull)
        assertFalse(reply.body["message"]?.jsonPrimitive?.contentOrNull.orEmpty().contains("private"))
    }

    @Test
    fun `a visible HOPA posts no approval notice`() = runBlocking {
        val fixture = Fixture(locked = false, foreground = true)

        fixture.runner.handle(delivery("t-visible"))

        assertEquals(0, fixture.approvals)
        assertEquals(1, fixture.runs)
    }

    @Test
    fun `a redelivery is acked but not run twice`() = runBlocking {
        val fixture = Fixture(locked = false)

        fixture.runner.handle(delivery("t-once"))
        fixture.runner.handle(delivery("t-once"))

        assertEquals(1, fixture.runs)
        assertEquals(1, fixture.services)
        assertFalse(fixture.log.claim("t-once"))
        assertEquals(
            listOf("task.ack", "task.progress", "task.result", "task.ack"),
            fixture.link.frames.map { it.type },
        )
    }

    @Test
    fun `the service and the wake bracket start before the surface is resolved`() = runBlocking {
        val fixture = Fixture(locked = false)

        fixture.runner.handle(delivery("t-order"))

        val surface = fixture.events.indexOf("surface")
        assertTrue(surface > 0)
        assertTrue(fixture.events.indexOf("service") < surface)
        assertTrue(fixture.events.indexOf("taskStarted") < surface)
    }

    @Test
    fun `a retryable model failure releases the id for a resend`() = runBlocking {
        val fixture = Fixture(
            locked = false,
            result = TurnResult(
                answer = "The model failed.",
                error = HopaError(ErrorCodes.MODEL, "model failed"),
            ),
        )

        fixture.runner.handle(delivery("t-model"))

        assertEquals("E_MODEL", fixture.link.frames.last().body["code"]?.jsonPrimitive?.contentOrNull)
        assertTrue(fixture.log.claim("t-model"))
    }

    @Test
    fun `a timed out run releases the id for a resend`() = runBlocking {
        val fixture = Fixture(locked = false, result = null)

        fixture.runner.handle(delivery("t-timeout"))

        assertEquals("E_BUDGET", fixture.link.frames.last().body["code"]?.jsonPrimitive?.contentOrNull)
        assertTrue(fixture.log.claim("t-timeout"))
    }

    @Test
    fun `a surface that never answers is a retryable device error`() = runBlocking {
        val fixture = Fixture(
            locked = false,
            surface = { awaitCancellation() },
            surfaceTimeoutMs = 50,
        )

        fixture.runner.handle(delivery("t-stall"))

        assertEquals(listOf("task.ack", "task.error"), fixture.link.frames.map { it.type })
        val error = fixture.link.frames[1]
        assertEquals("E_DEVICE", error.body["code"]?.jsonPrimitive?.contentOrNull)
        assertEquals("true", error.body["retryable"]?.jsonPrimitive?.contentOrNull)
        assertTrue(
            error.body["message"]?.jsonPrimitive?.contentOrNull.orEmpty()
                .contains("the screen did not answer in time"),
        )
        // The wake bracket opened before the resolve, so it has to close too.
        assertEquals(1, fixture.started)
        assertEquals(1, fixture.finished)
        assertEquals(0, fixture.runs)
        assertEquals(0, fixture.approvals)
        assertFalse(fixture.runGate.state.value.busy)
        // The id stays unclaimed, so the advised resend may run.
        assertTrue(fixture.log.claim("t-stall"))
    }

    @Test
    fun `a task after a stalled surface still runs`() = runBlocking {
        var stall = true
        val fixture = Fixture(
            locked = false,
            surfaceTimeoutMs = 50,
            surface = {
                if (stall) {
                    awaitCancellation()
                } else {
                    accessibilitySurface()
                }
            },
        )

        fixture.runner.handle(delivery("t-stalled"))
        stall = false
        fixture.runner.handle(delivery("t-next"))

        assertEquals(1, fixture.runs)
        assertEquals(
            listOf("task.ack", "task.error", "task.ack", "task.progress", "task.result"),
            fixture.link.frames.map { it.type },
        )
        assertFalse(fixture.runGate.state.value.busy)
    }

    @Test
    fun `each loop failure keeps its contract code and retryability`() = runBlocking {
        val cases = listOf(
            ErrorCodes.MODEL to ("E_MODEL" to true),
            ErrorCodes.DEVICE to ("E_DEVICE" to true),
            ErrorCodes.TIMEOUT to ("E_TIMEOUT" to true),
            ErrorCodes.SCHEMA to ("E_SCHEMA" to false),
            ErrorCodes.BLOCKED to ("E_BLOCKED" to false),
            ErrorCodes.POLICY to ("E_POLICY" to false),
        )

        cases.forEach { (code, expected) ->
            val fixture = Fixture(
                locked = false,
                result = TurnResult(
                    answer = "The run failed.",
                    error = HopaError(code, "failed"),
                ),
            )

            fixture.runner.handle(delivery("t-$code"))

            val error = fixture.link.frames.last()
            assertEquals("task.error", error.type)
            assertEquals(expected.first, error.body["code"]?.jsonPrimitive?.contentOrNull)
            assertEquals(
                expected.second.toString(),
                error.body["retryable"]?.jsonPrimitive?.contentOrNull,
            )
        }
    }

    @Test
    fun `a refused approval is an E_POLICY reply, not a result`() = runBlocking {
        val denied = RunRecord(
            runId = "run-t-approval",
            step = 0,
            traceId = "trace-t-approval",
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
        val fixture = Fixture(
            locked = false,
            result = TurnResult(answer = "I did not run that.", records = listOf(denied)),
        )

        fixture.runner.handle(delivery("t-approval"))

        val reply = fixture.link.frames.last()
        assertEquals("task.error", reply.type)
        assertEquals("E_POLICY", reply.body["code"]?.jsonPrimitive?.contentOrNull)
        assertEquals("false", reply.body["retryable"]?.jsonPrimitive?.contentOrNull)
        assertTrue(
            reply.body["message"]?.jsonPrimitive?.contentOrNull.orEmpty()
                .contains("approval"),
        )
    }

    @Test
    fun `cancelling a claimed run releases its id`() = runBlocking {
        val fixture = Fixture(locked = false, runOverride = { awaitCancellation() })

        val job = launch(Dispatchers.Default) { fixture.runner.handle(delivery("t-cancel")) }
        withTimeout(5_000) { while (!fixture.log.seen("t-cancel")) delay(20) }
        job.cancelAndJoin()

        assertTrue(fixture.log.claim("t-cancel"))
        assertFalse(fixture.runGate.state.value.busy)
        assertEquals(1, fixture.runs)
        assertEquals(1, fixture.started)
        assertEquals(1, fixture.finished)
        assertEquals("E_DEVICE", fixture.link.frames.last().body["code"]?.jsonPrimitive?.contentOrNull)
    }

    @Test
    fun `a sealed task runs with the goal it opened`() = runBlocking {
        val fixture = Fixture(locked = false, contentKey = GROUP_KEY)
        val frame = TaskDraft.create(
            GROUP_KEY,
            toDeviceId = "d1",
            fromDeviceId = "pc-1",
            goal = "open the settings app",
        ).copy(task = "t-sealed")

        fixture.runner.handle(frame)

        assertEquals(
            listOf("task.ack", "task.progress", "task.result"),
            fixture.link.frames.map { it.type },
        )
        assertEquals("open the settings app", fixture.goalSeen)
        assertEquals("Done.", fixture.link.frames.last().body["summary"]?.jsonPrimitive?.contentOrNull)
        assertFalse(fixture.log.claim("t-sealed"))
    }

    @Test
    fun `a plaintext task still runs when the phone holds a content key`() = runBlocking {
        val fixture = Fixture(locked = false, contentKey = GROUP_KEY)

        fixture.runner.handle(delivery("t-plain"))

        assertEquals(1, fixture.runs)
        assertEquals("open settings", fixture.goalSeen)
    }

    @Test
    fun `a sealed task under another key is refused and stays unprocessed`() = runBlocking {
        val fixture = Fixture(locked = false, contentKey = GROUP_KEY)
        val frame = TaskDraft.create(
            ByteArray(32) { (it + 40).toByte() },
            toDeviceId = "d1",
            fromDeviceId = "pc-1",
            goal = "open settings",
        ).copy(task = "t-wrong")

        fixture.runner.handle(frame)

        assertEquals(listOf("task.ack", "task.error"), fixture.link.frames.map { it.type })
        val error = fixture.link.frames[1]
        assertEquals("E_SCHEMA", error.body["code"]?.jsonPrimitive?.contentOrNull)
        assertEquals("the task could not be opened", error.body["message"]?.jsonPrimitive?.contentOrNull)
        assertEquals("false", error.body["retryable"]?.jsonPrimitive?.contentOrNull)
        assertEquals(0, fixture.runs)
        // The id is not claimed, so the person can send it again after a re-pair.
        assertTrue(fixture.log.claim("t-wrong"))
    }
}

private val GROUP_KEY = ByteArray(32) { (it + 1).toByte() }

private fun delivery(id: String): BackendEnvelope = BackendEnvelope(
    id = "e-$id",
    type = "task.create",
    ts = 0,
    trace = "trace-$id",
    from = "server",
    to = "d1",
    task = id,
    body = buildJsonObject { put("goal", "open settings") },
)

private fun adminActionDelivery(id: String): BackendEnvelope = BackendEnvelope(
    id = "e-$id",
    type = "admin.action",
    ts = 0,
    trace = "trace-$id",
    from = "server",
    to = "d1",
    task = id,
    body = buildJsonObject { put("goal", "open settings") },
)

private fun log(): ProcessedTaskLog {
    var stored: Map<String, Long> = emptyMap()
    return ProcessedTaskLog(load = { stored }, save = { stored = it })
}

private fun accessibilitySurface(): ScreenSourceDevice = ScreenSourceDevice(
    sources = listOf(ScreenSource("accessibility", StubDevice(), budgetMs = 50)),
    fallback = UnavailableDevicePort(),
)

private fun noSurface(): ScreenSourceDevice = ScreenSourceDevice(
    sources = emptyList(),
    fallback = UnavailableDevicePort(),
)

private class Fixture(
    locked: Boolean,
    private val foreground: Boolean = true,
    busy: Boolean = false,
    surface: suspend () -> ScreenSourceDevice = { accessibilitySurface() },
    private val result: TurnResult? = TurnResult("Done."),
    surfaceTimeoutMs: Long = 25_000L,
    private val gateWaitTimeoutMs: Long = 25_000L,
    private val runOverride: (suspend () -> TurnResult?)? = null,
    contentKey: ByteArray? = null,
) {
    val link = RecordingLink()
    val log = log()
    val runGate = RunGate().apply {
        if (busy) {
            claim("pre-existing", RunSource.CHAT)
        }
    }
    val events = mutableListOf<String>()
    @Volatile var runs = 0
    @Volatile var resolutions = 0
    @Volatile var approvals = 0
    @Volatile var started = 0
    @Volatile var finished = 0
    @Volatile var services = 0
    @Volatile var busySeen = false
    @Volatile var goalSeen = ""

    val runner = RemoteTaskRunner(
        deviceId = { "d1" },
        link = { link },
        processed = log,
        settings = { AppSettings(screenPath = "auto", accessibilityAllowed = true) },
        contentKey = { contentKey },
        surfaces = {
            resolutions += 1
            events += "surface"
            surface()
        },
        screen = {
            RemoteScreenState(
                screenOn = true,
                keyguardLocked = locked,
                accessibilityOn = true,
                accessibilityBound = true,
            )
        },
        runGate = runGate,
        foreground = { foreground },
        startService = {
            services += 1
            events += "service"
        },
        stopService = {},
        postApproval = { approvals += 1 },
        releaseSurface = {},
        run = { request ->
            runs += 1
            busySeen = runGate.state.value.busy
            events += "run"
            goalSeen = request.goal
            runOverride?.invoke() ?: result
        },
        taskStarted = {
            started += 1
            events += "taskStarted"
        },
        taskFinished = { finished += 1 },
        surfaceTimeoutMs = surfaceTimeoutMs,
        gateWaitTimeoutMs = gateWaitTimeoutMs,
    )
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
    override suspend fun foreground(): String = "com.hopa.android"
    override suspend fun screenshot(): ByteArray? = null
    override suspend fun apps(): List<InstalledApp> = emptyList()
}
