package com.hopa.capabilities.accessibility.overlay

import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.TextView
import com.hopa.capabilities.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@ConscryptMode(ConscryptMode.Mode.OFF)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-xxhdpi")
class EntryPanelViewMicTest {

    private lateinit var service: com.hopa.capabilities.accessibility.state.HopaAccessibilityService
    private lateinit var texts: OverlayTexts
    private lateinit var controller: EntryController
    private val speech = FakeSpeech()
    private val microphone = FakeMicrophone()

    @Before
    fun setUp() {
        service = Robolectric.buildService(
            com.hopa.capabilities.accessibility.state.HopaAccessibilityService::class.java,
        ).create().get()
        texts = OverlayTexts.from(service, service.getString(EntrySkin.HOPA.brand))
        controller = EntryController(FakePersistence(), RecordingActions(), texts)
        controller.onServiceConnected(true)
        controller.onVoiceChosenFromIcon()
    }

    @Test
    fun `granted permission starts listening and shows no allow button`() {
        speech.available = true
        speech.granted = true

        val panel = panel()
        panel.render(controller.state.value)

        assertEquals(1, speech.startCalls)
        assertEquals(0, allowButtons(panel).size)
        assertTrue(textViews(panel).any { it.text.toString() == service.getString(R.string.overlay_mic_listening) })
    }

    @Test
    fun `not asked shows Allow microphone and tapping requests then listens when granted`() {
        speech.available = true
        speech.granted = false

        val panel = panel()
        panel.render(controller.state.value)

        val allow = allowButtons(panel).single()
        assertTrue(textViews(panel).any { it.text.toString() == service.getString(R.string.overlay_mic_allow) })
        allow.performClick()
        assertEquals(1, microphone.requests)

        speech.granted = true
        microphone.answer(true)

        assertEquals(1, speech.startCalls)
        assertEquals(View.GONE, allow.visibility)
        assertTrue(textViews(panel).any { it.text.toString() == service.getString(R.string.overlay_mic_listening) })
    }

    @Test
    fun `refused permission returns the card to typing`() {
        speech.available = true
        speech.granted = false

        val panel = panel()
        panel.render(controller.state.value)
        allowButtons(panel).single().performClick()
        microphone.answer(false)

        assertEquals(0, speech.startCalls)
        val field = views(panel).filterIsInstance<EditText>().single()
        assertTrue(field.isEnabled)
        assertTrue(textViews(panel).any { it.text.toString() == texts.micDenied })
        assertFalse(allowButtons(panel).single().isShown)
    }

    private fun panel(): EntryPanelView = EntryPanelView(
        service,
        controller,
        null,
        texts,
        EntrySkin.HOPA,
        microphone,
        speech,
    )

    private fun views(root: View): List<View> {
        val result = mutableListOf(root)
        if (root is ViewGroup) {
            for (index in 0 until root.childCount) {
                result += views(root.getChildAt(index))
            }
        }
        return result
    }

    private fun textViews(root: View): List<TextView> = views(root).filterIsInstance<TextView>()

    private fun allowButtons(root: View): List<Button> =
        views(root).filterIsInstance<Button>().filter { it.text.toString() == texts.micAllow }

    private class FakeSpeech : VoiceInput {
        var available = true
        var granted = false
        var startCalls = 0
        override fun available(): Boolean = available
        override fun permissionGranted(): Boolean = granted
        override fun start(language: String, onText: (String) -> Unit, onError: (String) -> Unit): Boolean {
            startCalls++
            return true
        }

        override fun stop() = Unit
    }

    private class FakeMicrophone : MicrophonePort {
        var requests = 0
        private var callback: ((Boolean) -> Unit)? = null
        override fun requestMicrophone(onResult: (Boolean) -> Unit) {
            requests++
            callback = onResult
        }

        fun answer(granted: Boolean) {
            callback?.invoke(granted)
        }
    }

    private class FakePersistence : EntryPersistence {
        private var hidden = false
        override fun position(): Pair<Int, Int>? = null
        override fun savePosition(x: Int, y: Int) = Unit
        override fun hidden(): Boolean = hidden
        override fun saveHidden(hidden: Boolean) {
            this.hidden = hidden
        }
    }

    private class RecordingActions : EntryActions {
        override fun ask(goal: String) = Unit
        override fun guide(goal: String) = Unit
        override fun guideNext() = Unit
        override fun guideSkip() = Unit
        override fun resolveApproval(allow: Boolean) = Unit
        override fun stop() = Unit
        override fun openChat(conversationId: String, onOpened: (Boolean) -> Unit) = onOpened(true)
    }
}
