package com.hopa.agent.decision.anchor

import com.hopa.agent.decision.Decision
import com.hopa.agent.decision.DecisionInput
import com.hopa.contracts.turn.TurnContext
import com.hopa.contracts.wire.Observation
import com.hopa.contracts.wire.ObservationNode
import com.hopa.contracts.wire.ScreenSize
import com.hopa.decision.anchor.AnchorCatalog
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.LocalDate

/**
 * The calendar anchor's add-event path, end to end against synthetic
 * uiautomator trees built from the real dumps (Google Calendar 2026.44.0,
 * emulator-5554). One policy serves the whole turn; the device date is pinned
 * to the capture date, so the date templates are deterministic.
 */
class CalendarAddEventTest {
    private companion object {
        const val CAL = "com.google.android.calendar"
        const val ID = "com.google.android.calendar:id/"
        const val EDIT = "android.widget.EditText"
        const val GOAL = "Open calendar and add my birthday in 2/7/2027"
        val NOW = LocalDate.of(2026, 11, 29)
    }

    private val app = AnchorCatalog.load(listOf("calendar")).single()

    private fun screen(app: String, vararg nodes: ObservationNode) = Observation(
        id = "obs",
        timestamp = 0,
        screenSize = ScreenSize(1080, 2400),
        app = app,
        tree = ObservationNode(ref = "e0", type = "root", children = nodes.toList()),
    )

    /** The month home: current-month grid (the date templates pin it), FAB, no event chip. */
    private fun home(vararg extra: ObservationNode) = screen(
        CAL,
        ObservationNode(ref = "h1", id = ID + "date_picker_button", description = "December", clickable = true),
        ObservationNode(description = "Sunday 01 November 2026, Open Schedule View"),
        ObservationNode(ref = "h2", description = "Creation menu", clickable = true),
        *extra,
    )

    private fun menu() = home(
        ObservationNode(ref = "m1", clickable = true, children = listOf(ObservationNode(text = "Event"))),
        ObservationNode(text = "Task"),
        ObservationNode(text = "Birthday"),
    )

    private fun editor(title: String) = screen(
        CAL,
        ObservationNode(ref = "e1", id = ID + "save", text = "Save", clickable = true),
        ObservationNode(ref = "e2", type = EDIT, id = ID + "title", text = title, focused = true),
        ObservationNode(
            ref = "e3",
            description = "Start date: Tue, Dec 1, 2026",
            text = "Tue, Dec 1, 2026",
            clickable = true,
        ),
        ObservationNode(text = "Event"),
        ObservationNode(text = "Task"),
        ObservationNode(text = "Birthday"),
    )

    private fun pickerCalendarMode() = screen(
        CAL,
        ObservationNode(ref = "p1", id = ID + "mtrl_picker_header_selection_text", text = "Dec 1, 2026"),
        ObservationNode(ref = "p2", id = ID + "mtrl_picker_header_toggle", clickable = true),
        ObservationNode(id = ID + "confirm_button", text = "OK", clickable = true),
    )

    private fun pickerTextMode(date: String) = screen(
        CAL,
        ObservationNode(ref = "p1", id = ID + "mtrl_picker_header_selection_text", text = "Feb 7, 2027"),
        ObservationNode(ref = "p2", id = ID + "mtrl_picker_header_toggle", clickable = true),
        ObservationNode(ref = "p3", type = EDIT, id = ID + "mtrl_picker_edit_text_date", text = date, focused = true),
        ObservationNode(ref = "p4", id = ID + "confirm_button", text = "OK", clickable = true),
    )

    /** The week view the calendar may open on: all seven day headers + the drawer button. */
    private fun weekView() = screen(
        CAL,
        ObservationNode(ref = "w1", description = "Show Calendar List and Settings drawer", clickable = true),
        ObservationNode(description = "Sunday 29 November 2026,"),
        ObservationNode(description = "Monday 30 November 2026,"),
        ObservationNode(description = "Tuesday 01 December 2026,"),
        ObservationNode(description = "Wednesday 02 December 2026,"),
        ObservationNode(description = "Thursday 03 December 2026,"),
        ObservationNode(description = "Friday 04 December 2026,"),
        ObservationNode(description = "Saturday 05 December 2026,"),
    )

    private fun drawerScreen() = screen(
        CAL,
        ObservationNode(ref = "d1", id = ID + "logo_lockup_container"),
        ObservationNode(ref = "d2", description = "Month view", clickable = true),
    )

    /** The month grid the home row kept from the last visit: no state matches it. */
    private fun wrongMonthGrid() = screen(
        CAL,
        ObservationNode(id = ID + "date_picker_button", description = "February", clickable = true),
        ObservationNode(description = "Sunday 07 February 2027, Open Schedule View"),
        ObservationNode(ref = "t1", description = "Jump to Today", clickable = true),
        ObservationNode(ref = "h2", description = "Creation menu", clickable = true),
    )

    private fun saved() = home(
        ObservationNode(description = "my birthday, 9:00 AM - 10:00 AM, user@example.com"),
        ObservationNode(description = "Sunday 07 February 2027, Open Schedule View"),
    )

    private fun AnchorDecisionPolicy.decide(observation: Observation?): Decision = runBlocking {
        decide(DecisionInput(context = TurnContext(goal = GOAL), observation = observation, step = 0)).decision
    }

    private fun AnchorDecisionPolicy.decideAtLimit(observation: Observation?): Decision = runBlocking {
        decide(
            DecisionInput(context = TurnContext(goal = GOAL), observation = observation, step = 0, atStepLimit = true),
        ).decision
    }

    @Test
    fun `the add-event prompt runs the whole flow and saves`() {
        val p = AnchorDecisionPolicy(GOAL, listOf(app), now = NOW)

        // Another app in front: no claim - which app to open is the model's
        // decision. The calendar is in front on the next screen (the model
        // launched it), and the mission claims the goal there.
        assertEquals(Decision.NoPath, p.decide(screen("com.android.launcher")))

        // Home: the FAB opens the creation menu.
        val fab = p.decide(home()) as Decision.Act
        assertEquals("ui.tap", fab.action.kind)
        assertEquals("h2", fab.action.ref)

        // Creation menu: tap Event.
        val event = p.decide(menu()) as Decision.Act
        assertEquals("ui.tap", event.action.kind)
        assertEquals("m1", event.action.ref)

        // Editor with an empty title: type it.
        val title = p.decide(editor("Add title")) as Decision.Act
        assertEquals("ui.type", title.action.kind)
        assertEquals("my birthday", title.action.text)

        // Title entered: open the start-date chip.
        val chip = p.decide(editor("my birthday")) as Decision.Act
        assertEquals("ui.tap", chip.action.kind)
        assertEquals("e3", chip.action.ref)

        // Date picker, calendar mode: switch to the text input.
        val toggle = p.decide(pickerCalendarMode()) as Decision.Act
        assertEquals("ui.tap", toggle.action.kind)
        assertEquals("p2", toggle.action.ref)

        // Text mode with today's date: type the wanted date.
        val typed = p.decide(pickerTextMode("12/01/2026, Date")) as Decision.Act
        assertEquals("ui.type", typed.action.kind)
        assertEquals("02/07/2027", typed.action.text)

        // Date entered: OK back to the editor.
        val ok = p.decide(pickerTextMode("02/07/2027, Date")) as Decision.Act
        assertEquals("ui.tap", ok.action.kind)
        assertEquals("p4", ok.action.ref)

        // The editor again, but the picker ran: Save, and the save finishes the
        // turn (the screen the app lands on afterwards is not reliable).
        val save = p.decide(editor("my birthday")) as Decision.Act
        assertEquals("ui.tap", save.action.kind)
        assertEquals("e1", save.action.ref)
        assertTrue(save.then.orEmpty().contains("Month view - event saved"), save.then.orEmpty())

        // The saved event chip on the month view still finishes the turn on its own.
        val say = p.decide(saved()) as Decision.Say
        assertTrue(say.answer.contains("Month view - event saved"), say.answer)
    }

    @Test
    fun `the calendar opening on another view is driven home first`() {
        val p = AnchorDecisionPolicy(GOAL, listOf(app), now = NOW)

        // Another app in front: no claim - the model decides the launch. The
        // week view the model brought in claims the goal.
        assertEquals(Decision.NoPath, p.decide(screen("com.android.launcher")))

        // The week view: open the navigation drawer.
        val drawer = p.decide(weekView()) as Decision.Act
        assertEquals("ui.tap", drawer.action.kind)
        assertEquals("w1", drawer.action.ref)

        // The drawer is still mid-open: the policy re-observes, never re-taps.
        assertEquals("ui.observe", (p.decide(drawerScreen()) as Decision.Act).action.kind)

        // The drawer: tap the Month view row.
        val row = p.decide(drawerScreen()) as Decision.Act
        assertEquals("ui.tap", row.action.kind)
        assertEquals("d2", row.action.ref)

        // The home row kept the last-viewed month, which no state matches: Jump to Today.
        val today = p.decide(wrongMonthGrid()) as Decision.Act
        assertEquals("ui.tap", today.action.kind)
        assertEquals("t1", today.action.ref)

        // The grid is still paging: re-observe before acting.
        assertEquals("ui.observe", (p.decide(home()) as Decision.Act).action.kind)

        // Home: the mission starts with the creation menu.
        val fab = p.decide(home()) as Decision.Act
        assertEquals("ui.tap", fab.action.kind)
        assertEquals("h2", fab.action.ref)
    }

    @Test
    fun `the step limit with the saved event on screen still finishes the turn`() {
        val p = AnchorDecisionPolicy(GOAL, listOf(app), now = NOW)

        // Walk to the save tap: the model launches the calendar, then home,
        // FAB, Event, title, chip, toggle, date, OK (each screen settles into
        // the expected state).
        assertEquals(Decision.NoPath, p.decide(screen("com.android.launcher")))
        assertEquals("ui.tap", (p.decide(home()) as Decision.Act).action.kind)
        assertEquals("ui.tap", (p.decide(menu()) as Decision.Act).action.kind)
        assertEquals("ui.type", (p.decide(editor("Add title")) as Decision.Act).action.kind)
        assertEquals("ui.tap", (p.decide(editor("my birthday")) as Decision.Act).action.kind)
        assertEquals("ui.tap", (p.decide(pickerCalendarMode()) as Decision.Act).action.kind)
        assertEquals("ui.type", (p.decide(pickerTextMode("12/01/2026, Date")) as Decision.Act).action.kind)
        assertEquals("ui.tap", (p.decide(pickerTextMode("02/07/2027, Date")) as Decision.Act).action.kind)

        // The save tap (the limit would cut off the settle step after it).
        assertEquals("ui.tap", (p.decide(editor("my birthday")) as Decision.Act).action.kind)

        // The last look: the saved event is on screen, so the turn ends with a Say.
        val say = p.decideAtLimit(saved()) as Decision.Say
        assertTrue(say.answer.contains("Month view - event saved"), say.answer)
    }

    @Test
    fun `an add prompt with no date is not routed`() {
        val p = AnchorDecisionPolicy("add an event tomorrow", listOf(app), now = NOW)
        val decision = p.decide(home())
        assertEquals(Decision.NoPath, decision)
        assertTrue(p.lastReason.contains("no anchor mission"), p.lastReason)
    }

    @Test
    fun `a title that hides the separator word goes to the model`() {
        val p = AnchorDecisionPolicy("add meeting in office in 2/7/2027", listOf(app), now = NOW)
        val decision = p.decide(home())
        assertEquals(Decision.NoPath, decision)
        assertTrue(p.lastReason.startsWith("ambiguous prompt"), p.lastReason)
    }
}
