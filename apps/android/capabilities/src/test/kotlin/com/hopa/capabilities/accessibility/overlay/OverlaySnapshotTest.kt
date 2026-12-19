package com.hopa.capabilities.accessibility.overlay

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.provider.Settings
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import java.io.File
import java.io.FileOutputStream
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

/**
 * Baseline of the floating entry's drawn look, recorded before text or skin
 * changes (FR-611). Each state renders the real production view; the golden
 * PNG in `src/test/screenshots/overlay/` is the record.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@ConscryptMode(ConscryptMode.Mode.OFF)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-xxhdpi")
class OverlaySnapshotTest {

    private lateinit var service: com.hopa.capabilities.accessibility.state.HopaAccessibilityService
    private lateinit var controller: EntryController
    private lateinit var texts: OverlayTexts

    @Before
    fun setUp() {
        service = Robolectric.buildService(
            com.hopa.capabilities.accessibility.state.HopaAccessibilityService::class.java,
        ).create().get()
        Settings.Global.putFloat(
            service.contentResolver,
            Settings.Global.ANIMATOR_DURATION_SCALE,
            0f,
        )
        texts = OverlayTexts.from(service, service.getString(EntrySkin.HOPA.brand))
        controller = EntryController(FakePersistence(), FakeActions(), texts)
    }

    @Test
    fun icon_matches_baseline() {
        val window = FloatingEntryWindow(service, controller, FakePersistence(), null, texts, EntrySkin.HOPA)
        val method = FloatingEntryWindow::class.java.getDeclaredMethod("buildIcon")
        method.isAccessible = true
        val icon = method.invoke(window) as ImageView
        assertSnapshot("icon", render(icon, dp(56), dp(56)))
    }

    @Test
    fun menu_matches_baseline() {
        val overlay = MenuOverlay(service, service.getSystemService(Context.WINDOW_SERVICE) as android.view.WindowManager, {})
        val method = MenuOverlay::class.java.getDeclaredMethod("buildCircle", MenuAction::class.java)
        method.isAccessible = true
        val circles = MenuAction.entries.map { action -> method.invoke(overlay, action) as ImageButton }

        val screenWidth = dp(360)
        val screenHeight = dp(640)
        val corners = MenuFan.corners(
            anchorX = dp(300),
            anchorY = dp(80),
            anchorSize = dp(56),
            circleSize = dp(48),
            screenWidth = screenWidth,
            screenHeight = screenHeight,
            radius = dp(104),
            margin = dp(8),
        )
        val minX = corners.minOf { it.first }
        val minY = corners.minOf { it.second }
        val pad = dp(12)
        val width = corners.maxOf { it.first } + dp(48) - minX + pad * 2
        val height = corners.maxOf { it.second } + dp(48) - minY + pad * 2
        val root = FrameLayout(service)
        circles.forEachIndexed { index, circle ->
            val (x, y) = corners[index]
            root.addView(
                circle,
                FrameLayout.LayoutParams(dp(48), dp(48)).apply {
                    leftMargin = x - minX + pad
                    topMargin = y - minY + pad
                },
            )
        }
        assertSnapshot("menu", render(root, width, height))
    }

    @Test
    fun input_ask_matches_baseline() {
        assertSnapshot("input-ask", renderPanel(EntryState.Input(InputMode.ASK)))
    }

    @Test
    fun input_guide_matches_baseline() {
        assertSnapshot("input-guide", renderPanel(EntryState.Input(InputMode.GUIDE)))
    }

    @Test
    fun input_voice_matches_baseline() {
        assertSnapshot("input-voice", renderPanel(EntryState.Input(InputMode.ASK, voice = true)))
    }

    @Test
    fun running_matches_baseline() {
        assertSnapshot("running", renderPanel(EntryState.Running("Thinking\u2026")))
    }

    @Test
    fun approval_matches_baseline() {
        assertSnapshot(
            "approval",
            renderPanel(
                EntryState.Approval(
                    title = "Turn on dark mode?",
                    detail = "This step changes the display setting in Settings.",
                    isPayment = false,
                ),
            ),
        )
    }

    @Test
    fun guide_step_matches_baseline() {
        assertSnapshot(
            "guide-step",
            renderPanel(
                EntryState.GuideStep(
                    index = 1,
                    total = 20,
                    text = "Open Settings, then tap Display to find dark mode.",
                    bounds = null,
                ),
            ),
        )
    }

    @Test
    fun result_matches_baseline() {
        assertSnapshot(
            "result",
            renderPanel(
                EntryState.Result(
                    text = "Dark mode is on. Open Settings to see the change.",
                    conversationId = "conv-1",
                ),
            ),
        )
    }

    @Test
    fun blank_render_is_rejected() {
        val blank = Bitmap.createBitmap(dp(48), dp(48), Bitmap.Config.ARGB_8888)
        assertFalse(hasVisiblePixels(blank))
    }

    private fun renderPanel(state: EntryState): Bitmap {
        val panel = EntryPanelView(service, controller, null, texts, EntrySkin.HOPA)
        panel.render(state)
        return render(panel, dp(280), null)
    }

    private fun render(view: View, width: Int, height: Int?): Bitmap {
        val widthSpec = View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY)
        val heightSpec = if (height == null) {
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
        } else {
            View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY)
        }
        view.measure(widthSpec, heightSpec)
        val measuredHeight = if (height == null) view.measuredHeight else height
        view.layout(0, 0, width, measuredHeight)
        val bitmap = Bitmap.createBitmap(width, measuredHeight, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        view.draw(canvas)
        return bitmap
    }

    private fun assertSnapshot(name: String, bitmap: Bitmap) {
        assertTrue("$name rendered no visible pixels", hasVisiblePixels(bitmap))
        val dir = File("src/test/screenshots/overlay")
        val file = File(dir, "$name.png")
        if (System.getProperty("overlay.snapshot.record") == "true") {
            dir.mkdirs()
            FileOutputStream(file).use { out -> bitmap.compress(Bitmap.CompressFormat.PNG, 100, out) }
            return
        }
        if (!file.isFile) {
            throw AssertionError("Missing overlay golden $file; record with -Poverlay.snapshot.record=true")
        }
        val golden = BitmapFactory.decodeFile(file.absolutePath)
            ?: throw AssertionError("Cannot decode overlay golden $file")
        assertEquals("$name width", golden.width, bitmap.width)
        assertEquals("$name height", golden.height, bitmap.height)
        if (!bitmap.sameAs(golden)) {
            val diff = pixelDifference(bitmap, golden)
            throw AssertionError("$name differs from baseline golden $file ($diff pixels)")
        }
    }

    private fun hasVisiblePixels(bitmap: Bitmap): Boolean {
        val pixels = IntArray(bitmap.width * bitmap.height)
        bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
        var visible = 0
        for (pixel in pixels) {
            if (pixel ushr 24 != 0) {
                visible++
                if (visible >= 64) return true
            }
        }
        return false
    }

    private fun pixelDifference(first: Bitmap, second: Bitmap): Int {
        val a = IntArray(first.width * first.height)
        val b = IntArray(second.width * second.height)
        first.getPixels(a, 0, first.width, 0, 0, first.width, first.height)
        second.getPixels(b, 0, second.width, 0, 0, second.width, second.height)
        return a.indices.count { a[it] != b[it] }
    }

    private fun dp(value: Int): Int =
        (value * service.resources.displayMetrics.density).toInt()

    private class FakePersistence : EntryPersistence {
        private var hidden = false
        private var position: Pair<Int, Int>? = null
        override fun position(): Pair<Int, Int>? = position
        override fun savePosition(x: Int, y: Int) {
            position = x to y
        }

        override fun hidden(): Boolean = hidden
        override fun saveHidden(hidden: Boolean) {
            this.hidden = hidden
        }
    }

    private class FakeActions : EntryActions {
        override fun ask(goal: String) = Unit
        override fun guide(goal: String) = Unit
        override fun guideNext() = Unit
        override fun guideSkip() = Unit
        override fun resolveApproval(allow: Boolean) = Unit
        override fun stop() = Unit
        override fun openChat(conversationId: String, onOpened: (Boolean) -> Unit) = onOpened(false)
    }
}
