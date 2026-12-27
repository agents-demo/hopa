package com.hopa.agent.decision.hybrid

import com.hopa.agent.decision.Decision
import com.hopa.agent.decision.DecisionInput
import com.hopa.agent.decision.tree.TreeCandidates
import com.hopa.contracts.model.ActionScorer
import com.hopa.contracts.turn.TurnContext
import com.hopa.contracts.wire.Action
import com.hopa.contracts.wire.Observation
import com.hopa.contracts.wire.ObservationNode
import com.hopa.contracts.wire.ScreenSize
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.LocalDate

class HybridHelpersAndExtractorTest {

    private val baseDate = LocalDate.of(2026, 12, 27)

    @Test
    fun extracts_pipe_table_inline_kv_multiline_note_and_calendar_fields() {
        val expenseGoal = """
            Add the following expenses into the pro expense:
            name|amount_dollars|category_name|note
            Restaurant Meal|${'$'}81.82|Food|Urgent
        """.trimIndent()
        val exp = HybridParamExtractor.extract(expenseGoal, baseDate)
        assertEquals("Restaurant Meal", exp["title"])
        assertEquals("81.82", exp["amount"])
        assertEquals("Food", exp["category"])
        assertEquals("Urgent", exp["note"])

        val contactGoal = "Go to the new contact screen and enter the following details: " +
            "First Name: Charlie, Last Name: Adams, Phone: 783-873-2360, Phone Label: Work. Do NOT hit save."
        val contact = HybridParamExtractor.extract(contactGoal, baseDate)
        assertEquals("Charlie", contact["first_name"])
        assertEquals("Adams", contact["last_name"])
        assertEquals("783-873-2360", contact["phone"])
        assertEquals("Work", contact["phone_label"])

        val multiLineExpense = """
            Add an expense:
            Name: Coffee
            Amount: ${'$'}4.50
            Category: Food
            Note: Morning brew
        """.trimIndent()
        val mle = HybridParamExtractor.extract(multiLineExpense, baseDate)
        assertEquals("Coffee", mle["title"])
        assertEquals("4.50", mle["amount"])
        assertEquals("Food", mle["category"])
        assertEquals("Morning brew", mle["note"])

        val noteGoal = "Create a new note in Markor named edited_neat_banana.txt with the following text: " +
            "A journey of a thousand miles begins with a single step."
        val note = HybridParamExtractor.extract(noteGoal, baseDate)
        assertEquals("edited_neat_banana.txt", note["filename"])
        assertEquals("A journey of a thousand miles begins with a single step.", note["body"])

        val calGoal = "In Simple Calendar Pro, create a calendar event on 2023-10-28 at 22h with the title " +
            "'Workshop on Annual Report' and the description 'We will understand marketing strategies.'. " +
            "The event should last for 15 mins."
        val cal = HybridParamExtractor.extract(calGoal, baseDate)
        assertEquals("Workshop on Annual Report", cal["title"])
        assertEquals("We will understand marketing strategies.", cal["description"])
        assertEquals("15", cal["duration"])
        assertEquals("2023-10-28", cal["date"])
        assertEquals("22:00", cal["start_time"])
        assertNull(cal["phone"], "ISO date must not pollute extracted phone slot")

        val dateAndPhone = HybridParamExtractor.extract("On 2023-10-28 call 783-873-2360 at 10am", baseDate)
        assertEquals("2023-10-28", dateAndPhone["date"])
        assertEquals("783-873-2360", dateAndPhone["phone"])
    }

    @Test
    fun matchFieldValue_disambiguates_symmetric_field_pairs() {
        val contact = mapOf(
            "first_name" to "Charlie",
            "last_name" to "Adams",
            "phone" to "783-873-2360",
            "phone_label" to "Work",
        )
        assertEquals("Charlie", HybridParamExtractor.matchFieldValue("First name", "first_name", contact))
        assertEquals("Adams", HybridParamExtractor.matchFieldValue("Last name", "last_name", contact))
        assertEquals("783-873-2360", HybridParamExtractor.matchFieldValue("Phone", "phone_number", contact))
        assertEquals("Work", HybridParamExtractor.matchFieldValue("Phone label", "phone_type", contact))

        val event = mapOf("date" to "2023-10-28", "start_time" to "22:00")
        assertEquals("2023-10-28", HybridParamExtractor.matchFieldValue("Start date", "event_start_date", event))
        assertEquals("22:00", HybridParamExtractor.matchFieldValue("Start time", "event_start_time", event))
    }

    @Test
    fun resolves_launcher_and_target_app_packages() {
        assertTrue(HybridHelpers.isLauncherApp("com.google.android.apps.nexuslauncher"))
        assertTrue(HybridHelpers.isLauncherApp("com.android.launcher3"))
        assertTrue(HybridHelpers.isLauncherApp(""))
        assertFalse(HybridHelpers.isLauncherApp("net.gsantner.markor"))

        assertEquals("net.gsantner.markor", HybridHelpers.resolveTargetAppPackage("Create a note in Markor"))
        assertEquals("com.simplemobiletools.calendar.pro", HybridHelpers.resolveTargetAppPackage("In Simple Calendar Pro, add event"))
        assertEquals("com.google.android.contacts", HybridHelpers.resolveTargetAppPackage("Go to Contacts and add Charlie"))
        assertEquals("com.arduia.expense", HybridHelpers.resolveTargetAppPackage("Add expenses into the pro expense"))
        assertEquals("net.cozic.joplin", HybridHelpers.resolveTargetAppPackage("Open Joplin and add a note"))
        assertEquals("com.android.settings", HybridHelpers.resolveTargetAppPackage("Turn off Wi-Fi in Settings"))
        assertEquals("com.google.android.deskclock", HybridHelpers.resolveTargetAppPackage("Set an alarm in Clock"))
        assertEquals("com.android.camera2", HybridHelpers.resolveTargetAppPackage("Take one photo"))
        assertEquals("org.videolan.vlc", HybridHelpers.resolveTargetAppPackage("Create playlist in VLC"))
        assertEquals("code.name.monkey.retromusic", HybridHelpers.resolveTargetAppPackage("Play song in Retro Music"))
        assertNull(HybridHelpers.resolveTargetAppPackage("Do something completely unspecified"))
    }

    @Test
    fun timePickerModeToggleAction_triggers_only_for_radial_time_picker() {
        val timePickerObs = obs(
            "com.google.android.deskclock",
            ObservationNode(ref = "tp", type = "android.view.View", id = "pkg:id/material_timepicker_container", visible = true),
            ObservationNode(
                ref = "btn",
                type = "android.widget.Button",
                id = "pkg:id/material_timepicker_mode_button",
                description = "Switch to text input mode",
                clickable = true,
                visible = true,
                bounds = listOf(100, 1200, 200, 1300),
            ),
        )
        val act = HybridHelpers.timePickerModeToggleAction(timePickerObs)
        assertNotNull(act)
        assertEquals("ui.tap", act!!.kind)
        assertEquals("btn", act.ref)
        assertEquals(150, act.x)
        assertEquals(1250, act.y)

        val datePickerObs = obs(
            "com.simplemobiletools.calendar.pro",
            ObservationNode(ref = "dp", type = "android.widget.DatePicker", id = "pkg:id/material_calendar", visible = true),
            ObservationNode(ref = "btn", type = "android.widget.Button", id = "pkg:id/material_timepicker_mode_button", clickable = true, visible = true),
        )
        assertNull(HybridHelpers.timePickerModeToggleAction(datePickerObs))

        // Already in keyboard/text-input mode — must NOT oscillate back to radial clock.
        val textModeByFieldObs = obs(
            "com.google.android.deskclock",
            ObservationNode(ref = "tp", type = "android.view.View", id = "pkg:id/material_timepicker_container", visible = true),
            ObservationNode(ref = "hr", type = "android.widget.EditText", id = "pkg:id/material_hour_text_input", visible = true),
            ObservationNode(
                ref = "btn",
                type = "android.widget.Button",
                id = "pkg:id/material_timepicker_mode_button",
                description = "Switch to clock mode",
                clickable = true,
                visible = true,
            ),
        )
        assertNull(HybridHelpers.timePickerModeToggleAction(textModeByFieldObs))

        val textModeByDescObs = obs(
            "com.google.android.deskclock",
            ObservationNode(ref = "tp", type = "android.view.View", id = "pkg:id/material_timepicker_container", visible = true),
            ObservationNode(
                ref = "btn",
                type = "android.widget.Button",
                id = "pkg:id/material_timepicker_mode_button",
                description = "Switch to clock mode for the time input.",
                clickable = true,
                visible = true,
            ),
        )
        assertNull(HybridHelpers.timePickerModeToggleAction(textModeByDescObs))

        // Unrelated EditText outside the picker subtree must NOT suppress switching radial -> keyboard mode.
        val radialWithBgEditObs = obs(
            "com.google.android.deskclock",
            ObservationNode(ref = "bg_title", type = "android.widget.EditText", text = "Event title", visible = true),
            ObservationNode(
                ref = "tp",
                type = "android.view.View",
                id = "pkg:id/material_timepicker_container",
                visible = true,
                children = listOf(
                    ObservationNode(
                        ref = "btn",
                        type = "android.widget.Button",
                        id = "pkg:id/material_timepicker_mode_button",
                        description = "Switch to text input mode",
                        clickable = true,
                        visible = true,
                    ),
                ),
            ),
        )
        assertNotNull(HybridHelpers.timePickerModeToggleAction(radialWithBgEditObs))
    }

    @Test
    fun treeCandidates_typePayload_and_rawGoalEcho_block_goal_dumping() {
        val contactGoal = "Go to the new contact screen and enter the following details: First Name: Charlie, Last Name: Adams, Phone: 783-873-2360."
        assertTrue(HybridHelpers.isRawGoalEcho(TreeCandidates.typePayload(contactGoal), contactGoal))
        assertEquals("I will be late", TreeCandidates.typePayload("Send a message to Liat that I will be late"))
        assertEquals("Hello world", TreeCandidates.typePayload("Reply saying Hello world"))

        assertTrue(HybridHelpers.isRawGoalEcho("", contactGoal))
        assertTrue(HybridHelpers.isRawGoalEcho(contactGoal.take(64), contactGoal))
        assertFalse(HybridHelpers.isRawGoalEcho("783-873-2360", contactGoal))
    }

    @Test
    fun policy_launches_target_app_once_passes_params_note_and_rejects_raw_goal_echo() = runBlocking {
        val goal = "Create a new note in Markor named test.txt with the following text: hello world."
        var vlmCalls = 0
        var lastHandoffNote = ""
        val policy = HybridVlmDecisionPolicy(
            scorer = {
                ActionScorer { _, _, candidates ->
                    FloatArray(candidates.size) { if (it == 0) -1.0f else -20.0f }
                }
            },
            vlm = object : HybridVlmPort {
                override suspend fun decideStep(
                    input: DecisionInput,
                    topCandidates: List<String>,
                    handoffNote: String,
                ): VlmStepReply {
                    vlmCalls++
                    lastHandoffNote = handoffNote
                    return VlmStepReply.Act(Action(kind = "ui.tap", ref = "fab"), "tap fab")
                }
                override fun release() = Unit
            },
        )

        val launcherObs = obs(
            "com.google.android.apps.nexuslauncher",
            ObservationNode(ref = "icon", type = "TextView", text = "Markor", clickable = true, visible = true),
        )
        val first = policy.evaluate(DecisionInput(TurnContext(goal = goal, platform = "android"), launcherObs, step = 1))
        assertTrue(first is HybridVlmDecisionPolicy.HybridEval.Outcome)
        val firstAct = ((first as HybridVlmDecisionPolicy.HybridEval.Outcome).value.decision as Decision.Act).action
        assertEquals("ui.launch", firstAct.kind)
        assertEquals("net.gsantner.markor", firstAct.app)
        assertEquals(0, vlmCalls)

        // Second launcher frame with same goal must NOT loop ui.launch; falls through to mmBERT -> VLM with params hint.
        val second = policy.evaluate(
            DecisionInput(
                TurnContext(goal = goal, platform = "android"),
                obs(
                    "com.google.android.apps.nexuslauncher",
                    ObservationNode(ref = "other", type = "TextView", text = "Other app", clickable = true, visible = true),
                ),
                step = 2,
                launchedApps = setOf("net.gsantner.markor"),
            ),
        )
        // With single clickable icon and negative score, or risky/unusable candidate, force VLM check on empty-payload edit field.
        val editGoal = "Enter the following details: Phone: 783-873-2360. Do NOT hit save."
        val editObs = obs(
            "com.google.android.contacts",
            ObservationNode(ref = "phone", type = "android.widget.EditText", text = "Phone", clickable = true, visible = true),
        )
        val third = policy.evaluate(DecisionInput(TurnContext(goal = editGoal, platform = "android"), editObs, step = 3))
        assertTrue(third is HybridVlmDecisionPolicy.HybridEval.Outcome)
        assertTrue(vlmCalls >= 1, "raw-goal/empty TYPE must fall back to VLM instead of typing into Phone:")
        assertTrue(lastHandoffNote.contains("params={"), "expected params hint in VLM handoffNote, got: $lastHandoffNote")
        assertTrue(lastHandoffNote.contains("phone=783-873-2360"), "expected extracted phone in handoffNote, got: $lastHandoffNote")
        assertNotNull(second)
    }

    private fun obs(app: String, vararg kids: ObservationNode): Observation = Observation(
        id = "o1",
        timestamp = 0,
        screenSize = ScreenSize(1080, 2400),
        app = app,
        tree = ObservationNode(ref = "root", type = "FrameLayout", visible = true, children = kids.toList()),
    )
}
