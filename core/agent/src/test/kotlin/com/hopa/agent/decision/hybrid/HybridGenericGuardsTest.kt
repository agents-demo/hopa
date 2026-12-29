package com.hopa.agent.decision.hybrid

import com.hopa.agent.decision.DecisionInput
import com.hopa.contracts.turn.TurnContext
import com.hopa.contracts.wire.Observation
import com.hopa.contracts.wire.ObservationNode
import com.hopa.contracts.wire.ScreenSize
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.LocalDate

class HybridGenericGuardsTest {

    private val baseDate = LocalDate.of(2026, 12, 27) // Sunday

    @Test
    fun resolves_relative_dates_and_matches_visible_labels() {
        assertEquals("2026-12-27", HybridGenericGuards.resolveRelativeDateIso("Add event today", baseDate))
        assertEquals("2026-12-28", HybridGenericGuards.resolveRelativeDateIso("Add event tomorrow at 3pm", baseDate))
        assertEquals("2026-12-30", HybridGenericGuards.resolveRelativeDateIso("Meeting in 3 days", baseDate))
        assertEquals("2027-01-10", HybridGenericGuards.resolveRelativeDateIso("Event in 2 weeks", baseDate))
        assertEquals("2026-12-28", HybridGenericGuards.resolveRelativeDateIso("Call this Monday", baseDate))
        assertEquals("2027-01-04", HybridGenericGuards.resolveRelativeDateIso("Call next Monday", baseDate))

        assertTrue(HybridGenericGuards.dateTextMatchesIso("December 28 (Mon)", "2026-12-28"))
        assertTrue(HybridGenericGuards.dateTextMatchesIso("28 Dec 2026", "2026-12-28"))
        assertTrue(HybridGenericGuards.dateTextMatchesIso("2026-12-28", "2026-12-28"))
        assertTrue(HybridGenericGuards.dateTextMatchesIso("12/28/2026", "2026-12-28"))
        assertFalse(HybridGenericGuards.dateTextMatchesIso("December 27 (Sun)", "2026-12-28"))
    }

    @Test
    fun extracts_and_matches_24h_and_12h_times() {
        assertEquals("15:30", HybridGenericGuards.extractGoalTimeHhmm("Event tomorrow at 3:30 pm"))
        assertEquals("17:00", HybridGenericGuards.extractGoalTimeHhmm("Event at 17h"))
        assertEquals("05:00", HybridGenericGuards.extractGoalTimeHhmm("Wake up at 5h"))
        assertEquals("00:15", HybridGenericGuards.extractGoalTimeHhmm("Alarm at 12:15 am"))

        assertTrue(HybridGenericGuards.timeTextMatchesHhmm("15:30", "15:30"))
        assertTrue(HybridGenericGuards.timeTextMatchesHhmm("3:30 PM", "15:30"))
        assertTrue(HybridGenericGuards.timeTextMatchesHhmm("12:15 am", "00:15"))
        assertFalse(HybridGenericGuards.timeTextMatchesHhmm("14:00", "15:30"))
    }

    @Test
    fun detects_open_picker_and_dirty_editor_and_unsatisfied_calendar_rows() {
        val pickerObs = obs(
            ObservationNode(ref = "p", type = "android.widget.DatePicker", id = "com.example:id/material_calendar", visible = true),
        )
        assertTrue(HybridGenericGuards.hasUnsatisfiedFormState(input("Create event tomorrow", pickerObs), baseDate))

        // Persistent month/week calendar_view must NOT be mistaken for a modal picker dialog.
        val calendarHomeObs = obs(
            ObservationNode(ref = "cv", type = "android.view.View", id = "com.example:id/calendar_view", visible = true),
        )
        assertFalse(HybridGenericGuards.isPickerDialogOpen(calendarHomeObs))
        assertFalse(HybridGenericGuards.hasUnsatisfiedFormState(input("Check events tomorrow", calendarHomeObs), baseDate))

        val dirtyEditorObs = obs(
            ObservationNode(ref = "e", type = "android.widget.EditText", text = "Shopping list", visible = true),
            ObservationNode(ref = "s", type = "android.widget.ImageButton", id = "net.gsantner.markor:id/action_save", description = "Save", clickable = true, visible = true),
        )
        assertTrue(HybridGenericGuards.hasDirtyEditorWithSave(dirtyEditorObs))
        assertTrue(HybridGenericGuards.hasUnsatisfiedFormState(input("Create note", dirtyEditorObs), baseDate))

        val wrongDateObs = obs(
            ObservationNode(ref = "d", type = "android.widget.TextView", id = "com.simplemobiletools.calendar.pro:id/event_start_date", text = "December 27 (Sun)", visible = true),
            ObservationNode(ref = "t", type = "android.widget.TextView", id = "com.simplemobiletools.calendar.pro:id/event_start_time", text = "15:30", visible = true),
        )
        assertTrue(HybridGenericGuards.hasUnsatisfiedFormState(input("Add an event tomorrow at 3:30 pm", wrongDateObs), baseDate))

        val satisfiedObs = obs(
            ObservationNode(ref = "d", type = "android.widget.TextView", id = "com.simplemobiletools.calendar.pro:id/event_start_date", text = "December 28 (Mon)", visible = true),
            ObservationNode(ref = "t", type = "android.widget.TextView", id = "com.simplemobiletools.calendar.pro:id/event_start_time", text = "3:30 PM", visible = true),
        )
        assertFalse(HybridGenericGuards.hasUnsatisfiedFormState(input("Add an event tomorrow at 3:30 pm", satisfiedObs), baseDate))
    }

    private fun obs(vararg kids: ObservationNode): Observation = Observation(
        id = "o1",
        timestamp = 0,
        screenSize = ScreenSize(1080, 2400),
        app = "com.example",
        tree = ObservationNode(ref = "root", type = "FrameLayout", visible = true, children = kids.toList()),
    )

    private fun input(goal: String, observation: Observation): DecisionInput = DecisionInput(
        context = TurnContext(goal = goal, platform = "android"),
        observation = observation,
        step = 1,
    )
}
