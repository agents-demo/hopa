package com.hopa.capabilities.accessibility.overlay

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class EntryControllerTest {

    private val persistence = FakePersistence()
    private val actions = FakeActions()

    private fun controller() = EntryController(persistence, actions)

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
