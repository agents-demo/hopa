package com.hopa.embed.overlay

import com.hopa.contracts.wire.Action
import com.hopa.contracts.wire.ObservationNode
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Test

class GuideStepTextTest {
    private val labeled = ObservationNode(ref = "send", text = "Send")

    @Test
    fun `a tap with a text label names the label`() {
        assertEquals("Tap \u201CSend\u201D", GuideStepText.of(Action(kind = "ui.tap"), labeled, OverlayTestTexts.texts))
    }

    @Test
    fun `a tap falls back to the description when text is blank`() {
        val node = ObservationNode(ref = "send", description = "Send button")
        assertEquals("Tap \u201CSend button\u201D", GuideStepText.of(Action(kind = "ui.tap"), node, OverlayTestTexts.texts))
    }

    @Test
    fun `a tap without a node says the highlighted spot`() {
        assertEquals("Tap the highlighted spot", GuideStepText.of(Action(kind = "ui.tap"), null, OverlayTestTexts.texts))
    }

    @Test
    fun `a tap without a label says the highlighted spot`() {
        val node = ObservationNode(ref = "send")
        assertEquals("Tap the highlighted spot", GuideStepText.of(Action(kind = "ui.tap"), node, OverlayTestTexts.texts))
    }

    @Test
    fun `a type names the text`() {
        assertEquals("Type \u201Chello\u201D", GuideStepText.of(Action(kind = "ui.type", text = "hello"), null, OverlayTestTexts.texts))
    }

    @Test
    fun `a swipe uses the direction when set`() {
        assertEquals("Swipe up", GuideStepText.of(Action(kind = "ui.swipe", direction = "up"), null, OverlayTestTexts.texts))
    }

    @Test
    fun `a swipe direction wins over coordinates`() {
        val action = Action(kind = "ui.swipe", direction = "up", x = 0, y = 100, toX = 0, toY = 200)
        assertEquals("Swipe up", GuideStepText.of(action, null, OverlayTestTexts.texts))
    }

    @Test
    fun `a swipe derives down from a larger toY`() {
        val action = Action(kind = "ui.swipe", x = 0, y = 100, toX = 0, toY = 200)
        assertEquals("Swipe down", GuideStepText.of(action, null, OverlayTestTexts.texts))
    }

    @Test
    fun `a swipe derives up from a smaller toY`() {
        val action = Action(kind = "ui.swipe", x = 0, y = 200, toX = 0, toY = 100)
        assertEquals("Swipe up", GuideStepText.of(action, null, OverlayTestTexts.texts))
    }

    @Test
    fun `a swipe derives left from a smaller toX`() {
        val action = Action(kind = "ui.swipe", x = 200, y = 0, toX = 100, toY = 0)
        assertEquals("Swipe left", GuideStepText.of(action, null, OverlayTestTexts.texts))
    }

    @Test
    fun `a swipe derives right from a larger toX`() {
        val action = Action(kind = "ui.swipe", x = 100, y = 0, toX = 200, toY = 0)
        assertEquals("Swipe right", GuideStepText.of(action, null, OverlayTestTexts.texts))
    }

    @Test
    fun `a swipe with no direction or coordinates falls back`() {
        assertEquals("Follow the highlighted step", GuideStepText.of(Action(kind = "ui.swipe"), null, OverlayTestTexts.texts))
    }

    @Test
    fun `back says tap back`() {
        assertEquals("Tap Back", GuideStepText.of(Action(kind = "ui.back"), null, OverlayTestTexts.texts))
    }

    @Test
    fun `home says go to the home screen`() {
        assertEquals("Go to your home screen", GuideStepText.of(Action(kind = "ui.home"), null, OverlayTestTexts.texts))
    }

    @Test
    fun `launch names the app`() {
        assertEquals("Open com.example.app", GuideStepText.of(Action(kind = "ui.launch", app = "com.example.app"), null, OverlayTestTexts.texts))
    }

    @Test
    fun `open link names the url`() {
        assertEquals("Open https://example.com", GuideStepText.of(Action(kind = "system.openLink", url = "https://example.com"), null, OverlayTestTexts.texts))
    }

    @Test
    fun `open link falls back to the text field`() {
        assertEquals("Open https://example.com", GuideStepText.of(Action(kind = "system.openLink", text = "https://example.com"), null, OverlayTestTexts.texts))
    }

    @Test
    fun `open link without an address stays generic`() {
        assertEquals("Open the link", GuideStepText.of(Action(kind = "system.openLink"), null, OverlayTestTexts.texts))
    }

    @Test
    fun `a payment action never says tap`() {
        val text = GuideStepText.of(Action(kind = "payment.pay", ref = "pay", text = "100"), labeled, OverlayTestTexts.texts)
        assertEquals("Finish the payment in the app yourself", text)
        assertFalse(text.contains("Tap", ignoreCase = true))
    }

    @Test
    fun `an unknown kind follows the highlighted step`() {
        assertEquals("Follow the highlighted step", GuideStepText.of(Action(kind = "ui.observe"), null, OverlayTestTexts.texts))
    }

    @Test
    fun `a ref that matches nothing still produces text`() {
        assertEquals("Tap the highlighted spot", GuideStepText.of(Action(kind = "ui.tap", ref = "missing"), null, OverlayTestTexts.texts))
    }
}
