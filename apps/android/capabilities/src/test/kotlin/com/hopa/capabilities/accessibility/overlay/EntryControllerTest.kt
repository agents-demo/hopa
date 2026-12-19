package com.hopa.capabilities.accessibility.overlay

import com.hopa.decision.classifier.VoiceLane
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class EntryControllerTest {

    private val persistence = FakePersistence()
    private val actions = FakeActions()

    private fun controller() = EntryController(persistence, actions, OverlayTestTexts.texts)

    @Test
    fun `guide unavailable shows the reason card with model settings`() {
        var opened = 0
        val controller = EntryController(
            persistence,
            actions,
            OverlayTestTexts.texts,
            openModelSettings = { opened += 1 },
            guideAvailable = { false },
        )
        controller.onServiceConnected(true)
        controller.onIconTapped()

        controller.onGuideChosen()

        assertEquals(
            EntryState.Result("Guide needs HOPA on this phone", showModelSettings = true),
            controller.state.value,
        )
        controller.onOpenModelSettings()
        assertEquals(1, opened)
    }

    @Test
    fun `summoned talk opens listening from hidden and hides again on close`() {
        persistence.saveHidden(true)
        val controller = controller()
        controller.onServiceConnected(true)
        assertEquals(EntryState.Hidden, controller.state.value)

        controller.onSummonedVoice()

        assertEquals(EntryState.Input(InputMode.ASK, voice = true), controller.state.value)
        controller.onInputDismissed()
        assertEquals(EntryState.Hidden, controller.state.value)
    }

    @Test
    fun `closing from the menu notifies the hidden callback`() {
        var hiddenCalls = 0
        val controller = EntryController(
            persistence,
            actions,
            OverlayTestTexts.texts,
            onHidden = { hiddenCalls += 1 },
        )
        controller.onServiceConnected(true)
        controller.onIconTapped()

        controller.onHideChosen()

        assertEquals(1, hiddenCalls)
        assertEquals(EntryState.Hidden, controller.state.value)
    }

    @Test
    fun `connected and not hidden shows the icon`() {
        val controller = controller()

        controller.onServiceConnected(true)

        assertEquals(EntryState.Icon, controller.state.value)
    }

    @Test
    fun `submitting a blank ask keeps the input`() {
        val controller = controller()
        controller.onServiceConnected(true)
        controller.onIconTapped()
        controller.onAskChosen()

        controller.onSubmitAsk("   ")

        assertEquals(EntryState.Input(InputMode.ASK), controller.state.value)
        assertTrue(actions.calls.isEmpty())
    }

    @Test
    fun `an ask runs, then a result dismisses to the icon`() {
        val controller = controller()
        controller.onServiceConnected(true)
        controller.onIconTapped()
        controller.onAskChosen()

        controller.onSubmitAsk("what time is it")

        assertEquals(EntryState.Running("Thinking…"), controller.state.value)
        assertEquals(listOf("ask:what time is it"), actions.calls)

        controller.onResult("It is noon")
        assertEquals(EntryState.Result("It is noon"), controller.state.value)

        controller.onResultDismissed()
        assertEquals(EntryState.Icon, controller.state.value)
    }

    @Test
    fun `hide during a run stops it before hiding`() {
        val controller = controller()
        controller.onServiceConnected(true)
        controller.onIconTapped()
        controller.onAskChosen()
        controller.onSubmitAsk("a goal")

        controller.onHideChosen()

        assertEquals(listOf("ask:a goal", "stop"), actions.calls)
        assertTrue(persistence.hidden())
        assertEquals(EntryState.Hidden, controller.state.value)
    }

    @Test
    fun `service disconnect during a run stops it and hides the window`() {
        val controller = controller()
        controller.onServiceConnected(true)
        controller.onIconTapped()
        controller.onAskChosen()
        controller.onSubmitAsk("a goal")

        controller.onServiceConnected(false)

        assertEquals(listOf("ask:a goal", "stop"), actions.calls)
        assertEquals(EntryState.Hidden, controller.state.value)
    }

    @Test
    fun `hidden survives a reconnect`() {
        val controller = controller()
        controller.setHidden(true)

        controller.onServiceConnected(true)
        assertEquals(EntryState.Hidden, controller.state.value)

        controller.onServiceConnected(false)
        controller.onServiceConnected(true)
        assertEquals(EntryState.Hidden, controller.state.value)
        assertTrue(controller.hidden.value)
    }

    @Test
    fun `an approval returns to the running state when closed`() {
        val controller = controller()
        controller.onServiceConnected(true)
        controller.onIconTapped()
        controller.onAskChosen()
        controller.onSubmitAsk("a goal")

        controller.onProgress("Fetching…")
        assertEquals(EntryState.Running("Fetching…"), controller.state.value)

        controller.onApproval("Pay", "It costs money", isPayment = true)
        assertEquals(EntryState.Approval("Pay", "It costs money", true), controller.state.value)

        controller.onApprovalClosed()
        assertEquals(EntryState.Running("Fetching…"), controller.state.value)
    }

    @Test
    fun `allowing an approval tells the actions to resolve true`() {
        val controller = controller()

        controller.onApprovalAllow()
        controller.onApprovalDeny()

        assertEquals(listOf("resolve:true", "resolve:false"), actions.calls)
    }

    @Test
    fun `the icon opens and closes the menu`() {
        val controller = controller()
        controller.onServiceConnected(true)
        controller.onIconTapped()
        assertEquals(EntryState.Menu, controller.state.value)
        controller.onIconTapped()
        assertEquals(EntryState.Icon, controller.state.value)
    }

    @Test
    fun `choosing an action opens its input`() {
        val controller = controller()
        controller.onServiceConnected(true)
        controller.onIconTapped()
        controller.onAskChosen()
        assertEquals(EntryState.Input(InputMode.ASK), controller.state.value)
        controller.onInputDismissed()
        controller.onIconTapped()
        controller.onGuideChosen()
        assertEquals(EntryState.Input(InputMode.GUIDE), controller.state.value)
        controller.onInputDismissed()
        controller.onIconTapped()
        controller.onVoiceChosen()
        assertEquals(EntryState.Input(InputMode.ASK, voice = true), controller.state.value)
    }

    @Test
    fun `a long press on the icon opens voice input`() {
        val controller = controller()
        controller.onServiceConnected(true)
        controller.onVoiceChosenFromIcon()
        assertEquals(EntryState.Input(InputMode.ASK, voice = true), controller.state.value)
    }

    @Test
    fun `a long press while the fan is open does nothing`() {
        val controller = controller()
        controller.onServiceConnected(true)
        controller.onIconTapped()
        controller.onVoiceChosenFromIcon()
        assertEquals(EntryState.Menu, controller.state.value)
    }

    @Test
    fun `a voice act starts one ask and shows the words`() {
        val controller = controller()
        controller.onServiceConnected(true)
        controller.onVoiceChosenFromIcon()
        controller.onVoiceText("open Chrome", VoiceLane.ACT)
        assertEquals(listOf("ask:open Chrome"), actions.calls)
        assertEquals(EntryState.Running("Running: open Chrome"), controller.state.value)
    }

    @Test
    fun `a voice guide starts one guide and shows the words`() {
        val controller = controller()
        controller.onServiceConnected(true)
        controller.onVoiceChosenFromIcon()
        controller.onVoiceText("show me how to turn on Wi-Fi", VoiceLane.GUIDE)
        assertEquals(listOf("guide:show me how to turn on Wi-Fi"), actions.calls)
        assertEquals(
            EntryState.Running("Guiding: show me how to turn on Wi-Fi"),
            controller.state.value,
        )
    }

    @Test
    fun `a second transcript while running is ignored`() {
        val controller = controller()
        controller.onServiceConnected(true)
        controller.onVoiceChosenFromIcon()
        controller.onVoiceText("open Chrome", VoiceLane.ACT)
        controller.onVoiceText("open Settings", VoiceLane.ACT)
        assertEquals(listOf("ask:open Chrome"), actions.calls)
    }

    @Test
    fun `a blank transcript returns to the icon`() {
        val controller = controller()
        controller.onServiceConnected(true)
        controller.onVoiceChosenFromIcon()
        controller.onVoiceText("   ", VoiceLane.ACT)
        assertEquals(EntryState.Icon, controller.state.value)
        assertTrue(actions.calls.isEmpty())
    }

    @Test
    fun `the running line keeps a long transcript to 80 characters`() {
        val controller = controller()
        controller.onServiceConnected(true)
        controller.onVoiceChosenFromIcon()
        val long = "a".repeat(200)
        controller.onVoiceText(long, VoiceLane.ACT)
        assertEquals(EntryState.Running("Running: " + "a".repeat(80)), controller.state.value)
    }

    @Test
    fun `a transcript outside the voice card is ignored`() {
        val controller = controller()
        controller.onServiceConnected(true)
        controller.onVoiceText("open Chrome", VoiceLane.ACT)
        assertEquals(EntryState.Icon, controller.state.value)
        assertTrue(actions.calls.isEmpty())
    }

    @Test
    fun `a transcript from a typed input is ignored`() {
        val controller = controller()
        controller.onServiceConnected(true)
        controller.onIconTapped()
        controller.onAskChosen()
        controller.onVoiceText("open Chrome", VoiceLane.ACT)
        assertEquals(EntryState.Input(InputMode.ASK, voice = false), controller.state.value)
        assertTrue(actions.calls.isEmpty())
    }

    @Test
    fun `a submit from the menu does nothing`() {
        val controller = controller()
        controller.onServiceConnected(true)
        controller.onIconTapped()
        controller.onSubmitAsk("a goal")
        assertEquals(EntryState.Menu, controller.state.value)
        assertTrue(actions.calls.isEmpty())
    }

    @Test
    fun `a disconnect from the menu hides everything`() {
        val controller = controller()
        controller.onServiceConnected(true)
        controller.onIconTapped()
        controller.onServiceConnected(false)
        assertEquals(EntryState.Hidden, controller.state.value)
    }

    @Test
    fun `a finished result opens the conversation it belongs to`() {
        val controller = controller()
        controller.onServiceConnected(true)
        controller.onResult("I turned on dark theme. Want me to schedule it?", "conv-1")

        controller.onOpenChat()

        assertEquals(listOf("openChat:conv-1"), actions.calls)
        assertEquals(EntryState.Icon, controller.state.value)
    }

    @Test
    fun `a result with no conversation only closes`() {
        val controller = controller()
        controller.onServiceConnected(true)
        controller.onResult(OverlayTestTexts.texts.stopped)

        controller.onOpenChat()

        assertTrue(actions.calls.isEmpty())
        assertEquals(EntryState.Result(OverlayTestTexts.texts.stopped), controller.state.value)
    }

    @Test
    fun `a refused chat jump leaves the card up`() {
        val controller = controller()
        controller.onServiceConnected(true)
        actions.openResult = false
        controller.onResult("Done.", "conv-1")

        controller.onOpenChat()

        assertEquals(EntryState.Result("Done.", "conv-1"), controller.state.value)
    }

    @Test
    fun `a late chat jump does not close a newer card`() {
        val controller = controller()
        controller.onServiceConnected(true)
        actions.openResult = false
        actions.deferOpen = true
        controller.onResult("Done.", "conv-1")
        controller.onOpenChat()

        controller.onResult("Stopped.")
        actions.finishOpen(true)

        assertEquals(EntryState.Result("Stopped."), controller.state.value)
    }

    @Test
    fun `a second tap while the chat is opening does not ask twice`() {
        val controller = controller()
        controller.onServiceConnected(true)
        actions.deferOpen = true
        controller.onResult("Done.", "conv-1")

        controller.onOpenChat()
        controller.onOpenChat()

        assertEquals(listOf("openChat:conv-1"), actions.calls)
    }

    @Test
    fun `opening the chat from anywhere but a result does nothing`() {
        val controller = controller()
        controller.onServiceConnected(true)
        controller.onIconTapped()

        controller.onOpenChat()

        assertTrue(actions.calls.isEmpty())
        assertEquals(EntryState.Menu, controller.state.value)
    }

    @Test
    fun `a run is reported while it is on screen`() {
        val controller = controller()
        controller.onServiceConnected(true)
        assertFalse(controller.running)

        controller.onIconTapped()
        controller.onAskChosen()
        controller.onSubmitAsk("a goal")
        assertTrue(controller.running)

        controller.onResult("Done.")
        assertFalse(controller.running)
    }

    @Test
    fun `a reply on the result card starts an ask`() {
        val controller = controller()
        controller.onServiceConnected(true)
        controller.onResult("Done.")

        controller.onResultReply("open Chrome")

        assertEquals(listOf("ask:open Chrome"), actions.calls)
        assertEquals(EntryState.Running("Thinking…"), controller.state.value)
    }

    @Test
    fun `a blank reply on the result card does nothing`() {
        val controller = controller()
        controller.onServiceConnected(true)
        controller.onResult("Done.")

        controller.onResultReply("   ")

        assertEquals(EntryState.Result("Done."), controller.state.value)
        assertTrue(actions.calls.isEmpty())
    }

    @Test
    fun `a reply outside the result card is ignored`() {
        val controller = controller()
        controller.onServiceConnected(true)

        controller.onResultReply("open Chrome")

        assertEquals(EntryState.Icon, controller.state.value)
        assertTrue(actions.calls.isEmpty())
    }

    @Test
    fun `a guide step counts as a run in flight`() {
        val controller = controller()
        controller.onServiceConnected(true)

        controller.onGuideStep(1, 5, "Tap Wi-Fi", null)

        assertTrue(controller.running)
    }

    private class FakePersistence(
        private var savedHidden: Boolean = false,
    ) : EntryPersistence {
        private var savedPosition: Pair<Int, Int>? = null

        override fun position(): Pair<Int, Int>? = savedPosition

        override fun savePosition(x: Int, y: Int) {
            savedPosition = x to y
        }

        override fun hidden(): Boolean = savedHidden

        override fun saveHidden(hidden: Boolean) {
            savedHidden = hidden
        }
    }

    private class FakeActions : EntryActions {
        val calls = mutableListOf<String>()
        var openResult = true
        var deferOpen = false
        private var pendingOpen: ((Boolean) -> Unit)? = null

        override fun openChat(conversationId: String, onOpened: (Boolean) -> Unit) {
            calls += "openChat:$conversationId"
            if (deferOpen) pendingOpen = onOpened else onOpened(openResult)
        }

        fun finishOpen(opened: Boolean) {
            val callback = pendingOpen ?: return
            pendingOpen = null
            callback(opened)
        }

        override fun ask(goal: String) {
            calls += "ask:$goal"
        }

        override fun guide(goal: String) {
            calls += "guide:$goal"
        }

        override fun guideNext() {
            calls += "guideNext"
        }

        override fun guideSkip() {
            calls += "guideSkip"
        }

        override fun resolveApproval(allow: Boolean) {
            calls += "resolve:$allow"
        }

        override fun stop() {
            calls += "stop"
        }
    }
}
