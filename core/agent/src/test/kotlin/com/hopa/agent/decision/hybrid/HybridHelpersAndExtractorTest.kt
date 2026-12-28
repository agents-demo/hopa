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
        // Step 3: deterministic form-filling enters Phone directly (0 VLM calls!).
        val editGoal = "Enter the following details: Phone: 783-873-2360. Do NOT hit save."
        val editObs = obs(
            "com.google.android.contacts",
            ObservationNode(ref = "phone", type = "android.widget.EditText", text = "Phone", clickable = true, visible = true),
        )
        val third = policy.evaluate(DecisionInput(TurnContext(goal = editGoal, platform = "android"), editObs, step = 3))
        assertTrue(third is HybridVlmDecisionPolicy.HybridEval.Outcome)
        val autoAct = ((third as HybridVlmDecisionPolicy.HybridEval.Outcome).value.decision as Decision.Act).action
        assertEquals("ui.type", autoAct.kind)
        assertEquals("phone", autoAct.ref)
        assertEquals("783-873-2360", autoAct.text)
        assertEquals(0, vlmCalls)

        // Step 4: once Phone slot is already used, raw-goal echo is rejected and routes to VLM with params hint.
        val fourthObs = obs(
            "com.google.android.contacts",
            ObservationNode(ref = "notes", type = "android.widget.EditText", text = "Company", clickable = true, visible = true),
        )
        val fourth = policy.evaluate(DecisionInput(TurnContext(goal = editGoal, platform = "android"), fourthObs, step = 4))
        assertTrue(fourth is HybridVlmDecisionPolicy.HybridEval.Outcome)
        assertTrue(vlmCalls >= 1, "raw-goal TYPE must fall back to VLM instead of dumping instruction text")
        assertTrue(lastHandoffNote.contains("params={"), "expected params hint in VLM handoffNote, got: $lastHandoffNote")
        assertTrue(lastHandoffNote.contains("phone=783-873-2360"), "expected extracted phone in handoffNote, got: $lastHandoffNote")
        assertNotNull(second)
    }

    @Test
    fun nextAutoFillAction_fills_contact_and_expense_fields_without_repeating() {
        val contactGoal = "Go to the new contact screen and enter: First Name: Charlie, Last Name: Adams, Phone: 783-873-2360, Phone Label: Work."
        val params = HybridParamExtractor.extract(contactGoal, baseDate)
        val screen = obs(
            "com.google.android.contacts",
            ObservationNode(ref = "fn", type = "android.widget.EditText", text = "First name", visible = true),
            ObservationNode(ref = "ln", type = "android.widget.EditText", text = "Last name", visible = true),
            ObservationNode(ref = "ph", type = "android.widget.EditText", text = "Phone", visible = true),
            ObservationNode(ref = "srch", type = "android.widget.EditText", id = "pkg:id/search_src_text", text = "Search", visible = true),
        )
        val used = mutableSetOf<String>()
        val filled = mutableSetOf<String>()

        val p1 = HybridHelpers.nextAutoFillAction(screen, params, used, filled)!!
        assertEquals("first_name", p1.slot)
        assertEquals("Charlie", p1.value)
        assertEquals("fn", p1.action.ref)
        used += p1.slot; filled += p1.action.ref!!

        val p2 = HybridHelpers.nextAutoFillAction(screen, params, used, filled)!!
        assertEquals("last_name", p2.slot)
        assertEquals("Adams", p2.value)
        assertEquals("ln", p2.action.ref)
        used += p2.slot; filled += p2.action.ref!!

        val p3 = HybridHelpers.nextAutoFillAction(screen, params, used, filled)!!
        assertEquals("phone", p3.slot)
        assertEquals("783-873-2360", p3.value)
        assertEquals("ph", p3.action.ref)
        used += p3.slot; filled += p3.action.ref!!

        // Search box & already-used slots must NOT be filled again.
        assertNull(HybridHelpers.nextAutoFillAction(screen, params, used, filled))
    }

    @Test
    fun date_and_time_picker_sessions_drive_dialogs_to_ok() {
        val dp = DatePickerSession()
        val calParams = mapOf("date" to "2023-10-28", "start_time" to "22:15", "duration" to "15")
        val dateObs = obs(
            "com.simplemobiletools.calendar.pro",
            ObservationNode(ref = "cal", type = "android.widget.DatePicker", id = "pkg:id/material_calendar", visible = true),
            ObservationNode(ref = "d28", type = "android.widget.TextView", text = "28", description = "28 October 2023", clickable = true, visible = true),
            ObservationNode(ref = "ok", type = "android.widget.Button", id = "pkg:id/confirm_button", text = "OK", clickable = true, visible = true),
        )
        val (selAct, _) = dp.planNext(dateObs, calParams)!!
        assertEquals("ui.tap", selAct.kind)
        assertEquals("d28", selAct.ref)
        val (okAct, _) = dp.planNext(dateObs, calParams)!!
        assertEquals("ui.tap", okAct.kind)
        assertEquals("ok", okAct.ref)

        val tp = TimePickerSession()
        val radialObs = obs(
            "com.simplemobiletools.calendar.pro",
            ObservationNode(ref = "t", type = "android.view.View", id = "pkg:id/material_timepicker_container", visible = true),
            ObservationNode(ref = "mode", type = "android.widget.Button", id = "pkg:id/material_timepicker_mode_button", description = "Switch to text input mode", clickable = true, visible = true),
        )
        val (toggleAct, _) = tp.planNext(radialObs, calParams, lastTapLabel = "Start time")!!
        assertEquals("ui.tap", toggleAct.kind)
        assertEquals("mode", toggleAct.ref)

        val textObs = obs(
            "com.simplemobiletools.calendar.pro",
            ObservationNode(ref = "t", type = "android.view.View", id = "pkg:id/material_timepicker_container", visible = true),
            ObservationNode(ref = "h", type = "android.widget.EditText", id = "pkg:id/material_hour_text_input", text = "09", visible = true),
            ObservationNode(ref = "m", type = "android.widget.EditText", id = "pkg:id/material_minute_text_input", text = "00", visible = true),
            ObservationNode(ref = "ok", type = "android.widget.Button", id = "pkg:id/material_timepicker_ok_button", text = "OK", clickable = true, visible = true),
        )
        val (hAct, _) = tp.planNext(textObs, calParams)!!
        assertEquals("ui.type", hAct.kind)
        assertEquals("h", hAct.ref)
        assertEquals("22", hAct.text)
        val (mAct, _) = tp.planNext(textObs, calParams)!!
        assertEquals("ui.type", mAct.kind)
        assertEquals("m", mAct.ref)
        assertEquals("15", mAct.text)
        val (tOk, _) = tp.planNext(textObs, calParams)!!
        assertEquals("ui.tap", tOk.kind)
        assertEquals("ok", tOk.ref)
    }

    @Test
    fun policy_blocks_weak_back_logit_and_routes_to_vlm() = runBlocking {
        var vlmCalled = false
        val policy = HybridVlmDecisionPolicy(
            scorer = {
                ActionScorer { _, _, candidates ->
                    // Score "action: navigate back" highest at -12.0 (above -15.0 OOD floor, below -10.0 nav floor).
                    FloatArray(candidates.size) { i ->
                        if (candidates[i] == "action: navigate back") -12.0f else -20.0f
                    }
                }
            },
            vlm = object : HybridVlmPort {
                override suspend fun decideStep(input: DecisionInput, topCandidates: List<String>, handoffNote: String): VlmStepReply {
                    vlmCalled = true
                    assertTrue(handoffNote.contains("weak_nav_logit"), "expected weak_nav_logit, got: $handoffNote")
                    return VlmStepReply.Act(Action(kind = "ui.tap", ref = "save"), "vlm tap")
                }
                override fun release() = Unit
            },
        )
        val screen = obs(
            "com.simplemobiletools.calendar.pro",
            ObservationNode(ref = "save", type = "android.widget.Button", text = "Save", clickable = true, visible = true),
        )
        val ev = policy.evaluate(DecisionInput(TurnContext(goal = "Add event tomorrow", platform = "android"), screen, step = 1))
        assertTrue(vlmCalled, "weak BACK logit must fall through to VLM instead of backing out")
        assertTrue(ev is HybridVlmDecisionPolicy.HybridEval.Outcome)
        val act = ((ev as HybridVlmDecisionPolicy.HybridEval.Outcome).value.decision as Decision.Act).action
        assertEquals("save", act.ref)
    }

    @Test
    fun findEditableAt_resolves_containing_and_nearest_edit_text() {
        val screen = obs(
            "com.google.android.contacts",
            ObservationNode(ref = "e1", type = "android.widget.EditText", bounds = listOf(100, 400, 900, 520), visible = true),
            ObservationNode(ref = "e2", type = "android.widget.EditText", bounds = listOf(100, 700, 900, 820), visible = true),
        )
        assertEquals("e1", HybridHelpers.findEditableAt(screen, 500, 460)?.ref)
        assertEquals("e2", HybridHelpers.findEditableAt(screen, 500, 850)?.ref)
        assertNull(HybridHelpers.findEditableAt(screen, 500, 1500))
    }

    private fun obs(app: String, vararg kids: ObservationNode): Observation = Observation(
        id = "o1",
        timestamp = 0,
        screenSize = ScreenSize(1080, 2400),
        app = app,
        tree = ObservationNode(ref = "root", type = "FrameLayout", visible = true, children = kids.toList()),
    )
}
