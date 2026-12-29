package com.hopa.agent.decision.hybrid

import com.hopa.contracts.wire.Action
import com.hopa.contracts.wire.Observation
import com.hopa.contracts.wire.ObservationNode
import com.hopa.contracts.wire.ScreenSize
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class PackedMmBertCandidatesTest {

    @Test
    fun matches_shared_policy_node_text_fixed_rows_screen_and_json_history() {
        val obs = Observation(
            id = "o1",
            timestamp = 0,
            screenSize = ScreenSize(1080, 2400),
            app = "com.simplemobiletools.calendar.pro",
            tree = ObservationNode(
                ref = "root",
                type = "FrameLayout",
                visible = true,
                children = listOf(
                    ObservationNode(
                        ref = "ev",
                        type = "android.widget.Button",
                        text = "New Event",
                        description = "Create event",
                        id = "com.simplemobiletools.calendar.pro:id/calendar_fab",
                        clickable = true,
                        visible = true,
                    ),
                    // Textless clickable node MUST be excluded (shared_policy.py).
                    ObservationNode(ref = "empty", type = "View", clickable = true, visible = true),
                    // Scroll-only node MUST be excluded.
                    ObservationNode(ref = "scr", type = "RecyclerView", text = "List", scrollable = true, clickable = false, visible = true),
                    ObservationNode(
                        ref = "dt",
                        type = "android.widget.TextView",
                        text = "October 28 (Sat)",
                        id = "com.simplemobiletools.calendar.pro:id/event_start_date",
                        clickable = true,
                        visible = true,
                    ),
                ),
            ),
        )

        val view = PackedMmBertCandidates.build(obs)
        assertEquals(2, view.nodeCount)
        assertEquals("New Event | Create event | calendar_fab", view.rows[0].text)
        assertEquals("October 28 (Sat) | event_start_date", view.rows[1].text)
        assertEquals(PackedMmBertCandidates.FIXED_ROWS, view.labels.drop(2))
        assertEquals("New Event | Create event | calendar_fab ; October 28 (Sat) | event_start_date", view.screen)
        assertFalse(view.labels.any { it.contains("complete done") || it.startsWith("click ") })

        assertEquals(" | prior_actions: ", PackedMmBertCandidates.formatHistory(emptyList()))
        val h = PackedMmBertCandidates.formatHistory(
            listOf(
                PackedMmBertCandidates.formatActionJson(Action(kind = "ui.launch", app = "net.gsantner.markor")),
                PackedMmBertCandidates.formatActionJson(Action(kind = "ui.tap", x = 500, y = 900)),
            ),
        )
        assertEquals(
            " | prior_actions: {\"action_type\":\"open_app\",\"app_name\":\"net.gsantner.markor\"} ; {\"action_type\":\"click\",\"x\":500,\"y\":900}",
            h,
        )
    }

    @Test
    fun applyRankTimeMasks_vetoes_satisfied_rows_and_redirects_unsatisfied_save() {
        val obs = Observation(
            id = "o2",
            timestamp = 0,
            screenSize = ScreenSize(1080, 2400),
            app = "com.simplemobiletools.calendar.pro",
            tree = ObservationNode(
                ref = "root",
                type = "FrameLayout",
                visible = true,
                children = listOf(
                    ObservationNode(
                        ref = "d",
                        type = "android.widget.TextView",
                        text = "October 28 (Sat)",
                        id = "pkg:id/event_start_date",
                        clickable = true,
                        visible = true,
                    ),
                    ObservationNode(
                        ref = "t",
                        type = "android.widget.TextView",
                        text = "09:00",
                        id = "pkg:id/event_start_time",
                        clickable = true,
                        visible = true,
                    ),
                    ObservationNode(
                        ref = "s",
                        type = "android.widget.Button",
                        text = "Save",
                        id = "pkg:id/save",
                        clickable = true,
                        visible = true,
                    ),
                ),
            ),
        )
        val view = PackedMmBertCandidates.build(obs)
        val params = mapOf("date" to "2023-10-28", "start_time" to "22:00")
        // Date matches (satisfied -> -1e30), time does NOT match (below other rows so postArgmax != time), Save is raw argmax -> returns true!
        val scores = FloatArray(view.rows.size) { i ->
            when (i) {
                0 -> 2.0f  // satisfied date
                1 -> -5.0f // unsatisfied time (not top after Save masked)
                2 -> 5.0f  // Save (raw argmax)
                else -> -2.0f
            }
        }
        val forceVlm = PackedMmBertCandidates.applyRankTimeMasks(view, scores, "Add event on 2023-10-28 at 22:00", params)
        assertTrue(forceVlm, "Save argmax with unsatisfied time row must hand off to VLM")
        assertEquals(PackedMmBertCandidates.MASK_NEG, scores[0])
        assertEquals(PackedMmBertCandidates.MASK_NEG, scores[2])
    }
}
