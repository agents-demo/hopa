package com.hopa.capabilities.accessibility.overlay

import android.content.Context
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.TextView
import com.hopa.capabilities.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@ConscryptMode(ConscryptMode.Mode.OFF)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-xxhdpi")
class EntrySkinTest {

    private lateinit var service: com.hopa.capabilities.accessibility.state.HopaAccessibilityService

    @Before
    fun setUp() {
        service = Robolectric.buildService(
            com.hopa.capabilities.accessibility.state.HopaAccessibilityService::class.java,
        ).create().get()
    }

    @Test
    fun `HOPA skin keeps today's resources and no open action`() {
        assertEquals(R.drawable.hopa_mascot, EntrySkin.HOPA.mascot)
        assertEquals(R.drawable.hopa_mascot, EntrySkin.HOPA.mascotWorking)
        assertEquals(R.string.overlay_brand, EntrySkin.HOPA.brand)
        assertEquals(service.getColor(R.color.hopa_accent), EntrySkin.HOPA.accent)
        assertNull(EntrySkin.HOPA.openChatLabel)
    }

    @Test
    fun `a test skin changes mascot brand accent and Open action forwards the run id`() {
        val skin = EntrySkin(
            mascot = R.drawable.ic_ask,
            mascotWorking = R.drawable.ic_guide,
            brand = R.string.overlay_working,
            accent = service.getColor(R.color.hopa_highlight_stroke),
            openChatLabel = R.string.overlay_next,
        )
        val actions = RecordingActions()
        val texts = OverlayTexts.from(service, service.getString(skin.brand))
        val controller = EntryController(FakePersistence(), actions, texts)
        controller.onResult("Dark mode is on", "conv-42")

        val panel = EntryPanelView(service, controller, null, texts, skin)
        panel.render(controller.state.value)

        val brand = textViews(panel).first { it.text.toString() == service.getString(skin.brand) }
        assertEquals(skin.accent, brand.currentTextColor)

        val mascot = imageViews(panel).first { it !is ImageButton }
        assertEquals(skin.mascot, shadowOf(mascot.drawable).createdFromResId)

        val open = buttons(panel).first { it.text.toString() == service.getString(skin.openChatLabel!!) }
        open.performClick()
        assertEquals(listOf("conv-42"), actions.opened)
    }

    @Test
    fun `no Open action without a label or a conversation id`() {
        val skin = EntrySkin(
            mascot = R.drawable.ic_ask,
            mascotWorking = R.drawable.ic_guide,
            brand = R.string.overlay_working,
            accent = service.getColor(R.color.hopa_highlight_stroke),
            openChatLabel = R.string.overlay_next,
        )
        val actions = RecordingActions()
        val texts = OverlayTexts.from(service, service.getString(skin.brand))
        val controller = EntryController(FakePersistence(), actions, texts)
        controller.onResult("Stopped.")

        val panel = EntryPanelView(service, controller, null, texts, skin)
        panel.render(controller.state.value)
        assertEquals(0, buttons(panel).count { it.text.toString() == service.getString(skin.openChatLabel!!) })

        controller.onResult("Stopped.", "conv-9")
        val hopa = EntryPanelView(service, controller, null, texts, EntrySkin.HOPA)
        hopa.render(controller.state.value)
        assertEquals(0, buttons(hopa).count { it.text.toString() == service.getString(skin.openChatLabel!!) })
    }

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

    private fun imageViews(root: View): List<ImageView> = views(root).filterIsInstance<ImageView>()

    private fun buttons(root: View): List<Button> = views(root).filterIsInstance<Button>()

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
        val opened = mutableListOf<String>()
        override fun ask(goal: String) = Unit
        override fun guide(goal: String) = Unit
        override fun guideNext() = Unit
        override fun guideSkip() = Unit
        override fun resolveApproval(allow: Boolean) = Unit
        override fun stop() = Unit
        override fun openChat(conversationId: String, onOpened: (Boolean) -> Unit) {
            opened += conversationId
            onOpened(true)
        }
    }
}
