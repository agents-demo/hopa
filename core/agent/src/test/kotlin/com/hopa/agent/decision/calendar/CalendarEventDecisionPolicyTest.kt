package com.hopa.agent.decision.calendar

import com.hopa.agent.decision.Decision
import com.hopa.agent.decision.DecisionInput
import com.hopa.contracts.ports.InstalledApp
import com.hopa.contracts.turn.TurnContext
import com.hopa.contracts.wire.Observation
import com.hopa.contracts.wire.ObservationNode
import com.hopa.contracts.wire.ScreenSize
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.LocalDateTime
import java.time.ZoneId

class CalendarEventDecisionPolicyTest {
    private val now = LocalDateTime.of(2026, 12, 29, 15, 47)
    private val zone = ZoneId.of("Asia/Jerusalem")
    private val apps = listOf(
        InstalledApp("com.google.android.calendar", "Calendar"),
        InstalledApp("com.samsung.android.calendar", "Calendar"),
    )

    @Test
    fun `an event goal creates the prefilled event, saves it and finishes`() = runBlocking {
        val policy = CalendarEventDecisionPolicy.create(
            "Open Calendar and set meeting for 16:30 - choose anything for details",
            apps,
            now,
            zone,
        )!!

        val create = policy.decide(input(observation()))
        val event = (create.decision as Decision.Act).action
        assertEquals("system.addEvent", event.kind)
        assertEquals("com.samsung.android.calendar", event.app)
        assertEquals("Meeting|2026-12-29T16:30|60m", event.text)

        val save = policy.decide(
            input(observation(button("e5", "Save"), app = "com.samsung.android.calendar")),
        )
        val tap = (save.decision as Decision.Act).action
        assertEquals("ui.tap", tap.kind)
        assertEquals("e5", tap.ref)

        val done = policy.decide(input(observation(ObservationNode(text = "Calendar"))))
        assertTrue(done.decision is Decision.Say)
        assertTrue((done.decision as Decision.Say).answer.contains("16:30"))
    }

    @Test
    fun `another app's Save button is never tapped while the editor opens`() = runBlocking {
        val policy = CalendarEventDecisionPolicy.create(
            "Open Calendar and set meeting for 16:30",
            apps,
            now,
            zone,
        )!!
        policy.decide(input(observation()))

        val foreign = policy.decide(
            input(observation(button("e9", "Save"), app = "com.example.notes")),
        )
        assertEquals("ui.wait", (foreign.decision as Decision.Act).action.kind)

        val editor = policy.decide(input(observation(button("e5", "Save"))))
        assertEquals("ui.tap", (editor.decision as Decision.Act).action.kind)
    }

    @Test
    fun `an editor header without a Save node is saved by a header tap`() = runBlocking {
        val policy = CalendarEventDecisionPolicy.create(
            "Open Calendar and set meeting for 16:30",
            apps,
            now,
            zone,
        )!!
        policy.decide(input(observation()))
        val header = ObservationNode(
            type = "RelativeLayout",
            id = "com.google.android.calendar:id/header",
            bounds = listOf(0, 95, 1080, 275),
            children = listOf(
                ObservationNode(
                    type = "ImageButton",
                    id = "com.google.android.calendar:id/close",
                    description = "Cancel",
                    clickable = true,
                ),
                ObservationNode(type = "EditText", id = "com.google.android.calendar:id/title", text = "Meeting"),
            ),
        )
        val save = policy.decide(input(observation(header)))
        val tap = (save.decision as Decision.Act).action
        assertEquals("ui.tap", tap.kind)
        assertNull(tap.ref)
        assertEquals(913, tap.x)
        assertEquals(194, tap.y)

        val done = policy.decide(input(observation(ObservationNode(text = "Calendar"))))
        assertTrue(done.decision is Decision.Say)
    }

    @Test
    fun `a Save control exposed only by resource id is tapped`() = runBlocking {
        val policy = CalendarEventDecisionPolicy.create(
            "Open Calendar and set meeting for 16:30",
            apps,
            now,
            zone,
        )!!
        policy.decide(input(observation()))
        val saved = ObservationNode(
            ref = "e7",
            type = "android.view.View",
            id = "com.google.android.calendar:id/save",
            clickable = false,
            enabled = true,
            visible = true,
        )
        val save = policy.decide(input(observation(saved)))
        val tap = (save.decision as Decision.Act).action
        assertEquals("ui.tap", tap.kind)
        assertEquals("e7", tap.ref)
    }

    @Test
    fun `questions, deletions and slash dates stay on their normal paths`() {
        assertNull(
            CalendarEventDecisionPolicy.create("What's on my calendar today?", apps, now, zone),
        )
        assertNull(
            CalendarEventDecisionPolicy.create("Delete the meeting on my calendar", apps, now, zone),
        )
        assertNull(
            CalendarEventDecisionPolicy.create(
                "Open calendar and add my birthday in 2/7/2027",
                apps,
                now,
                zone,
            ),
        )
    }

    @Test
    fun `google calendar is chosen when it is the only calendar installed`() = runBlocking {
        val googleOnly = listOf(InstalledApp("com.google.android.calendar", "Calendar"))
        val policy = CalendarEventDecisionPolicy.create(
            "Open Calendar and set meeting for 16:30",
            googleOnly,
            now,
            zone,
        )!!
        val event = (policy.decide(input(observation())).decision as Decision.Act).action
        assertEquals("com.google.android.calendar", event.app)
    }

    private fun observation(
        vararg children: ObservationNode,
        app: String = "com.google.android.calendar",
    ): Observation = Observation(
        id = "obs",
        timestamp = 1L,
        screenSize = ScreenSize(1080, 2400),
        tree = ObservationNode(type = "root", children = children.toList()),
        app = app,
    )

    private fun button(ref: String, label: String): ObservationNode = ObservationNode(
        ref = ref,
        type = "Button",
        text = label,
        clickable = true,
        enabled = true,
        visible = true,
    )

    private fun input(observation: Observation): DecisionInput = DecisionInput(
        context = TurnContext(goal = "Open Calendar and set meeting for 16:30", platform = "android"),
        observation = observation,
        step = 0,
    )
}
