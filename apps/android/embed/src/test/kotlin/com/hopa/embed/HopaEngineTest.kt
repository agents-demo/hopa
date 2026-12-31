package com.hopa.embed

import com.hopa.agent.action.ApprovalPolicy
import com.hopa.approval.UiApprovalGateway
import com.hopa.capabilities.display.client.HelperSupervisor
import com.hopa.catalog.data.ApprovalPolicyData
import com.hopa.catalog.store.CatalogSnapshot
import com.hopa.contracts.error.ErrorCodes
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
import com.hopa.runlog.record.RunRecordFactory
import com.hopa.runlog.store.InMemoryRunRecorder
import com.hopa.runlog.trail.InMemoryDecisionTrail
import com.hopa.runtime.RunGate
import com.hopa.runtime.RunSource
import com.hopa.stores.AppSettings
import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import kotlin.reflect.full.memberProperties

@OptIn(ExperimentalCoroutinesApi::class)
class HopaEngineTest {
    private class FakeClock : Clock {
        override fun nowMillis(): Long = 1_000L

        override suspend fun sleep(millis: Long) = Unit
    }

    private class ScriptedModel(
        private val replies: List<String>,
        private val usage: ModelUsage = ModelUsage(promptTokens = 3, completionTokens = 2, totalTokens = 5),
    ) : ModelPort {
        var calls = 0
            private set

        override suspend fun complete(request: ModelRequest): ModelReply {
            val text = replies[minOf(calls, replies.lastIndex)]
            calls += 1
            return ModelReply(text, usage)
        }
    }

    private class GateModel : ModelPort {
        val firstEntered = CompletableDeferred<Unit>()
        val releaseFirst = CompletableDeferred<Unit>()
        var calls = 0
            private set

        override suspend fun complete(request: ModelRequest): ModelReply {
            calls += 1
            if (calls == 1) {
                firstEntered.complete(Unit)
                releaseFirst.await()
                return ModelReply("""{"say":"first","done":true,"needUser":false}""")
            }
            return ModelReply("""{"say":"second","done":true,"needUser":false}""")
        }
    }

    private class ThrowingModel : ModelPort {
        override suspend fun complete(request: ModelRequest): ModelReply =
            throw IOException("provider down")
    }

    private class SlowModel : ModelPort {
        override suspend fun complete(request: ModelRequest): ModelReply {
            delay(500_000)
            return ModelReply("""{"say":"late","done":true,"needUser":false}""")
        }
    }

    private class FakeSystem : SystemPort {
        val messages = mutableListOf<String>()

        override suspend fun setAlarm(hour: Int, minute: Int, label: String) = Unit

        override suspend fun setTimer(seconds: Int, label: String) = Unit

        override suspend fun addEvent(
            title: String,
            startMillis: Long,
            endMillis: Long,
            description: String,
            appPackage: String,
        ) = Unit

        override suspend fun openLink(url: String) = Unit

        override suspend fun share(text: String) = Unit

        override suspend fun sendMessage(target: String, text: String) {
            messages += "$target:$text"
        }

        override suspend fun call(number: String) = Unit

        override suspend fun delete(query: String) = Unit

        override suspend fun uninstall(packageName: String) = Unit
    }

    private class FakeDevice(
        private val screens: List<Observation>,
    ) : DevicePort {
        private var index = 0
        val taps = mutableListOf<String>()
        val launches = mutableListOf<String>()
        val functions = mutableListOf<String>()
        var tapError: Throwable? = null
        var onTap: (() -> Unit)? = null

        override suspend fun observe(): Observation = screens[index.coerceAtMost(screens.lastIndex)]

        override suspend fun tap(ref: String?, x: Int?, y: Int?) {
            taps += ref ?: "$x,$y"
            onTap?.invoke()
            tapError?.let { throw it }
            if (index < screens.lastIndex) index += 1
        }

        override suspend fun type(text: String, ref: String?) = Unit

        override suspend fun swipe(fromX: Int, fromY: Int, toX: Int, toY: Int, velocity: Int) = Unit

        override suspend fun pressBack() = Unit

        override suspend fun pressHome() = Unit

        override suspend fun launch(packageName: String) {
            launches += packageName
            if (index < screens.lastIndex) index += 1
        }

        override suspend fun stop(packageName: String) = Unit

        override suspend fun foreground(): String = "com.android.settings"

        override suspend fun screenshot(): ByteArray? = null

        override suspend fun apps(): List<InstalledApp> = emptyList()

        override suspend fun appFunction(packageName: String, function: String, parameters: String): String {
            functions += "$packageName:$function"
            return "ok"
        }
    }

    private class TestStatusSource(
        var model: ModelState = ModelState.READY,
        var screenAccess: Boolean = true,
        var hidden: Boolean = false,
        var hiddenCheck: (() -> Boolean)? = null,
        var modelProvider: (() -> ModelState)? = null,
    ) : EngineStatusSource {
        override fun model(): ModelState = modelProvider?.invoke() ?: model

        override fun screenAccess(): Boolean = screenAccess

        override fun hiddenScreen(): Boolean = hiddenCheck?.invoke() ?: hidden
    }

    private class RecordingListener : TurnListener {
        val events = mutableListOf<String>()
        val progress = mutableListOf<Pair<String, String>>()
        val approvals = mutableListOf<ApprovalView>()
        val closed = mutableListOf<Triple<String, String, String>>()
        val done = mutableListOf<TurnSummary>()
        private val approvalSignals = mutableMapOf<String, CompletableDeferred<ApprovalView>>()
        private val doneSignals = mutableMapOf<String, CompletableDeferred<TurnSummary>>()

        fun signalApproval(turnId: String): CompletableDeferred<ApprovalView> {
            val signal = approvalSignals.getOrPut(turnId) { CompletableDeferred() }
            approvals.firstOrNull { it.turnId == turnId }?.let { if (!signal.isCompleted) signal.complete(it) }
            return signal
        }

        fun signalDone(turnId: String): CompletableDeferred<TurnSummary> {
            val signal = doneSignals.getOrPut(turnId) { CompletableDeferred() }
            done.firstOrNull { it.turnId == turnId }?.let { if (!signal.isCompleted) signal.complete(it) }
            return signal
        }

        override fun onProgress(turnId: String, line: String) {
            events += "progress:$turnId:$line"
            progress += turnId to line
        }

        override fun onApproval(turnId: String, approval: ApprovalView) {
            events += "approval:$turnId:${approval.requestId}"
            approvals += approval
            approvalSignals[turnId]?.let { if (!it.isCompleted) it.complete(approval) }
        }

        override fun onApprovalClosed(turnId: String, requestId: String, outcome: String) {
            events += "closed:$turnId:$requestId:$outcome"
            closed += Triple(turnId, requestId, outcome)
        }

        override fun onDone(turnId: String, summary: TurnSummary) {
            events += "done:$turnId:${summary.error?.code ?: "ok"}"
            done += summary
            doneSignals[turnId]?.let { if (!it.isCompleted) it.complete(summary) }
        }

        fun linesFor(turnId: String): List<String> =
            progress.filter { it.first == turnId }.map { it.second }
    }

    private class Fixture(
        val engine: HopaEngine,
        val host: EmbeddedTurnHost,
        val gate: RunGate,
        val device: FakeDevice,
        val recorder: InMemoryRunRecorder,
        val status: TestStatusSource,
        val gateway: UiApprovalGateway,
    )

    private val snapshot = CatalogSnapshot(
        version = "test",
        catalog = emptyList(),
        sites = emptyList(),
        approval = ApprovalPolicyData,
        promptRules = emptyList(),
    )

    private fun TestScope.fixture(
        replies: List<String> = listOf("""{"say":"done","done":true,"needUser":false}"""),
        screens: List<Observation> = listOf(labelled("Wi-Fi")),
        gatewayTimeoutMillis: Long = 50L,
        config: EngineConfig = EngineConfig(),
        status: TestStatusSource = TestStatusSource(),
        model: ModelPort? = null,
        fallbackModel: ModelPort? = null,
        device: FakeDevice? = null,
        policy: () -> ApprovalPolicy = { ApprovalPolicy() },
        system: SystemPort? = null,
        backendAuth: BackendAuth? = null,
        backendDevices: BackendDevices? = null,
    ): Fixture {
        val clock = FakeClock()
        val recorder = InMemoryRunRecorder()
        val gateway = UiApprovalGateway(timeoutMillis = gatewayTimeoutMillis)
        val fakeDevice = device ?: FakeDevice(screens)
        val container = EngineContainer(
            model = model ?: ScriptedModel(replies),
            fallbackModel = fallbackModel,
            browser = null,
            system = system,
            comparisons = null,
            policy = policy,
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
        val settings = AppSettings(
            provider = "openai",
            endpoint = "https://api.example.com/v1",
            model = "test-model",
            instantCommands = false,
            replaySkills = false,
            stepSource = "model",
        )
        val executor = EmbeddedTurnExecutor(
            container = container,
            config = config,
            context = {
                EmbeddedTurnContext(
                    device = fakeDevice,
                    surfaceName = if (status.screenAccess()) "accessibility" else "fallback",
                    screenAccess = status.screenAccess(),
                    settings = settings,
                )
            },
        )
        val gate = RunGate()
        val host = EmbeddedTurnHost(
            scope = backgroundScope,
            dispatch = { task -> task() },
            modelState = { status.model() },
            screenAccess = { status.screenAccess() },
            nowMillis = { clock.nowMillis() },
            gateway = gateway,
            executor = executor,
            runGate = gate,
        )
        val engine = HopaEngine.create(
            statusSource = status,
            host = host,
            backendAuth = backendAuth,
            backendDevices = backendDevices,
        )
        return Fixture(engine, host, gate, fakeDevice, recorder, status, gateway)
    }

    @Suppress("UNCHECKED_CAST")
    private fun turnsOf(host: EmbeddedTurnHost): Map<String, Any> {
        val field = EmbeddedTurnHost::class.java.getDeclaredField("turns")
        field.isAccessible = true
        return field.get(host) as Map<String, Any>
    }

    private fun attachmentsOf(record: Any): List<*> {
        val field = record.javaClass.getDeclaredField("attachments")
        field.isAccessible = true
        return field.get(record) as List<*>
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

    private fun paymentScreen(): Observation = Observation(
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

    private fun doneReply(say: String): String =
        """{"say":"$say","done":true,"needUser":false}"""

    private fun tapReply(ref: String): String = """{"kind":"ui.tap","ref":"$ref"}"""

    @Test
    fun `progress events and a done summary arrive through the listener`() = runTest {
        val fixture = fixture(
            model = ScriptedModel(
                listOf(
                    """{"kind":"ui.launch","app":"com.android.settings"}""",
                    doneReply("Settings is open."),
                ),
                ModelUsage(promptTokens = 3, completionTokens = 2, totalTokens = 5),
            ),
        )
        val listener = RecordingListener()

        fixture.engine.startTurn("t1", "Open Settings", listener)
        val summary = listener.signalDone("t1").await()

        assertEquals("Settings is open.", summary.answer)
        assertEquals("MODEL", summary.source)
        assertNull(summary.error)
        assertEquals(6, summary.usage.inputTokens)
        assertEquals(4, summary.usage.outputTokens)
        assertEquals(listOf("com.android.settings"), fixture.device.launches)
        assertTrue(listener.linesFor("t1").isNotEmpty())
        assertTrue(listener.linesFor("t1").first().contains("step 1"))
        assertEquals(1, listener.done.size)
        assertTrue(summary.steps.isNotEmpty())
    }

    @Test
    fun `an allowed payment approval runs the action and closes as allowed`() = runTest {
        val fixture = fixture(
            screens = listOf(paymentScreen()),
            replies = listOf(
                """{"kind":"payment.checkout","ref":"e1"}""",
                doneReply("Paid."),
            ),
        )
        val listener = RecordingListener()
        val approvalSignal = listener.signalApproval("t1")

        fixture.engine.startTurn("t1", "Buy coffee", listener)
        val approval = approvalSignal.await()

        assertTrue(approval.isPayment)
        assertFalse(approval.allowRemember)
        assertEquals("t1", approval.turnId)
        assertEquals("Confirm payment", approval.title)
        assertEquals("$25", approval.amount)
        assertEquals("Coffee", approval.merchant)
        assertTrue(approval.consequence.isNotBlank())
        assertEquals(1_050L, approval.expiresAt)

        fixture.engine.answerApproval(approval.requestId, allow = true)
        val summary = listener.signalDone("t1").await()

        assertEquals(listOf("e1"), fixture.device.taps)
        assertEquals(Triple("t1", approval.requestId, "allowed"), listener.closed.single())
        assertNull(summary.error)
        assertEquals(1, listener.done.size)
        val record = fixture.recorder.records("t1").single()
        assertTrue(record.executed)
        assertEquals(true, record.approved)
    }

    @Test
    fun `a denied approval runs nothing and records approved false`() = runTest {
        val fixture = fixture(
            screens = listOf(paymentScreen()),
            replies = listOf(
                """{"kind":"payment.checkout","ref":"e1"}""",
                doneReply("I did not run that."),
            ),
        )
        val listener = RecordingListener()
        val approvalSignal = listener.signalApproval("t1")

        fixture.engine.startTurn("t1", "Buy coffee", listener)
        val approval = approvalSignal.await()
        fixture.engine.answerApproval(approval.requestId, allow = false)
        listener.signalDone("t1").await()

        assertTrue(fixture.device.taps.isEmpty())
        assertEquals(Triple("t1", approval.requestId, "denied"), listener.closed.single())
        val record = fixture.recorder.records("t1").single()
        assertFalse(record.executed)
        assertEquals(false, record.approved)
        assertEquals(ErrorCodes.REFUSED, record.error)
        assertEquals(1, listener.done.size)
    }

    @Test
    fun `an unanswered approval expires as denied and ignores a late answer`() = runTest {
        val fixture = fixture(
            screens = listOf(paymentScreen()),
            gatewayTimeoutMillis = 50L,
            replies = listOf(
                """{"kind":"payment.checkout","ref":"e1"}""",
                doneReply("I did not run that."),
            ),
        )
        val listener = RecordingListener()
        val approvalSignal = listener.signalApproval("t1")

        fixture.engine.startTurn("t1", "Buy coffee", listener)
        val approval = approvalSignal.await()
        advanceTimeBy(100)
        runCurrent()
        val summary = listener.signalDone("t1").await()

        assertTrue(fixture.device.taps.isEmpty())
        assertEquals(Triple("t1", approval.requestId, "expired"), listener.closed.single())
        assertEquals(ErrorCodes.REFUSED, summary.error?.code)
        val record = fixture.recorder.records("t1").single()
        assertFalse(record.executed)
        assertEquals(false, record.approved)
        assertEquals(ErrorCodes.REFUSED, record.error)
        assertEquals(1, listener.done.size)
        assertEquals(
            listOf("approval", "closed", "done"),
            listener.events.map { it.substringBefore(':') },
        )

        fixture.engine.answerApproval(approval.requestId, allow = true)
        runCurrent()
        assertEquals(1, listener.closed.size)
        assertEquals(1, listener.done.size)
        assertTrue(fixture.device.taps.isEmpty())
    }

    @Test
    fun `remember is ignored for a payment approval`() = runTest {
        val fixture = fixture(
            screens = listOf(paymentScreen()),
            replies = listOf(
                """{"kind":"payment.checkout","ref":"e1"}""",
                doneReply("Paid."),
            ),
        )
        val listener = RecordingListener()
        val approvalSignal = listener.signalApproval("t1")

        fixture.engine.startTurn("t1", "Buy coffee", listener)
        val approval = approvalSignal.await()
        assertFalse(approval.allowRemember)

        fixture.engine.answerApproval(approval.requestId, allow = true, remember = true)
        listener.signalDone("t1").await()

        assertEquals(listOf("e1"), fixture.device.taps)
        assertEquals(Triple("t1", approval.requestId, "allowed"), listener.closed.single())
    }

    @Test
    fun `a sensitive approval offers remember and still runs when remembered`() = runTest {
        val fixture = fixture(
            screens = listOf(labelled("Notes")),
            replies = listOf(
                """{"kind":"app.function","app":"com.example.notes","ref":"addNote","text":"{}"}""",
                doneReply("Added."),
            ),
        )
        val listener = RecordingListener()
        val approvalSignal = listener.signalApproval("t1")

        fixture.engine.startTurn("t1", "Add a note", listener)
        val approval = approvalSignal.await()

        assertFalse(approval.isPayment)
        assertTrue(approval.allowRemember)

        fixture.engine.answerApproval(approval.requestId, allow = true, remember = true)
        listener.signalDone("t1").await()

        assertEquals(listOf("com.example.notes:addNote"), fixture.device.functions)
        assertEquals(Triple("t1", approval.requestId, "allowed"), listener.closed.single())
    }

    @Test
    fun `stopAll stops one running and one queued turn with one done each`() = runTest {
        val model = GateModel()
        val fixture = fixture(model = model)
        val first = RecordingListener()
        val second = RecordingListener()
        val firstDone = first.signalDone("t1")
        val secondDone = second.signalDone("t2")

        fixture.engine.startTurn("t1", "first", first)
        model.firstEntered.await()
        fixture.engine.startTurn("t2", "second", second)
        fixture.host.stopAll()

        val firstSummary = withTimeout(1_000) { firstDone.await() }
        val secondSummary = withTimeout(1_000) { secondDone.await() }

        assertEquals("STOPPED", firstSummary.error?.code)
        assertEquals("STOPPED", secondSummary.error?.code)
        assertEquals(1, first.done.size)
        assertEquals(1, second.done.size)
        assertEquals(1, model.calls)
        assertFalse(fixture.engine.status().busy)
        runCurrent()
        assertEquals(1, first.done.size)
        assertEquals(1, second.done.size)
    }

    @Test
    fun `stop immediately after startTurn finishes the queued turn as STOPPED`() = runTest {
        val model = ScriptedModel(listOf(doneReply("must not run")))
        val fixture = fixture(model = model)
        val listener = RecordingListener()

        fixture.engine.startTurn("t1", "Hello", listener)
        fixture.engine.stop("t1")
        val summary = withTimeout(1_000) { listener.signalDone("t1").await() }

        assertEquals("STOPPED", summary.error?.code)
        assertEquals(0, model.calls)
        assertEquals(1, listener.done.size)
        assertFalse(fixture.engine.status().busy)
        runCurrent()
        assertEquals(1, listener.done.size)
    }

    @Test
    fun `stop during an open approval closes it and finishes STOPPED promptly`() = runTest {
        val fixture = fixture(
            screens = listOf(paymentScreen()),
            gatewayTimeoutMillis = 60_000L,
            replies = listOf(
                """{"kind":"payment.checkout","ref":"e1"}""",
                doneReply("Paid."),
            ),
        )
        val listener = RecordingListener()
        val approvalSignal = listener.signalApproval("t1")

        fixture.engine.startTurn("t1", "Buy coffee", listener)
        val approval = approvalSignal.await()
        fixture.engine.stop("t1")

        val summary = withTimeout(1_000) { listener.signalDone("t1").await() }

        assertEquals("STOPPED", summary.error?.code)
        assertTrue(fixture.device.taps.isEmpty())
        assertEquals(1, listener.done.size)
        assertEquals(1, listener.closed.size)
        assertTrue(listener.closed.single().third in setOf("denied", "expired"))
        assertNull(fixture.gateway.question.value)
        assertFalse(fixture.engine.status().busy)

        fixture.engine.answerApproval(approval.requestId, allow = true)
        runCurrent()
        assertTrue(fixture.device.taps.isEmpty())
        assertEquals(1, listener.done.size)
        assertEquals(1, listener.closed.size)
    }

    @Test
    fun `an unknown requestId is ignored while an approval is open`() = runTest {
        val fixture = fixture(
            screens = listOf(paymentScreen()),
            gatewayTimeoutMillis = 60_000L,
            replies = listOf(
                """{"kind":"payment.checkout","ref":"e1"}""",
                doneReply("Paid."),
            ),
        )
        val listener = RecordingListener()
        val approvalSignal = listener.signalApproval("t1")

        fixture.engine.startTurn("t1", "Buy coffee", listener)
        val approval = approvalSignal.await()

        fixture.engine.answerApproval("req-unknown", allow = true)
        runCurrent()
        assertTrue(fixture.device.taps.isEmpty())
        assertTrue(listener.closed.isEmpty())
        assertTrue(listener.done.isEmpty())
        assertNotNull(fixture.gateway.question.value)

        fixture.engine.answerApproval(approval.requestId, allow = true)
        val summary = withTimeout(1_000) { listener.signalDone("t1").await() }
        assertNull(summary.error)
        assertEquals(listOf("e1"), fixture.device.taps)
        assertEquals(Triple("t1", approval.requestId, "allowed"), listener.closed.single())
    }

    @Test
    fun `finished turns clear listener attachments and stay bounded`() = runTest {
        val fixture = fixture(model = ScriptedModel(listOf(doneReply("ok"))))
        val first = RecordingListener()
        fixture.engine.startTurn("t1", "Hello", first)
        withTimeout(1_000) { first.signalDone("t1").await() }

        val turn = turnsOf(fixture.host)["t1"]!!
        assertTrue(attachmentsOf(turn).isEmpty())

        repeat(55) { index ->
            val listener = RecordingListener()
            val id = "turn-$index"
            fixture.engine.startTurn(id, "Hello", listener)
            withTimeout(1_000) { listener.signalDone(id).await() }
        }
        assertTrue(turnsOf(fixture.host).size <= 50)

        val old = RecordingListener()
        fixture.engine.replay("t1", old)
        runCurrent()
        assertTrue(old.events.isEmpty())

        val latest = RecordingListener()
        fixture.engine.replay("turn-54", latest)
        runCurrent()
        assertEquals(1, latest.done.size)
        val again = RecordingListener()
        fixture.engine.replay("turn-54", again)
        runCurrent()
        assertEquals(1, again.done.size)
    }

    @Test
    fun `stop stops before the next step and fires one done`() = runTest {
        val device = FakeDevice(listOf(labelled("Wi-Fi")))
        val fixture = fixture(
            device = device,
            replies = listOf(tapReply("e1"), tapReply("e2"), doneReply("done")),
        )
        device.onTap = { fixture.engine.stop("t1") }
        val listener = RecordingListener()

        fixture.engine.startTurn("t1", "Tap twice", listener)
        val summary = listener.signalDone("t1").await()

        assertEquals(listOf("e1"), device.taps)
        assertEquals("STOPPED", summary.error?.code)
        assertEquals(1, listener.done.size)

        fixture.engine.stop("t1")
        fixture.engine.stop("unknown")
        runCurrent()
        assertEquals(1, listener.done.size)
    }

    @Test
    fun `overlay ask is refused while a chat turn holds the shared gate`() = runTest {
        val model = GateModel()
        val fixture = fixture(model = model)
        val first = RecordingListener()
        val firstDone = first.signalDone("t1")

        fixture.engine.startTurn("t1", "first", first)
        model.firstEntered.await()

        assertTrue(fixture.gate.state.value.busy)
        assertFalse(fixture.gate.claim("overlay ask", RunSource.OVERLAY))

        model.releaseFirst.complete(Unit)
        firstDone.await()

        assertFalse(fixture.gate.state.value.busy)
        assertTrue(fixture.gate.claim("overlay ask", RunSource.OVERLAY))
    }

    @Test
    fun `a chat turn started during an overlay run queues then runs when the gate frees`() = runTest {
        val model = ScriptedModel(listOf(doneReply("after overlay")))
        val fixture = fixture(model = model)
        val listener = RecordingListener()
        assertTrue(fixture.gate.claim("overlay run", RunSource.OVERLAY))

        fixture.engine.startTurn("t1", "hello", listener)
        advanceUntilIdle()

        assertEquals(0, model.calls)
        assertTrue(listener.done.isEmpty())
        assertTrue(fixture.engine.status().busy)

        val done = listener.signalDone("t1")
        fixture.gate.finish()
        val summary = withTimeout(1_000) { done.await() }

        assertEquals(1, model.calls)
        assertEquals("after overlay", summary.answer)
        assertFalse(fixture.gate.state.value.busy)
    }

    @Test
    fun `the host stays busy while an overlay holds the gate and reports idle when it frees`() = runTest {
        val fixture = fixture()
        var idle = 0
        fixture.host.addIdleListener { idle++ }

        assertTrue(fixture.gate.claim("overlay run", RunSource.OVERLAY))
        runCurrent()
        assertTrue(fixture.host.isBusy)
        assertTrue(fixture.engine.status().busy)

        fixture.gate.finish()
        runCurrent()

        assertFalse(fixture.host.isBusy)
        assertFalse(fixture.engine.status().busy)
        assertEquals(1, idle)
    }

    @Test
    fun `a queued second turn waits and runs after the first`() = runTest {
        val model = GateModel()
        val fixture = fixture(model = model)
        val first = RecordingListener()
        val second = RecordingListener()
        val firstDone = first.signalDone("t1")
        val secondDone = second.signalDone("t2")

        fixture.engine.startTurn("t1", "first", first)
        model.firstEntered.await()
        fixture.engine.startTurn("t2", "second", second)

        assertEquals(listOf("Waiting for the current turn"), second.linesFor("t2"))
        assertFalse(secondDone.isCompleted)
        assertTrue(fixture.engine.status().busy)

        model.releaseFirst.complete(Unit)
        val firstSummary = firstDone.await()
        val secondSummary = secondDone.await()

        assertEquals("first", firstSummary.answer)
        assertEquals("second", secondSummary.answer)
        assertEquals(2, model.calls)
        assertEquals(1, first.done.size)
        assertEquals(1, second.done.size)
        assertFalse(fixture.engine.status().busy)
    }

    @Test
    fun `replay redelivers recorded events and a pending approval to a new listener`() = runTest {
        val fixture = fixture(
            screens = listOf(paymentScreen()),
            replies = listOf(
                """{"kind":"ui.launch","app":"com.android.settings"}""",
                """{"kind":"payment.checkout","ref":"e1"}""",
                doneReply("Paid."),
            ),
        )
        val first = RecordingListener()
        val approvalSignal = first.signalApproval("t1")
        fixture.engine.startTurn("t1", "Open and pay", first)
        val approval = approvalSignal.await()

        val pendant = RecordingListener()
        fixture.engine.replay("t1", pendant)
        assertEquals(first.events, pendant.events)
        assertEquals(approval, pendant.approvals.single())
        assertTrue(pendant.linesFor("t1").isNotEmpty())

        fixture.engine.answerApproval(approval.requestId, allow = true)
        val summary = first.signalDone("t1").await()
        first.signalDone("t1").await()
        assertEquals(1, pendant.done.size)
        assertEquals(1, first.done.size)
        assertEquals(Triple("t1", approval.requestId, "allowed"), pendant.closed.single())
        assertEquals(summary, pendant.done.single())

        val finished = RecordingListener()
        fixture.engine.replay("t1", finished)
        assertEquals(
            listOf(
                "progress",
                "approval",
                "closed",
                "done",
            ),
            finished.events.map { it.substringBefore(':') },
        )
        assertEquals(1, finished.done.size)
        assertEquals(summary, finished.done.single())

        val before = finished.events.size
        fixture.engine.replay("t1", finished)
        runCurrent()
        assertEquals(before, finished.events.size)
        assertEquals(1, finished.done.size)

        val unknown = RecordingListener()
        fixture.engine.replay("missing", unknown)
        runCurrent()
        assertTrue(unknown.events.isEmpty())
    }

    @Test
    fun `status hiddenScreen uses health without starting the helper`() = runTest {
        var started = false
        var answers = true
        val supervisor = HelperSupervisor(
            ping = { answers },
            start = {
                started = true
                true
            },
            stop = {},
            pause = {},
        )
        val health = HiddenScreenHealth(supervisor)
        val status = TestStatusSource(hiddenCheck = { health.isRunning() })
        val fixture = fixture(status = status)

        val running = fixture.engine.status()
        assertTrue(running.hiddenScreen)
        assertFalse(started)

        answers = false
        val stopped = fixture.engine.status()
        assertFalse(stopped.hiddenScreen)
        assertFalse(started)
    }

    @Test
    fun `status reports model screen access hidden screen and busy`() = runTest {
        val status = TestStatusSource(
            model = ModelState.MISSING,
            screenAccess = false,
            hidden = true,
        )
        val fixture = fixture(status = status)

        assertEquals(
            EngineStatus(
                model = ModelState.MISSING,
                screenAccess = false,
                hiddenScreen = true,
                busy = false,
            ),
            fixture.engine.status(),
        )
    }

    @Test
    fun `a missing model fails with MODEL_MISSING and never calls the model`() = runTest {
        val model = ScriptedModel(listOf(doneReply("mock")))
        val fixture = fixture(model = model, status = TestStatusSource(model = ModelState.MISSING))
        val listener = RecordingListener()

        fixture.engine.startTurn("t1", "Hello", listener)
        val summary = listener.signalDone("t1").await()

        assertEquals("MODEL_MISSING", summary.error?.code)
        assertEquals(0, model.calls)
        assertEquals(0, fixture.device.launches.size)
        assertEquals(1, listener.done.size)
    }

    @Test
    fun `an invalid model fails with MODEL_INVALID`() = runTest {
        val model = ScriptedModel(listOf(doneReply("mock")))
        val fixture = fixture(model = model, status = TestStatusSource(model = ModelState.INVALID))
        val listener = RecordingListener()

        fixture.engine.startTurn("t1", "Hello", listener)
        val summary = listener.signalDone("t1").await()

        assertEquals("MODEL_INVALID", summary.error?.code)
        assertEquals(0, model.calls)
        assertEquals(1, listener.done.size)
    }

    @Test
    fun `an unexpected exception becomes ENGINE_FAILED with a safe message`() = runTest {
        val status = TestStatusSource(
            modelProvider = { throw IllegalStateException("secret sk-top-secret") },
        )
        val fixture = fixture(status = status)
        val listener = RecordingListener()

        fixture.engine.startTurn("t1", "Hello", listener)
        val summary = listener.signalDone("t1").await()

        assertEquals("ENGINE_FAILED", summary.error?.code)
        assertEquals(1, listener.done.size)
        assertFalse((summary.error?.message ?: "").contains("sk-top-secret"))
        assertFalse(summary.toString().contains("sk-top-secret"))
    }

    @Test
    fun `a provider failure passes the HOPA error code through`() = runTest {
        val fixture = fixture(model = ThrowingModel())
        val listener = RecordingListener()

        fixture.engine.startTurn("t1", "Hello", listener)
        val summary = listener.signalDone("t1").await()

        assertEquals(ErrorCodes.MODEL, summary.error?.code)
        assertEquals(1, listener.done.size)
    }

    @Test
    fun `an over-deadline turn ends with TIMEOUT`() = runTest {
        val fixture = fixture(model = SlowModel())
        val listener = RecordingListener()
        val done = listener.signalDone("t1")

        fixture.engine.startTurn("t1", "Slow goal", listener)
        advanceTimeBy(180_001)
        runCurrent()
        val summary = done.await()

        assertEquals("TIMEOUT", summary.error?.code)
        assertEquals(1, listener.done.size)
    }

    @Test
    fun `an unanswered approval at the production timeout expires before the turn deadline`() = runTest {
        val fixture = fixture(
            screens = listOf(paymentScreen()),
            gatewayTimeoutMillis = 120_000L,
            replies = listOf(
                """{"kind":"payment.checkout","ref":"e1"}""",
                doneReply("I did not run that."),
            ),
        )
        val listener = RecordingListener()
        val approvalSignal = listener.signalApproval("t1")

        fixture.engine.startTurn("t1", "Buy coffee", listener)
        val approval = approvalSignal.await()
        advanceTimeBy(120_001)
        runCurrent()
        val summary = listener.signalDone("t1").await()

        assertTrue(fixture.device.taps.isEmpty())
        assertEquals(Triple("t1", approval.requestId, "expired"), listener.closed.single())
        assertEquals(ErrorCodes.REFUSED, summary.error?.code)
        val record = fixture.recorder.records("t1").single()
        assertFalse(record.executed)
        assertEquals(false, record.approved)
        assertEquals(ErrorCodes.REFUSED, record.error)
        assertEquals(1, listener.done.size)
    }

    @Test
    fun `a step without screen access fails as NO_SCREEN_ACCESS`() = runTest {
        val device = FakeDevice(listOf(labelled("Wi-Fi")))
        device.tapError = IllegalStateException("accessibility is disabled in Android settings")
        val fixture = fixture(
            device = device,
            status = TestStatusSource(screenAccess = false),
            replies = listOf(tapReply("e1"), doneReply("I could not do that.")),
        )
        val listener = RecordingListener()

        fixture.engine.startTurn("t1", "Tap it", listener)
        val summary = listener.signalDone("t1").await()

        assertEquals("NO_SCREEN_ACCESS", summary.error?.code)
        assertTrue(device.taps.isNotEmpty())
        assertEquals(1, listener.done.size)
    }

    @Test
    fun `a text-only answer still works without screen access`() = runTest {
        val fixture = fixture(
            status = TestStatusSource(screenAccess = false),
            replies = listOf(doneReply("Here is a text answer.")),
        )
        val listener = RecordingListener()

        fixture.engine.startTurn("t1", "Explain Wi-Fi", listener)
        val summary = listener.signalDone("t1").await()

        assertNull(summary.error)
        assertEquals("Here is a text answer.", summary.answer)
    }

    @Test
    fun `cloud fallback is used only when configured`() = runTest {
        val fallback = ScriptedModel(listOf(doneReply("from fallback")))
        val fixture = fixture(
            model = ThrowingModel(),
            fallbackModel = fallback,
            config = EngineConfig(cloudFallback = true),
        )
        val listener = RecordingListener()

        fixture.engine.startTurn("t1", "Hello", listener)
        val summary = listener.signalDone("t1").await()

        assertEquals("from fallback", summary.answer)
        assertEquals(1, fallback.calls)

        val noFallback = fixture(
            model = ThrowingModel(),
            fallbackModel = ScriptedModel(listOf(doneReply("unused"))),
            config = EngineConfig(cloudFallback = false),
        )
        val second = RecordingListener()
        noFallback.engine.startTurn("t2", "Hello", second)
        val failed = second.signalDone("t2").await()
        assertEquals(ErrorCodes.MODEL, failed.error?.code)
    }

    @Test
    fun `planFirst is off in this feature even when configured`() = runTest {
        val fixture = fixture(config = EngineConfig(planFirst = true))
        val listener = RecordingListener()

        fixture.engine.startTurn("t1", "Open Settings", listener)
        val summary = listener.signalDone("t1").await()

        assertNull(summary.error)
        assertTrue(summary.answer.isNotBlank())
    }

    @Test
    fun `no public API type carries a key field`() {
        val forbidden = setOf("key", "apiKey", "modelKey", "secret")
        val types = listOf(
            EngineConfig::class,
            EngineStatus::class,
            ApprovalView::class,
            TurnSummary::class,
            TurnError::class,
            TurnUsage::class,
        )
        val names = types.flatMap { type -> type.memberProperties.map { it.name } }
        assertTrue(names.none { it in forbidden })
        assertNotNull(EngineStatus(ModelState.MISSING, false, false, false))
    }

    @Test
    fun `HopaEngine delegates backend auth methods to its auth seam`() = runTest {
        var configured: BackendConfig? = null
        val callbacks = mutableListOf<(BackendStatus) -> Unit>()
        var signOuts = 0
        var status: BackendStatus = BackendStatus.SIGNED_OUT
        val auth = object : BackendAuth {
            override fun configure(config: BackendConfig) {
                configured = config
            }

            override fun status(): BackendStatus = status

            override fun signIn(callback: (BackendStatus) -> Unit) {
                callbacks += callback
                status = BackendStatus.SIGNING_IN
            }

            override fun signOut() {
                signOuts += 1
                status = BackendStatus.SIGNED_OUT
            }
        }
        val fixture = fixture(backendAuth = auth)
        val provider = AssertionProvider { "assertion" }
        fixture.engine.configureBackend(BackendConfig("http://10.0.2.2:8081", provider))
        assertEquals("http://10.0.2.2:8081", configured?.baseUrl)
        assertEquals(provider, configured?.assertions)
        assertEquals(BackendStatus.SIGNED_OUT, fixture.engine.backendStatus())

        val observed = mutableListOf<BackendStatus>()
        fixture.engine.signInWithDigitalMate { observed += it }
        assertEquals(BackendStatus.SIGNING_IN, fixture.engine.backendStatus())
        assertEquals(1, callbacks.size)
        callbacks.single().invoke(BackendStatus.SIGNED_IN(keyHeld = true))
        assertEquals(listOf(BackendStatus.SIGNED_IN(keyHeld = true)), observed)

        fixture.engine.signOut()
        assertEquals(1, signOuts)
        assertEquals(BackendStatus.SIGNED_OUT, fixture.engine.backendStatus())
    }

    @Test
    fun `HopaEngine without a backend auth answers NO_ISSUER on sign in`() = runTest {
        val fixture = fixture()
        val callbacks = mutableListOf<BackendStatus>()
        fixture.engine.signInWithDigitalMate { callbacks += it }
        assertEquals(BackendStatus.ERROR("NO_ISSUER"), fixture.engine.backendStatus())
        assertEquals(listOf(BackendStatus.ERROR("NO_ISSUER")), callbacks)
        fixture.engine.signOut()
        assertEquals(BackendStatus.SIGNED_OUT, fixture.engine.backendStatus())
    }

    @Test
    fun `HopaEngine delegates device approval methods to its backend devices seam`() = runTest {
        val view = DeviceView("d2", "Studio", "windows", false, false, true)
        var devicesCallback: ((List<DeviceView>) -> Unit)? = null
        val allowed = mutableListOf<String>()
        val denied = mutableListOf<String>()
        var installed: BackendListener? = null
        val devices = object : BackendDevices {
            override fun devices(callback: (List<DeviceView>) -> Unit) {
                devicesCallback = callback
            }

            override fun allow(deviceId: String) {
                allowed += deviceId
            }

            override fun deny(deviceId: String) {
                denied += deviceId
            }

            override fun setListener(listener: BackendListener?) {
                installed = listener
            }
        }
        val fixture = fixture(backendDevices = devices)
        val observed = mutableListOf<List<DeviceView>>()
        fixture.engine.devices { observed += it }
        devicesCallback!!.invoke(listOf(view))
        assertEquals(listOf(listOf(view)), observed)

        fixture.engine.allowDevice("d2")
        assertEquals(listOf("d2"), allowed)
        fixture.engine.denyDevice("d2")
        assertEquals(listOf("d2"), denied)

        val backendListener = object : BackendListener {
            override fun onDeviceWaiting(device: DeviceView) = Unit
            override fun onRemoteTask(taskId: String, from: DeviceView, state: String, summary: String?) = Unit
        }
        fixture.engine.setBackendListener(backendListener)
        assertEquals(backendListener, installed)
        fixture.engine.setBackendListener(null)
        assertEquals(null, installed)
    }
}
