package com.hopa.agent.decision.anchor

import com.hopa.agent.decision.Decision
import com.hopa.agent.decision.DecisionInput
import com.hopa.contracts.turn.TurnContext
import com.hopa.contracts.wire.Observation
import com.hopa.contracts.wire.ObservationNode
import com.hopa.contracts.wire.ScreenSize
import com.hopa.decision.anchor.AnchorApp
import com.hopa.decision.anchor.AnchorCatalog
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** Split Android Settings anchors: Wi-Fi, Bluetooth, and System Settings (brightness/open/composite). */
class SystemPolicyTest {
    private val wifiApp = AnchorCatalog.load(listOf("wifi")).single()
    private val bluetoothApp = AnchorCatalog.load(listOf("bluetooth")).single()
    private val systemApp = AnchorCatalog.load(listOf("system")).single()
    private val pkg = "com.android.settings"

    private fun screen(vararg children: ObservationNode) = Observation(
        id = "obs",
        timestamp = 0,
        screenSize = ScreenSize(1080, 2400),
        app = pkg,
        tree = ObservationNode(ref = "root", type = "root", children = children.toList()),
    )

    private fun node(
        ref: String = "",
        text: String = "",
        desc: String = "",
        id: String = "",
        clickable: Boolean = false,
        checked: Boolean = false,
        focused: Boolean = false,
        type: String = "android.widget.TextView",
        children: List<ObservationNode> = emptyList(),
    ) = ObservationNode(
        ref = ref,
        type = if (children.isNotEmpty() && type == "android.widget.TextView") "android.widget.LinearLayout" else type,
        text = text,
        description = desc,
        id = id,
        clickable = clickable,
        checked = checked,
        focused = focused,
        children = children,
    )

    private fun row(ref: String, label: String) = node(
        ref = ref,
        clickable = true,
        children = listOf(node("${ref}_title", text = label, id = "android:id/title")),
    )

    private fun home() = screen(
        node(id = "$pkg:id/settings_homepage_container"),
        node(ref = "settings_title", text = "Settings", id = "$pkg:id/homepage_title"),
        node(ref = "search", id = "$pkg:id/search_action_bar"),
        row("network_row", "Network & internet"),
        row("connected_row", "Connected devices"),
    )

    private fun network() = screen(
        row("internet_row", "Internet"),
        node(text = "Airplane mode", id = "android:id/title"),
        node(id = "$pkg:id/action_bar"),
    )

    private fun internet(checked: Boolean) = screen(
        node(ref = "wifi_switch", id = "android:id/switch_widget", checked = checked, type = "android.widget.Switch"),
        node(ref = "wifi_title", text = "Wi-Fi", id = "$pkg:id/title"),
    )

    private fun connected() = screen(
        node(desc = "Connected devices"),
        row("connpref_row", "Connection preferences"),
        node(text = "Pair new device", id = "android:id/title"),
    )

    private fun connectionPrefs() = screen(
        row("bt_row", "Bluetooth"),
        node(text = "Cast", id = "android:id/title"),
        node(text = "Nearby Share", id = "android:id/title"),
    )

    private fun bluetooth(checked: Boolean) = screen(
        node(ref = "bt_switch", id = "android:id/switch_widget", checked = checked, type = "android.widget.Switch"),
        node(ref = "bt_title", text = "Use Bluetooth", id = "$pkg:id/title"),
    )

    private fun search() = screen(
        node(ref = "search_field", id = "$pkg:id/open_search_view_edit_text", focused = true, type = "android.widget.EditText"),
    )

    private fun results() = screen(
        node(id = "$pkg:id/open_search_view_edit_text", text = "brightness"),
        row("result_row", "Brightness level"),
    )

    private fun display() = screen(
        node(desc = "Display"),
        row("brightness_row", "Brightness level"),
        node(text = "Dark theme", id = "android:id/title"),
        node(id = "$pkg:id/action_bar"),
    )

    private fun slider() = screen(
        node(id = "com.android.systemui:id/brightness_slider"),
        node(id = "com.android.systemui:id/slider"),
    )

    private fun decide(app: AnchorApp, goal: String, observation: Observation): Decision = runBlocking {
        AnchorDecisionPolicy(goal, listOf(app)).decide(
            DecisionInput(context = TurnContext(goal = goal), observation = observation, step = 0),
        ).decision
    }

    @Test
    fun `wifi off from home opens Network and internet then the Wi-Fi page`() {
        val goal = "Turn wifi off."
        val open = decide(wifiApp, goal, home()) as Decision.Act
        assertEquals("ui.tap", open.action.kind)
        assertEquals("network_row", open.action.ref)
        val page = decide(wifiApp, goal, network()) as Decision.Act
        assertEquals("internet_row", page.action.ref)
    }

    @Test
    fun `wifi on taps the switch when off and finishes when already on`() {
        val goal = "Turn wifi on."
        val tap = decide(wifiApp, goal, internet(checked = false)) as Decision.Act
        assertEquals("ui.tap", tap.action.kind)
        assertEquals(965, tap.action.x)
        assertEquals(889, tap.action.y)
        val done = decide(wifiApp, goal, internet(checked = true))
        assertTrue(done is Decision.Say, "decision=$done")
    }

    @Test
    fun `wifi off finishes when already off and taps when on`() {
        val goal = "Turn wifi off."
        val tap = decide(wifiApp, goal, internet(checked = true)) as Decision.Act
        assertEquals(965, tap.action.x)
        val done = decide(wifiApp, goal, internet(checked = false))
        assertTrue(done is Decision.Say, "decision=$done")
    }

    @Test
    fun `wifi on then open app launches the mapped package`() {
        val goal = "Turn on Wifi, then open the camera app"
        val act = decide(wifiApp, goal, internet(checked = true)) as Decision.Act
        assertEquals("ui.launch", act.action.kind)
        assertEquals("com.android.camera2", act.action.app)
        assertTrue(act.then.orEmpty().contains("camera"), act.then)
    }

    @Test
    fun `bluetooth on and off navigate to the switch and toggle it`() {
        val onGoal = "Turn bluetooth on."
        val open = decide(bluetoothApp, onGoal, home()) as Decision.Act
        assertEquals("connected_row", open.action.ref)
        val prefs = decide(bluetoothApp, onGoal, connected()) as Decision.Act
        assertEquals("connpref_row", prefs.action.ref)
        val page = decide(bluetoothApp, onGoal, connectionPrefs()) as Decision.Act
        assertEquals("bt_row", page.action.ref)
        val toggle = decide(bluetoothApp, onGoal, bluetooth(checked = false)) as Decision.Act
        assertEquals("ui.tap", toggle.action.kind)
        assertEquals(912, toggle.action.x)
        assertEquals(738, toggle.action.y)
        val done = decide(bluetoothApp, onGoal, bluetooth(checked = true))
        assertTrue(done is Decision.Say, "decision=$done")

        val offGoal = "Turn bluetooth off."
        val offToggle = decide(bluetoothApp, offGoal, bluetooth(checked = true)) as Decision.Act
        assertEquals(912, offToggle.action.x)
        val offDone = decide(bluetoothApp, offGoal, bluetooth(checked = false))
        assertTrue(offDone is Decision.Say, "decision=$offDone")
    }

    @Test
    fun `system brightness opens search results and drags the slider`() {
        val goal = "Turn brightness to the max value."
        val openSearch = decide(systemApp, goal, home()) as Decision.Act
        assertEquals("search", openSearch.action.ref)
        val typed = decide(systemApp, goal, search()) as Decision.Act
        assertEquals("ui.type", typed.action.kind)
        assertEquals("brightness", typed.action.text)
        val result = decide(systemApp, goal, results()) as Decision.Act
        assertEquals("result_row", result.action.ref)
        val brightnessRow = decide(systemApp, goal, display()) as Decision.Act
        assertEquals("brightness_row", brightnessRow.action.ref)
        val swipe = decide(systemApp, goal, slider()) as Decision.Act
        assertEquals("ui.swipe", swipe.action.kind)
        assertEquals(60, swipe.action.x)
        assertEquals(1079, swipe.action.toX)
        assertEquals("Done: brightness set to max.", swipe.then)
    }

    @Test
    fun `system composite starts with the Network and internet row`() {
        val goal = "Turn off WiFi, then enable bluetooth"
        val act = decide(systemApp, goal, home()) as Decision.Act
        assertEquals("ui.tap", act.action.kind)
        assertEquals("network_row", act.action.ref)
    }
}
