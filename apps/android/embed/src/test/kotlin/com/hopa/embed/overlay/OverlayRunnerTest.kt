package com.hopa.embed.overlay

import com.hopa.agent.turn.TurnOutcome
import com.hopa.agent.turn.TurnRequest
import com.hopa.agent.turn.TurnSource
import com.hopa.approval.ApprovalQuestion
import com.hopa.capabilities.accessibility.overlay.EntryActions
import com.hopa.capabilities.accessibility.overlay.EntryController
import com.hopa.capabilities.accessibility.overlay.EntryPersistence
import com.hopa.capabilities.accessibility.overlay.EntryState
import com.hopa.contracts.approval.ApprovalRequest
import com.hopa.contracts.chat.ChatMessage
import com.hopa.contracts.chat.Conversation
import com.hopa.contracts.error.ErrorCodes
import com.hopa.contracts.error.HopaError
import com.hopa.contracts.ports.DevicePort
import com.hopa.contracts.ports.InstalledApp
import com.hopa.contracts.wire.Action
import com.hopa.contracts.wire.Observation
import com.hopa.contracts.wire.ObservationNode
import com.hopa.contracts.wire.ScreenSize
import com.hopa.observation.source.ScreenSourceDevice
import com.hopa.runtime.RunGate
import com.hopa.runtime.RunSource
import com.hopa.stores.AppSettings
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

@OptIn(ExperimentalCoroutinesApi::class)
class OverlayRunnerTest {

    @Test
    fun `a blank foreground is refused and runs nothing`() = runTest {
        val fixture = Fixture(this, target = "")

        fixture.runner.ask("search for Prague hotels")
        advanceUntilIdle()

        assertEquals(
            EntryState.Result("I can't tell which app is in front, so I didn't run anything."),
            fixture.controller.state.value,
        )
        assertEquals(0, fixture.turnRuns)
        assertEquals(0, fixture.servicesStarted)
        assertFalse(fixture.gate.state.value.busy)
    }

    @Test
    fun `a server ask answers through the host port and never runs a HOPA turn`() = runTest {
        var readerCalls = 0
        val port = FakeHostAnswerPort(autoDone = "Use the Settings app.")
        val fixture = Fixture(
            this,
            router = EngineRouter({ AgentRoute.SERVER }, { false }, { port }),
            screenTextReader = ScreenTextReader {
                readerCalls += 1
                error("screen text must not be read when not wanted")
            },
        )

        fixture.runner.ask("How do I turn on dark mode?")
        advanceUntilIdle()

        assertEquals(0, fixture.turnRuns)
        assertEquals(0, fixture.servicesStarted)
        assertEquals(0, fixture.history.size)
        assertEquals(listOf("How do I turn on dark mode?"), port.questions)
        assertEquals(listOf("Shop"), port.appLabels)
        assertEquals(listOf(null), port.screenTexts)
        assertEquals(0, readerCalls)
        val state = fixture.controller.state.value as EntryState.Result
        assertTrue(state.text.contains("Use the Settings app."))
        assertTrue(state.text.contains("Answered by HOPA server"))
        assertTrue(state.text.contains("set up HOPA on this phone"))
        assertFalse(state.text.contains("Sent with what's on your screen"))
        assertEquals(listOf("user", "assistant"), fixture.messages.map { it.role })
        val finished = fixture.finishedRuns.single()
        assertEquals(RunEngine.SERVER, finished.engine)
        assertEquals(RunOutcome.DONE, finished.outcome)
    }

    @Test
    fun `a server ask passes wanted screen text and marks it sent`() = runTest {
        val port = FakeHostAnswerPort(wantsScreen = true, autoDone = "Dark mode is under Display.")
        val fixture = Fixture(
            this,
            router = EngineRouter({ AgentRoute.SERVER }, { false }, { port }),
            screenTextReader = ScreenTextReader {
                listOf(ScreenTextNode(text = "Settings", description = "Open settings"))
            },
        )

        fixture.runner.ask("Where is dark mode?")
        advanceUntilIdle()

        assertEquals(listOf("Shop\nSettings\nOpen settings"), port.screenTexts)
        val state = fixture.controller.state.value as EntryState.Result
        assertTrue(state.text.contains("Sent with what's on your screen"))
        assertEquals(0, fixture.turnRuns)
    }

    @Test
    fun `stopping a server ask calls the answer handle and finishes stopped`() = runTest {
        val port = FakeHostAnswerPort()
        val fixture = Fixture(
            this,
            router = EngineRouter({ AgentRoute.SERVER }, { false }, { port }),
        )

        fixture.runner.ask("Explain this screen")
        advanceUntilIdle()
        val handle = port.handles.single()
        assertEquals(0, fixture.turnRuns)

        fixture.runner.stop()
        advanceUntilIdle()

        assertEquals(1, handle.stops)
        assertEquals(EntryState.Result("Stopped.", "conv-1"), fixture.controller.state.value)
        assertEquals(RunOutcome.STOPPED, fixture.finishedRuns.single().outcome)
        assertFalse(fixture.gate.state.value.busy)
    }

    @Test
    fun `the overlay applies its configured approval timeout and restores the gateway default`() = runTest {
        val fixture = Fixture(this)
        val runner = OverlayRunner(
            this,
            fixture.deps,
            OverlayTestTexts.texts,
            approvalTimeoutMillis = 42_000L,
        ).also { it.controller = fixture.controller }

        runner.ask("search for Prague hotels")
        advanceUntilIdle()

        assertEquals(listOf(42_000L, 120_000L), fixture.approvalTimeouts)
    }

    @Test
    fun `a busy gate says to finish the other task`() = runTest {
        val fixture = Fixture(this, alreadyClaimed = true)

        fixture.runner.ask("search for Prague hotels")
        advanceUntilIdle()

        assertEquals(
            EntryState.Result("HOPA is busy right now. Finish the other task first."),
            fixture.controller.state.value,
        )
        assertEquals(0, fixture.turnRuns)
        assertEquals(0, fixture.servicesStarted)
    }

    @Test
    fun `a run passes the budget, phone access and the pinned accessibility surface`() = runTest {
        val fixture = Fixture(this, target = "com.shop", label = "Shop")

        fixture.runner.ask("search for Prague hotels")
        advanceUntilIdle()

        assertEquals(170_000L, fixture.capturedBudget)
        assertEquals(true, fixture.capturedPhoneAccess)
        val surface = fixture.capturedDevice!!
        surface.observe()
        assertEquals("accessibility", surface.sourceName)
    }

    @Test
    fun `a run over an app pins the device and forbids switching apps`() = runTest {
        val fixture = Fixture(this, target = "com.android.chrome", label = "Chrome")

        fixture.runner.ask("open ynet")
        advanceUntilIdle()

        assertTrue(fixture.capturedMemory!!.contains("do not switch apps"))
        assertEquals(false, fixture.capturedWebAvailable)
        assertEquals(true, fixture.capturedVisibleWeb)
        val surface = fixture.capturedDevice!!
        surface.observe()
        val thrown = runCatching { surface.launch("com.other") }.exceptionOrNull()
        assertTrue(thrown is LeftTargetException)
        assertEquals(1, fixture.cancelCalls)
    }

    @Test
    fun `a run over the launcher behaves like chat`() = runTest {
        val fixture = Fixture(
            this,
            target = "com.android.launcher3",
            label = "Launcher",
        )

        fixture.runner.ask("open chrome")
        advanceUntilIdle()

        assertFalse(fixture.capturedMemory!!.contains("do not switch apps"))
        assertTrue(fixture.capturedMemory!!.contains("you may open the app"))
        assertEquals(true, fixture.capturedWebAvailable)
        assertEquals(false, fixture.capturedVisibleWeb)
        val surface = fixture.capturedDevice!!
        surface.observe()
        surface.launch("com.other")
        assertEquals(0, fixture.cancelCalls)
        assertEquals(1, fixture.turnRuns)
    }

    @Test
    fun `leaving the target app stops with the left-app text`() = runTest {
        val fixture = Fixture(
            this,
            target = "com.shop",
            label = "Shop",
            turn = { _, _ -> throw LeftTargetException("com.shop", "com.other") },
        )

        fixture.runner.ask("search for Prague hotels")
        advanceUntilIdle()

        assertEquals(EntryState.Result("You left Shop, so I stopped."), fixture.controller.state.value)
    }

    @Test
    fun `leaving the target mid-run cancels the gate and stays silent`() = runTest {
        val gate = RunGate()
        var foreground = "com.shop"
        val fixture = Fixture(
            this,
            gate = gate,
            target = "com.shop",
            label = "Shop",
            foreground = { foreground },
            turn = { request, _ ->
                // The real loop swallows the guard's throw and then reads the
                // cancelled gate, so the fake replays that: observe (to select
                // the pinned source), leave the app, tap through the pinned
                // device, then return the "Stopped." the loop would return.
                request.device.observe()
                foreground = "com.other"
                runCatching { request.device.tap(null, null, null) }
                TurnOutcome(source = TurnSource.MODEL, answer = "Stopped.")
            },
        )

        fixture.runner.ask("search for Prague hotels")
        advanceUntilIdle()

        assertEquals(1, fixture.cancelCalls)
        assertEquals(EntryState.Result("You left Shop, so I stopped."), fixture.controller.state.value)
        assertTrue(fixture.spoken.isEmpty())
        assertEquals(listOf("user", "assistant"), fixture.messages.map { it.role })
    }

    @Test
    fun `a timed out turn shows its answer and leaves no approval card`() = runTest {
        val fixture = Fixture(
            this,
            question = MutableStateFlow(ApprovalQuestion(paymentRequest())),
            turn = { _, _ ->
                TurnOutcome(
                    source = TurnSource.MODEL,
                    answer = "I stopped after 2 minutes.",
                    error = HopaError(ErrorCodes.TIMEOUT, "the turn timed out"),
                )
            },
        )

        fixture.runner.ask("pay the shop")
        advanceUntilIdle()

        val state = fixture.controller.state.value
        assertTrue(state is EntryState.Result, "expected a result, got $state")
        assertTrue((state as EntryState.Result).text.contains("I stopped after"))
    }

    @Test
    fun `the conversation gets a user and an assistant message`() = runTest {
        val fixture = Fixture(this)

        fixture.runner.ask("search for Prague hotels")
        advanceUntilIdle()

        assertEquals(listOf("user", "assistant"), fixture.messages.map { it.role })
        assertEquals("search for Prague hotels", fixture.messages[0].text)
        assertEquals("Done.", fixture.messages[1].text)
        assertEquals("overlay", fixture.messages[1].proof?.path)
    }

    @Test
    fun `history is recorded with the overlay path`() = runTest {
        val fixture = Fixture(this)

        fixture.runner.ask("search for Prague hotels")
        advanceUntilIdle()

        assertEquals(1, fixture.history.size)
        assertEquals("overlay", fixture.history[0].path)
        assertEquals("search for Prague hotels", fixture.history[0].goal)
    }

    @Test
    fun `an approval question shows and resolves to the gateway`() = runTest {
        val question = MutableStateFlow<ApprovalQuestion?>(null)
        val proceed = CompletableDeferred<Unit>()
        val fixture = Fixture(
            this,
            question = question,
            turn = { _, _ ->
                question.value = ApprovalQuestion(paymentRequest())
                proceed.await()
                TurnOutcome(source = TurnSource.MODEL, answer = "Done.")
            },
        )

        fixture.runner.ask("pay the shop")
        advanceUntilIdle()

        val state = fixture.controller.state.value
        assertTrue(state is EntryState.Approval, "expected an approval, got $state")
        assertTrue((state as EntryState.Approval).isPayment)

        fixture.runner.resolveApproval(true)
        assertEquals(listOf(true), fixture.resolved)

        proceed.complete(Unit)
        advanceUntilIdle()
    }

    @Test
    fun `stop cancels the gate`() = runTest {
        val fixture = Fixture(this)

        fixture.runner.stop()

        assertTrue(fixture.gate.isCancelled())
    }

    @Test
    fun `a turn failure shows its message and finishes the gate`() = runTest {
        val fixture = Fixture(
            this,
            turn = { _, _ -> throw IllegalStateException("boom") },
        )

        fixture.runner.ask("search for Prague hotels")
        advanceUntilIdle()

        assertEquals(EntryState.Result("boom"), fixture.controller.state.value)
        assertTrue(!fixture.gate.state.value.busy)
        assertEquals(1, fixture.servicesStarted)
        assertEquals(1, fixture.servicesStopped)
    }

    @Test
    fun `a blank turn failure falls back to the generic message`() = runTest {
        val fixture = Fixture(
            this,
            turn = { _, _ -> throw IllegalStateException() },
        )

        fixture.runner.ask("search for Prague hotels")
        advanceUntilIdle()

        assertEquals(
            EntryState.Result("Something went wrong. Try again."),
            fixture.controller.state.value,
        )
        assertTrue(!fixture.gate.state.value.busy)
    }

    @Test
    fun `stopping mid-run keeps the stopped result and stays silent`() = runTest {
        val gate = RunGate()
        val fixture = Fixture(
            this,
            gate = gate,
            turn = { _, _ ->
                gate.cancel()
                TurnOutcome(source = TurnSource.MODEL, answer = "Done.")
            },
        )

        fixture.runner.ask("search for Prague hotels")
        advanceUntilIdle()

        assertEquals(EntryState.Result("Stopped."), fixture.controller.state.value)
        assertTrue(fixture.spoken.isEmpty())
        assertEquals(listOf("user", "assistant"), fixture.messages.map { it.role })
    }

    @Test
    fun `an on-device run names the on-device model in the receipt`() = runTest {
        val fixture = Fixture(
            this,
            appSettings = AppSettings(provider = "on-device"),
            onDeviceModelName = { "Llama 3.2 (abc123)" },
        )

        fixture.runner.ask("search for Prague hotels")
        advanceUntilIdle()

        assertEquals("Llama 3.2 (abc123)", fixture.messages[1].proof?.model)
    }

    @Test
    fun `a finished ask carries the conversation it wrote to`() = runTest {
        val fixture = Fixture(this)

        fixture.runner.ask("search for Prague hotels")
        advanceUntilIdle()

        val state = fixture.controller.state.value
        assertTrue(state is EntryState.Result, "expected a result, got $state")
        assertEquals("conv-1", (state as EntryState.Result).conversationId)
    }

    @Test
    fun `the chat jump asks the app to open that conversation`() = runTest {
        val fixture = Fixture(this)
        var opened: Boolean? = null

        fixture.runner.openChat("conv-1") { opened = it }
        advanceUntilIdle()

        assertEquals(listOf("conv-1"), fixture.openedChats)
        assertEquals(true, opened)
    }

    @Test
    fun `a refused chat jump is reported back to the card`() = runTest {
        val fixture = Fixture(this)
        fixture.chatOpenResult = false
        var opened: Boolean? = null

        fixture.runner.openChat("conv-1") { opened = it }
        advanceUntilIdle()

        assertEquals(false, opened)
    }

    private class Fixture(
        scope: CoroutineScope,
        val gate: RunGate = RunGate(),
        private val target: String = "com.shop",
        private val label: String = "Shop",
        private val ownPackage: String = "com.hopa.android",
        private val homePackage: String = "com.android.launcher3",
        alreadyClaimed: Boolean = false,
        private val appSettings: AppSettings = AppSettings(),
        private val onDeviceModelName: suspend () -> String = { "on-device" },
        private val question: MutableStateFlow<ApprovalQuestion?> = MutableStateFlow(null),
        private val turn: suspend (TurnRequest, () -> Boolean) -> TurnOutcome = { _, _ ->
            TurnOutcome(source = TurnSource.MODEL, answer = "Done.")
        },
        private val foreground: () -> String = { target },
        private val router: EngineRouter? = null,
        private val screenTextReader: ScreenTextReader? = null,
    ) {
        val messages = mutableListOf<ChatMessage>()
        val history = mutableListOf<HistoryEntry>()
        val spoken = mutableListOf<String>()
        val resolved = mutableListOf<Boolean>()
        val openedChats = mutableListOf<String>()
        val approvalTimeouts = mutableListOf<Long>()
        val finishedRuns = mutableListOf<FinishedRun>()
        var chatOpenResult = true
        var turnRuns = 0
        var servicesStarted = 0
        var servicesStopped = 0
        var cancelCalls = 0
        var capturedBudget: Long? = null
        var capturedPhoneAccess: Boolean? = null
        var capturedDevice: ScreenSourceDevice? = null
        var capturedMemory: String? = null
        var capturedWebAvailable: Boolean? = null
        var capturedVisibleWeb: Boolean? = null

        val controller = EntryController(FakePersistence(), RecordingActions(), OverlayTestTexts.texts)

        val deps = OverlayDeps(
            claimGate = { goal, source -> gate.claim(goal, source) },
            cancelGate = {
                cancelCalls += 1
                gate.cancel()
            },
            finishGate = { gate.finish() },
            isCancelled = { gate.isCancelled() },
            createConversation = { Conversation(id = "conv-1", title = "") },
            appendMessage = { _, message -> messages += message },
            settings = { appSettings },
            useGate = { _ -> },
            useDecisions = { _, _ -> },
            startRunService = { _ -> servicesStarted += 1 },
            stopRunService = { servicesStopped += 1 },
            setApprovalTimeout = { millis -> approvalTimeouts += millis },
            request = { goal, device, settings, runId, traceId, extraMemory, phoneAccess, webAvailable, visibleWeb, budgetMillis, onProgress ->
                capturedBudget = budgetMillis
                capturedPhoneAccess = phoneAccess
                capturedWebAvailable = webAvailable
                capturedVisibleWeb = visibleWeb
                capturedDevice = device
                capturedMemory = extraMemory
                TurnRequest(goal = goal, device = device, runId = runId, traceId = traceId)
            },
            runTurn = { request, isCancelled ->
                turnRuns += 1
                turn(request, isCancelled)
            },
            approvalQuestion = question,
            resolveApproval = { allow -> resolved += allow },
            recordHistory = { at, goal, path, steps, tokens, conversationId, _ ->
                history += HistoryEntry(at, goal, path, steps, tokens, conversationId)
            },
            speak = { text -> spoken += text; true },
            openChat = { id -> openedChats += id; chatOpenResult },
            onDeviceModelName = onDeviceModelName,
            device = { FakeDevice(foreground) },
            targetPackage = { target },
            appLabel = { label },
            homePackage = { homePackage },
            ownPackage = ownPackage,
            finishRun = { runId, lane, appPackage, appLabel, engine, outcome ->
                finishedRuns += FinishedRun(runId, lane, appPackage, appLabel, engine, outcome)
            },
            router = router,
            screenTextReader = screenTextReader,
        )

        val runner = OverlayRunner(scope, deps, OverlayTestTexts.texts).also { it.controller = controller }

        init {
            if (alreadyClaimed) {
                gate.claim("someone else", RunSource.CHAT)
            }
        }
    }

    private data class HistoryEntry(
        val at: Long,
        val goal: String,
        val path: String,
        val steps: Int,
        val tokens: Int,
        val conversationId: String,
    )

    private data class FinishedRun(
        val runId: String,
        val lane: RunLane,
        val appPackage: String?,
        val appLabel: String?,
        val engine: RunEngine,
        val outcome: RunOutcome,
    )

    private class FakeHostAnswerPort(
        private val wantsScreen: Boolean = false,
        private val autoDone: String? = null,
        private val autoError: AnswerError? = null,
        private val autoNeedsHost: String? = null,
    ) : HostAnswerPort {
        val questions = mutableListOf<String>()
        val appLabels = mutableListOf<String?>()
        val screenTexts = mutableListOf<String?>()
        val handles = mutableListOf<RecordingHandle>()
        var sink: AnswerSink? = null

        override fun wantsScreenText(): Boolean = wantsScreen

        override fun ask(
            question: String,
            appLabel: String?,
            screenText: String?,
            sink: AnswerSink,
        ): AnswerHandle {
            questions += question
            appLabels += appLabel
            screenTexts += screenText
            this.sink = sink
            val handle = RecordingHandle()
            handles += handle
            if (autoDone != null) sink.onDone(autoDone)
            if (autoError != null) sink.onError(autoError)
            if (autoNeedsHost != null) sink.onNeedsHost(autoNeedsHost)
            return handle
        }
    }

    private class RecordingHandle : AnswerHandle {
        var stops = 0

        override fun stop() {
            stops += 1
        }
    }

    private class FakePersistence : EntryPersistence {
        private var savedHidden = false
        override fun position(): Pair<Int, Int>? = null
        override fun savePosition(x: Int, y: Int) = Unit
        override fun hidden(): Boolean = savedHidden
        override fun saveHidden(hidden: Boolean) {
            savedHidden = hidden
        }
    }

    private class RecordingActions : EntryActions {
        override fun ask(goal: String) = Unit
        override fun guide(goal: String) = Unit
        override fun guideNext() = Unit
        override fun guideSkip() = Unit
        override fun resolveApproval(allow: Boolean) = Unit
        override fun stop() = Unit
        override fun openChat(conversationId: String, onOpened: (Boolean) -> Unit) = Unit
    }

    private class FakeDevice(private val foregroundProvider: () -> String) : DevicePort {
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
        override suspend fun foreground(): String = foregroundProvider()
        override suspend fun screenshot(): ByteArray? = null
        override suspend fun apps(): List<InstalledApp> = emptyList()
    }
}

private fun paymentRequest(): ApprovalRequest = ApprovalRequest(
    title = "Pay Shop",
    body = "Send money",
    amount = "$5.00",
    merchant = "Shop",
    consequence = "The charge is immediate",
    isPayment = false,
    action = Action(kind = "payment.pay"),
)
