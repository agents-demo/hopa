package com.hopa.embed.overlay

import com.hopa.agent.decision.Decision
import com.hopa.agent.decision.DecisionInput
import com.hopa.agent.decision.DecisionOutcome
import com.hopa.agent.decision.DecisionPolicy
import com.hopa.capabilities.accessibility.overlay.EntryActions
import com.hopa.capabilities.accessibility.overlay.EntryController
import com.hopa.capabilities.accessibility.overlay.EntryPersistence
import com.hopa.capabilities.accessibility.overlay.EntryState
import com.hopa.contracts.chat.ChatMessage
import com.hopa.contracts.chat.Conversation
import com.hopa.contracts.ports.DevicePort
import com.hopa.contracts.ports.InstalledApp
import com.hopa.contracts.wire.Action
import com.hopa.contracts.wire.Observation
import com.hopa.contracts.wire.ObservationNode
import com.hopa.contracts.wire.ScreenSize
import com.hopa.runlog.record.RunRecordDraft
import com.hopa.runlog.trail.DecisionPoint
import com.hopa.runlog.trail.DecisionTrail
import com.hopa.runlog.trail.InMemoryDecisionTrail
import com.hopa.runtime.RunGate
import com.hopa.runtime.RunSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

@OptIn(ExperimentalCoroutinesApi::class)
class GuideSessionTest {

    @Test
    fun `a three-step plan shows three steps and never taps`() = runTest {
        val fixture = Fixture(
            this,
            policy = ScriptedPolicy(
                listOf(
                    act(),
                    act(),
                    act(),
                    DecisionOutcome(Decision.Say("Done.")),
                ),
            ),
        )

        fixture.session.start("book a table")
        advanceUntilIdle()
        assertEquals(
            EntryState.GuideStep(1, 20, "Tap \u201CSubmit\u201D", listOf(10, 20, 30, 40)),
            fixture.controller.state.value,
        )

        fixture.session.next()
        advanceUntilIdle()
        assertEquals(
            EntryState.GuideStep(2, 20, "Tap \u201CSubmit\u201D", listOf(10, 20, 30, 40)),
            fixture.controller.state.value,
        )

        fixture.session.next()
        advanceUntilIdle()
        assertEquals(
            EntryState.GuideStep(3, 20, "Tap \u201CSubmit\u201D", listOf(10, 20, 30, 40)),
            fixture.controller.state.value,
        )

        fixture.session.next()
        advanceUntilIdle()
        assertEquals(EntryState.Result("Done."), fixture.controller.state.value)

        assertEquals(0, fixture.device.mutations)
        assertEquals(listOf("user", "assistant"), fixture.messages.map { it.role })
        assertEquals("book a table", fixture.messages[0].text)
        assertEquals(
            3,
            fixture.messages[1].text.lines().count { it.startsWith("guided: ") },
        )
        assertEquals("guide", fixture.history.single().path)
        assertEquals(3, fixture.history.single().steps)
    }

    @Test
    fun `a guide records its run id and one decision per step`() = runTest {
        val fixture = Fixture(
            this,
            policy = ScriptedPolicy(listOf(act(), act(), DecisionOutcome(Decision.Say("Done.")))),
        )

        fixture.session.start("book a table")
        advanceUntilIdle()
        fixture.session.next()
        advanceUntilIdle()
        fixture.session.next()
        advanceUntilIdle()

        val runId = fixture.history.single().runId
        assertTrue(runId.startsWith("guide-"))
        val entries = fixture.trail.of(runId)
        assertEquals(
            listOf(DecisionPoint.SOURCE, DecisionPoint.PROPOSE, DecisionPoint.PROPOSE, DecisionPoint.END),
            entries.map { it.point },
        )
        assertEquals(listOf(-1, 0, 1, -1), entries.map { it.step })
        assertEquals(
            listOf("Tap \u201CSubmit\u201D", "Tap \u201CSubmit\u201D"),
            entries.filter { it.point == DecisionPoint.PROPOSE }.map { it.chosen },
        )
        assertEquals("answered", entries.last().reason)
    }

    @Test
    fun `a guide that ends before any step still ends its trail`() = runTest {
        val fixture = Fixture(this, foreground = "com.other", policy = ScriptedPolicy(listOf(act())))

        fixture.session.start("book a table")
        advanceUntilIdle()

        val entries = fixture.trail.of(fixture.history.single().runId)
        assertEquals(listOf(DecisionPoint.SOURCE, DecisionPoint.END), entries.map { it.point })
        assertEquals("guide_stopped", entries.last().reason)
    }

    @Test
    fun `a failing trail write never blocks the guide`() = runTest {
        val fixture = Fixture(
            this,
            policy = ScriptedPolicy(listOf(act(), DecisionOutcome(Decision.Say("Done.")))),
            failTrail = true,
        )

        fixture.session.start("book a table")
        advanceUntilIdle()
        fixture.session.next()
        advanceUntilIdle()

        assertEquals(EntryState.Result("Done."), fixture.controller.state.value)
        assertEquals("guide", fixture.history.single().path)
    }

    @Test
    fun `an asked question records the options it offered`() = runTest {
        val fixture = Fixture(
            this,
            policy = ScriptedPolicy(
                listOf(DecisionOutcome(Decision.Ask("Which card?", listOf("Visa", "Mastercard")))),
            ),
        )

        fixture.session.start("pay with a card")
        advanceUntilIdle()

        val end = fixture.trail.of(fixture.history.single().runId).last()
        assertEquals(DecisionPoint.END, end.point)
        assertEquals("asked_user", end.reason)
        assertEquals(listOf("option: Visa", "option: Mastercard"), end.alternatives)
    }

    @Test
    fun `a cancelled trail write stops the guide instead of finishing`() = runTest {
        val fixture = Fixture(
            this,
            policy = ScriptedPolicy(listOf(act(), DecisionOutcome(Decision.Say("Done.")))),
            cancelTrail = true,
        )

        fixture.session.start("book a table")
        advanceUntilIdle()
        fixture.session.next()
        advanceUntilIdle()

        assertTrue(fixture.controller.state.value !is EntryState.Result)
        assertEquals(0, fixture.history.size)
        assertEquals(false, fixture.gate.state.value.busy)
    }

    @Test
    fun `skip advances and records the step as guided but not executed`() = runTest {
        val fixture = Fixture(
            this,
            policy = ScriptedPolicy(listOf(act(), act(), DecisionOutcome(Decision.Say("Done.")))),
        )

        fixture.session.start("book a table")
        advanceUntilIdle()

        fixture.session.skip()
        advanceUntilIdle()
        assertEquals(
            EntryState.GuideStep(2, 20, "Tap \u201CSubmit\u201D", listOf(10, 20, 30, 40)),
            fixture.controller.state.value,
        )

        val draft = fixture.drafts[0]
        assertEquals("guided", draft.classification)
        assertEquals(false, draft.executed)
        assertEquals(false, draft.verified)
        assertEquals(null, draft.approved)
        assertEquals("obs-hash", draft.observationHash)

        fixture.session.skip()
        advanceUntilIdle()
        assertEquals(EntryState.Result("Done."), fixture.controller.state.value)
        assertEquals(2, fixture.drafts.size)
        assertEquals(2, fixture.drafts.count { it.executed == false })
    }

    @Test
    fun `three skips end the session`() = runTest {
        val fixture = Fixture(this, policy = ScriptedPolicy(List(10) { act() }))

        fixture.session.start("book a table")
        advanceUntilIdle()

        fixture.session.skip()
        advanceUntilIdle()
        fixture.session.skip()
        advanceUntilIdle()
        fixture.session.skip()
        advanceUntilIdle()

        assertEquals(
            EntryState.Result("I'm not finding the right step. Tell me what to do and I'll try again."),
            fixture.controller.state.value,
        )
        assertEquals(3, fixture.drafts.size)
        val end = fixture.trail.of(fixture.history.single().runId).last()
        assertEquals(DecisionPoint.END, end.point)
        assertEquals("guide_skipped_out", end.reason)
    }

    @Test
    fun `say ends with the answer`() = runTest {
        val fixture = Fixture(
            this,
            policy = ScriptedPolicy(listOf(DecisionOutcome(Decision.Say("Here's how.")))),
        )

        fixture.session.start("how do I do this")
        advanceUntilIdle()

        assertEquals(EntryState.Result("Here's how."), fixture.controller.state.value)
        assertEquals(0, fixture.device.mutations)
        // No step was shown, so there is no assistant summary bubble.
        assertEquals(listOf("user"), fixture.messages.map { it.role })
    }

    @Test
    fun `a second start does not orphan the live session`() = runTest {
        val gate = RunGate()
        val fixture = Fixture(this, gate = gate, policy = ScriptedPolicy(List(10) { act() }))

        fixture.session.start("book a table")
        advanceUntilIdle()
        assertEquals(
            EntryState.GuideStep(1, 20, "Tap \u201CSubmit\u201D", listOf(10, 20, 30, 40)),
            fixture.controller.state.value,
        )

        // The second start is refused and must not replace the live job handle.
        fixture.session.start("book a second table")
        advanceUntilIdle()
        assertEquals(
            EntryState.Result("HOPA is busy right now. Finish the other task first."),
            fixture.controller.state.value,
        )

        // stop() must cancel the original session and free the gate.
        fixture.session.stop()
        advanceUntilIdle()
        assertEquals(false, gate.state.value.busy)
        assertTrue(fixture.controller.state.value is EntryState.Result)
    }

    @Test
    fun `an early tap during the next step still advances`() = runTest {
        val fixture = Fixture(
            this,
            policy = ScriptedPolicy(listOf(act(), act(), DecisionOutcome(Decision.Say("Done.")))),
        )
        // Fire a next() while the second step's draft is being recorded, which is
        // the window that used to land on the previous step's completed deferred.
        fixture.onRecord = { count -> if (count == 2) fixture.session.next() }

        fixture.session.start("book a table")
        advanceUntilIdle()
        assertEquals(
            EntryState.GuideStep(1, 20, "Tap \u201CSubmit\u201D", listOf(10, 20, 30, 40)),
            fixture.controller.state.value,
        )

        fixture.session.next()
        advanceUntilIdle()
        assertEquals(EntryState.Result("Done."), fixture.controller.state.value)
    }

    @Test
    fun `a failing record write still delivers the result`() = runTest {
        val fixture = Fixture(
            this,
            policy = ScriptedPolicy(listOf(act(), DecisionOutcome(Decision.Say("Done.")))),
            failPersist = true,
        )

        fixture.session.start("book a table")
        advanceUntilIdle()

        fixture.session.next()
        advanceUntilIdle()
        assertEquals(EntryState.Result("Done."), fixture.controller.state.value)
    }

    @Test
    fun `a coordinate-only step highlights a box around the point`() = runTest {
        val fixture = Fixture(
            this,
            policy = ScriptedPolicy(
                listOf(
                    DecisionOutcome(Decision.Act(Action(kind = "ui.tap", x = 100, y = 200))),
                    DecisionOutcome(Decision.Say("Done.")),
                ),
            ),
        )

        fixture.session.start("tap here")
        advanceUntilIdle()

        assertEquals(
            EntryState.GuideStep(1, 20, "Tap the highlighted spot", listOf(52, 152, 148, 248)),
            fixture.controller.state.value,
        )

        fixture.session.next()
        advanceUntilIdle()
        assertEquals(EntryState.Result("Done."), fixture.controller.state.value)
    }

    @Test
    fun `a throwing appendRecord still advances and frees the gate`() = runTest {
        val fixture = Fixture(
            this,
            policy = ScriptedPolicy(listOf(act(), DecisionOutcome(Decision.Say("Done.")))),
            failRecord = true,
        )

        fixture.session.start("book a table")
        advanceUntilIdle()

        fixture.session.next()
        advanceUntilIdle()
        assertEquals(EntryState.Result("Done."), fixture.controller.state.value)
        assertEquals(false, fixture.gate.state.value.busy)
    }

    @Test
    fun `leaving the target app ends with the left text and no further steps`() = runTest {
        val fixture = Fixture(this, foreground = "com.other", policy = ScriptedPolicy(listOf(act())))

        fixture.session.start("book a table")
        advanceUntilIdle()

        assertEquals(EntryState.Result("You left Shop, so I stopped."), fixture.controller.state.value)
        assertEquals(0, fixture.policy.inputs.size)
        assertEquals(0, fixture.drafts.size)
    }

    @Test
    fun `a blank foreground ends with the left text`() = runTest {
        val fixture = Fixture(this, foreground = "", policy = ScriptedPolicy(listOf(act())))

        fixture.session.start("book a table")
        advanceUntilIdle()

        assertEquals(EntryState.Result("You left Shop, so I stopped."), fixture.controller.state.value)
        assertEquals(0, fixture.policy.inputs.size)
    }

    @Test
    fun `a blank target says it cannot see the screen`() = runTest {
        val fixture = Fixture(this, target = "", policy = ScriptedPolicy(listOf(act())))

        fixture.session.start("book a table")
        advanceUntilIdle()

        assertEquals(
            EntryState.Result("I can't see the screen right now. Check HOPA's screen access."),
            fixture.controller.state.value,
        )
        assertEquals(0, fixture.policy.inputs.size)
    }

    @Test
    fun `a second start while the gate is held is refused`() = runTest {
        val gate = RunGate()
        val fixture = Fixture(this, gate = gate, policy = ScriptedPolicy(listOf(act())))
        gate.claim("someone else", RunSource.CHAT)

        fixture.session.start("book a table")
        advanceUntilIdle()

        assertEquals(
            EntryState.Result("HOPA is busy right now. Finish the other task first."),
            fixture.controller.state.value,
        )
        assertEquals(0, fixture.policy.inputs.size)
    }

    private class Fixture(
        scope: CoroutineScope,
        val gate: RunGate = RunGate(),
        private val target: String = "com.shop",
        private val label: String = "Shop",
        private val foreground: String = "com.shop",
        val policy: ScriptedPolicy = ScriptedPolicy(listOf(act())),
        private val failPersist: Boolean = false,
        private val failRecord: Boolean = false,
        private val failTrail: Boolean = false,
        private val cancelTrail: Boolean = false,
    ) {
        val messages = mutableListOf<ChatMessage>()
        val history = mutableListOf<HistoryEntry>()
        val drafts = mutableListOf<RunRecordDraft>()
        val trail = InMemoryDecisionTrail()
        val device = FakeDevice(foreground)

        /** Set by a test to react to a draft being recorded, e.g. to tap early. */
        var onRecord: ((Int) -> Unit)? = null

        val controller = EntryController(FakePersistence(), RecordingActions(), OverlayTestTexts.texts)

        val session = GuideSession(
            scope,
            GuideDeps(
                claimGate = { goal, source -> gate.claim(goal, source) },
                finishGate = { gate.finish() },
                isCancelled = { gate.isCancelled() },
                device = { device },
                targetPackage = { target },
                appLabel = { label },
                installedApps = { emptyList() },
                vision = { false },
                policy = { policy },
                appendRecord = { draft ->
                    if (failRecord) throw IllegalStateException("disk full")
                    drafts += draft
                    onRecord?.invoke(drafts.size)
                },
                createConversation = { Conversation(id = "conv-1", title = "") },
                appendMessage = { _, message ->
                    if (failPersist && message.role == "assistant") {
                        throw IllegalStateException("disk full")
                    }
                    messages += message
                },
                trail = when {
                    cancelTrail -> DecisionTrail { throw CancellationException("stopped") }
                    failTrail -> DecisionTrail { throw IllegalStateException("disk full") }
                    else -> trail
                },
                recordHistory = { at, goal, path, steps, tokens, conversationId, runId ->
                    if (failPersist) throw IllegalStateException("disk full")
                    history += HistoryEntry(at, goal, path, steps, tokens, conversationId, runId)
                },
            ),
            OverlayTestTexts.texts,
        ).also { it.controller = controller }
    }

    private data class HistoryEntry(
        val at: Long,
        val goal: String,
        val path: String,
        val steps: Int,
        val tokens: Int,
        val conversationId: String,
        val runId: String,
    )

    private class ScriptedPolicy(
        private val decisions: List<DecisionOutcome>,
    ) : DecisionPolicy {
        val inputs = mutableListOf<DecisionInput>()
        private var index = 0
        override val name = "scripted"
        override suspend fun decide(input: DecisionInput): DecisionOutcome {
            inputs += input
            val decision = decisions[minOf(index, decisions.size - 1)]
            index++
            return decision
        }
    }

    private class FakeDevice(private val foreground: String) : DevicePort {
        var mutations = 0
            private set

        override suspend fun observe(): Observation = Observation(
            id = "obs-test",
            timestamp = 0,
            screenSize = ScreenSize(width = 1080, height = 2400),
            tree = ObservationNode(
                type = "root",
                children = listOf(
                    ObservationNode(
                        ref = "node-1",
                        type = "button",
                        text = "Submit",
                        bounds = listOf(10, 20, 30, 40),
                    ),
                ),
            ),
            hash = "obs-hash",
        )

        override suspend fun foreground(): String = foreground

        override suspend fun tap(ref: String?, x: Int?, y: Int?) = fail()
        override suspend fun type(text: String, ref: String?) = fail()
        override suspend fun swipe(fromX: Int, fromY: Int, toX: Int, toY: Int, velocity: Int) = fail()
        override suspend fun pressBack() = fail()
        override suspend fun pressHome() = fail()
        override suspend fun launch(packageName: String) = fail()
        override suspend fun stop(packageName: String) = fail()
        override suspend fun screenshot(): ByteArray? = null
        override suspend fun apps(): List<InstalledApp> = emptyList()

        private fun fail(): Nothing {
            mutations++
            throw AssertionError("the guide must never mutate the device")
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
}

private fun act(): DecisionOutcome = DecisionOutcome(Decision.Act(tapAction()))

private fun tapAction(): Action = Action(kind = "ui.tap", ref = "node-1")
