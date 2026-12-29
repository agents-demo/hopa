package com.hopa.agent.decision.anchor

import com.hopa.agent.decision.Decision
import com.hopa.agent.decision.DecisionInput
import com.hopa.contracts.turn.TurnContext
import com.hopa.contracts.wire.Observation
import com.hopa.contracts.wire.ObservationNode
import com.hopa.contracts.wire.ScreenSize
import com.hopa.decision.anchor.AnchorApp
import com.hopa.decision.anchor.AnchorCatalog
import com.hopa.decision.anchor.MissionParser
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** The model-selected camera variants: Pixel/AOSP emulator and MIUI phone. */
class CameraAnchorTest {
    private val pixel = AnchorCatalog.load(listOf("camera"), "sdk_gphone64_x86_64").single()
    private val miui = AnchorCatalog.load(listOf("camera"), "M2102J20SG").single()

    private fun screen(app: String, vararg nodes: ObservationNode) = Observation(
        id = "obs",
        timestamp = 0,
        screenSize = ScreenSize(1080, 2400),
        app = app,
        tree = ObservationNode(ref = "root", type = "root", children = nodes.toList()),
    )

    private fun node(ref: String, id: String = "", text: String = "", desc: String = "", clickable: Boolean = false) =
        ObservationNode(
            ref = ref,
            id = id,
            text = text,
            description = desc,
            clickable = clickable,
            bounds = listOf(100, 100, 200, 200),
        )

    private fun AnchorDecisionPolicy.step(goal: String, observation: Observation): Decision = runBlocking {
        decide(DecisionInput(context = TurnContext(goal = goal), observation = observation, step = 0)).decision
    }

    private fun policy(app: AnchorApp, goal: String, clock: () -> Long = { 0L }): AnchorDecisionPolicy {
        val parsed = MissionParser.parse(app, goal)
        assertEquals("OK", parsed.status, parsed.reason)
        return AnchorDecisionPolicy(goal, listOf(app), mission = parsed, clock = clock)
    }

    @Test
    fun `Pixel camera takes a photo from the home screen`() {
        val pkg = "com.android.camera2"
        val id = "$pkg:id/"
        val photo = screen(
            pkg,
            node("preview", id = id + "preview_content"),
            node("shutter", id = id + "shutter_button", desc = "Shutter", clickable = true),
            node("progress", id = id + "progress_overlay"),
        )
        var clock = 0L
        val policy = policy(pixel, "Take one photo.") { clock }
        val tap = policy.step("Take one photo.", photo) as Decision.Act
        assertEquals("ui.tap", tap.action.kind)
        assertNull(tap.action.ref)
        assertTrue(tap.action.x != null && tap.action.y != null)
        val wait = policy.step("Take one photo.", photo) as Decision.Act
        assertEquals("ui.wait", wait.action.kind)
        assertEquals(1500, wait.action.timeoutMs)
        clock += 1500
        val done = policy.step("Take one photo.", photo) as Decision.Say
        assertTrue(done.answer.contains("Photo captured"), done.answer)
    }

    @Test
    fun `Pixel camera records a video through the mode list and waits the requested seconds`() {
        val pkg = "com.android.camera2"
        val id = "$pkg:id/"
        fun photo() = screen(
            pkg,
            node("preview", id = id + "preview_content"),
            node("shutter", id = id + "shutter_button", desc = "Shutter", clickable = true),
            node("progress", id = id + "progress_overlay"),
            node("mode", id = id + "accessibility_mode_toggle_button", desc = "Toggle mode list", clickable = true),
        )
        fun modeList() = screen(
            pkg,
            node("modes", id = id + "mode_list_layout"),
            node("list", id = id + "mode_list"),
            node("cling", id = id + "settings_cling"),
            node("settings", id = id + "settings_button"),
            node("video", desc = "Switch to Video Camera", clickable = true),
            node("camera", desc = "Switch to Camera Mode", clickable = true),
            node("camera_text", id = id + "selector_text", text = "Camera"),
            node("video_text", id = id + "selector_text", text = "Video"),
        )
        fun videoIdle() = screen(
            pkg,
            node("preview", id = id + "preview_content"),
            node("shutter", id = id + "shutter_button", desc = "Shutter", clickable = true),
            node("timer_rect", id = id + "recording_time_rect"),
        )
        fun recording() = screen(
            pkg,
            node("preview", id = id + "preview_content"),
            node("shutter", id = id + "shutter_button", desc = "Shutter", clickable = true),
            node("timer_rect", id = id + "recording_time_rect"),
            node("timer", id = id + "recording_time", text = "00:10"),
        )

        var clock = 0L
        val policy = policy(pixel, "Take 30 seconds video") { clock }
        val openModes = policy.step("Take 30 seconds video", photo()) as Decision.Act
        assertEquals("mode", openModes.action.ref)
        val pickVideo = policy.step("Take 30 seconds video", modeList()) as Decision.Act
        assertEquals("video", pickVideo.action.ref)

        val start = policy.step("Take 30 seconds video", videoIdle()) as Decision.Act
        assertEquals("ui.tap", start.action.kind)
        assertNull(start.action.ref)
        assertTrue(start.action.x != null && start.action.y != null)

        val recordWait = policy.step("Take 30 seconds video", recording()) as Decision.Act
        assertEquals("ui.wait", recordWait.action.kind)
        assertEquals(30_000, recordWait.action.timeoutMs)
        clock += 30_000
        val stop = policy.step("Take 30 seconds video", recording()) as Decision.Act
        assertEquals("ui.tap", stop.action.kind)
        assertTrue(stop.action.x != null && stop.action.y != null)

        val stopWait = policy.step("Take 30 seconds video", videoIdle()) as Decision.Act
        assertEquals("ui.wait", stopWait.action.kind)
        assertEquals(2500, stopWait.action.timeoutMs)
        clock += 2500
        val done = policy.step("Take 30 seconds video", videoIdle()) as Decision.Say
        assertTrue(done.answer.contains("Video captured"), done.answer)
    }

    @Test
    fun `MIUI camera keeps its own package and photo flow`() {
        val pkg = "com.android.camera"
        val id = "$pkg:id/"
        val photo = screen(
            pkg,
            node("preview", id = id + "preview_surface_view"),
            node("modes", id = id + "mode_select_view", desc = "Photo"),
            node("shutter", id = id + "shutter_button_horizontal", desc = "Shutter button", clickable = true),
        )
        var clock = 0L
        val policy = policy(miui, "Take one photo.") { clock }
        val tap = policy.step("Take one photo.", photo) as Decision.Act
        assertEquals("ui.tap", tap.action.kind)
        assertNull(tap.action.ref)
        assertTrue(tap.action.x != null && tap.action.y != null)
        val wait = policy.step("Take one photo.", photo) as Decision.Act
        assertEquals("ui.wait", wait.action.kind)
        assertEquals(1500, wait.action.timeoutMs)
        clock += 1500
        val done = policy.step("Take one photo.", photo) as Decision.Say
        assertTrue(done.answer.contains("Photo captured"), done.answer)
    }
}
