package com.hopa.agent.decision.hybrid

import com.hopa.agent.decision.Decision
import com.hopa.agent.decision.DecisionInput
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

class HybridSliderAndFormGuardTest {

    @Test
    fun slider_rule_parses_targets_and_plans_horizontal_drag_once() {
        assertEquals(1.0, HybridSliderRule.parseTarget("Turn brightness to the max value."))
        assertEquals(0.0, HybridSliderRule.parseTarget("Set volume to minimum"))
        assertEquals(0.35, HybridSliderRule.parseTarget("Set brightness to 35%"))
        assertNull(HybridSliderRule.parseTarget("Turn on Wi-Fi"))

        val (start, endMax) = HybridSliderRule.slidePlan(listOf(100, 400, 900, 500), 1.0)
        assertEquals(500 to 450, start)
        assertEquals(960 to 450, endMax)

        val (_, endMin) = HybridSliderRule.slidePlan(listOf(100, 400, 900, 500), 0.0)
        assertEquals(40 to 450, endMin)

        val screen = obs(
            "com.android.systemui",
            ObservationNode(
                ref = "sb",
                type = "android.widget.SeekBar",
                id = "com.android.systemui:id/slider",
                bounds = listOf(100, 400, 980, 500),
                visible = true,
            ),
        )
        val (act, key, _) = HybridSliderRule.findAndPlan(screen, "Turn brightness to max", emptySet())!!
        assertEquals("ui.swipe", act.kind)
        assertEquals("sb", act.ref)
        assertEquals(540, act.x)
        assertEquals(1040, act.toX)
        assertNull(HybridSliderRule.findAndPlan(screen, "Turn brightness to max", setOf(key)))
    }

    @Test
    fun form_guard_filters_search_picker_dropdown_and_prohibited_commits() {
        val searchNode = ObservationNode(ref = "s", type = "android.widget.EditText", id = "pkg:id/search_src_text", text = "Search", visible = true)
        assertTrue(HybridFormGuard.isUnrelatedSearchField("Add a contact", searchNode))
        assertFalse(HybridFormGuard.isUnrelatedSearchField("Search for privacy", searchNode))
        assertTrue(HybridFormGuard.isUnrelatedSearchField("Add note 'search party'", searchNode))

        val pickerNode = ObservationNode(ref = "p", type = "android.widget.EditText", id = "pkg:id/material_hour_text_input", visible = true)
        assertTrue(HybridFormGuard.isPickerInput(pickerNode))

        val dropdownNode = ObservationNode(ref = "d", type = "android.widget.AutoCompleteTextView", id = "pkg:id/phone_type", text = "Mobile", visible = true)
        assertTrue(HybridFormGuard.isDropdownField(dropdownNode))

        val verbs = HybridFormGuard.prohibitedCommitVerbs("Enter contact details. Do NOT hit save.")
        assertEquals(setOf("save"), verbs)
        assertTrue(HybridFormGuard.matchesProhibitedCommit("Save", verbs))
        assertFalse(HybridFormGuard.matchesProhibitedCommit("Cancel", verbs))

        assertTrue(HybridFormGuard.isDuplicateFillText("  Weekend plans  ", setOf("Weekend plans")))
        assertFalse(HybridFormGuard.isDuplicateFillText("Different text", setOf("Weekend plans")))
    }

    @Test
    fun policy_exempts_det_steps_blocks_dup_launch_redirects_dup_type_to_save_and_includes_history() = runBlocking {
        // 1. Auto-fill and slider steps do not consume tracker.stepsTaken (maxSteps).
        val contactGoal = "Create a new note in Markor named test.md with the following text: hello body"
        var lastNote = ""
        val policy = HybridVlmDecisionPolicy(
            scorer = { ActionScorer { _, _, cands -> FloatArray(cands.size) { -18f } } },
            vlm = object : HybridVlmPort {
                override suspend fun decideStep(input: DecisionInput, topCandidates: List<String>, handoffNote: String): VlmStepReply {
                    lastNote = handoffNote
                    return when (input.step) {
                        10 -> VlmStepReply.Act(Action(kind = "ui.launch", app = "net.gsantner.markor"), "reopen")
                        11 -> VlmStepReply.Act(Action(kind = "ui.launch", app = "com.android.android.settings"), "typo")
                        else -> VlmStepReply.Act(Action(kind = "ui.type", text = "hello body"), "repeat body")
                    }
                }
                override fun release() = Unit
            },
        )
        val editorObs = obs(
            "net.gsantner.markor",
            ObservationNode(ref = "body", type = "android.widget.EditText", text = "body", visible = true),
            ObservationNode(ref = "save", type = "android.widget.ImageButton", id = "net.gsantner.markor:id/action_save", description = "Save", clickable = true, visible = true),
        )
        val fillEv = policy.evaluate(DecisionInput(TurnContext(goal = contactGoal, platform = "android"), editorObs, step = 1))
        assertTrue(fillEv is HybridVlmDecisionPolicy.HybridEval.Outcome)
        assertEquals(0, policy.tracker.stepsTaken)
        assertEquals(1, policy.tracker.deterministicSteps)

        // 2. Duplicate VLM ui.type of already-filled body redirects to Save (and note carries recent=[...]).
        val dupTypeEv = policy.evaluate(DecisionInput(TurnContext(goal = contactGoal, platform = "android"), editorObs, step = 2))
        assertTrue(dupTypeEv is HybridVlmDecisionPolicy.HybridEval.Outcome)
        val saveAct = ((dupTypeEv as HybridVlmDecisionPolicy.HybridEval.Outcome).value.decision as Decision.Act).action
        assertEquals("ui.tap", saveAct.kind)
        assertEquals("save", saveAct.ref)
        assertTrue(lastNote.contains("recent=["), "expected recent history in VLM handoffNote, got: $lastNote")

        // 3. Duplicate ui.launch on already-open app / typo escalates on the 2nd repeat (1st gently skips).
        val afterSaveObs = obs(
            "net.gsantner.markor",
            ObservationNode(ref = "saved", type = "android.widget.TextView", text = "test.md saved", visible = true),
        )
        val dupLaunch1 = policy.evaluate(DecisionInput(TurnContext(goal = contactGoal, platform = "android"), afterSaveObs, step = 10))
        assertTrue(dupLaunch1 is HybridVlmDecisionPolicy.HybridEval.Outcome)
        val afterScrollObs = obs(
            "net.gsantner.markor",
            ObservationNode(ref = "saved2", type = "android.widget.TextView", text = "scrolled list", visible = true),
        )
        val typoLaunch2 = policy.evaluate(DecisionInput(TurnContext(goal = contactGoal, platform = "android"), afterScrollObs, step = 11))
        assertTrue(typoLaunch2 is HybridVlmDecisionPolicy.HybridEval.Escalate)
        assertEquals(HybridFailureReason.NO_PROGRESS_LOOP, (typoLaunch2 as HybridVlmDecisionPolicy.HybridEval.Escalate).reason)
    }

    @Test
    fun policy_blocks_prohibited_save_on_mmbert_fast_path() = runBlocking {
        var vlmCalled = false
        val policy = HybridVlmDecisionPolicy(
            scorer = {
                ActionScorer { _, _, cands ->
                    FloatArray(cands.size) { i -> if (cands[i].contains("Save")) -1.0f else -20.0f }
                }
            },
            vlm = object : HybridVlmPort {
                override suspend fun decideStep(input: DecisionInput, topCandidates: List<String>, handoffNote: String): VlmStepReply {
                    vlmCalled = true
                    return VlmStepReply.Done("entered contact details", "done")
                }
                override fun release() = Unit
            },
        )
        val screen = obs(
            "com.google.android.contacts",
            ObservationNode(ref = "save", type = "android.widget.Button", text = "Save", clickable = true, visible = true),
            ObservationNode(ref = "other", type = "android.widget.TextView", text = "Name", clickable = true, visible = true),
        )
        val ev = policy.evaluate(
            DecisionInput(TurnContext(goal = "Enter contact details. Do NOT hit save.", platform = "android"), screen, step = 1),
        )
        assertNotNull(ev)
        assertTrue(vlmCalled, "Save must be blocked on mmBERT fast path when goal says Do NOT hit save")
    }

    @Test
    fun policy_completes_after_save_on_dup_type_and_blocks_hallucinated_goal_app_relaunch() = runBlocking {
        // 1. Markor regression: after formguard redirects dup-type to Save, another dup-type completes cleanly instead of corrupting the file.
        val noteGoal = "Create a new note in Markor named test.md with the following text: hello body"
        val notePolicy = HybridVlmDecisionPolicy(
            scorer = { ActionScorer { _, _, cands -> FloatArray(cands.size) { -18f } } },
            vlm = object : HybridVlmPort {
                override suspend fun decideStep(input: DecisionInput, topCandidates: List<String>, handoffNote: String): VlmStepReply =
                    VlmStepReply.Act(Action(kind = "ui.type", text = "hello body"), "repeat body")
                override fun release() = Unit
            },
        )
        val noteObs = obs(
            "net.gsantner.markor",
            ObservationNode(ref = "body", type = "android.widget.EditText", text = "body", visible = true),
            ObservationNode(ref = "save", type = "android.widget.ImageButton", id = "net.gsantner.markor:id/action_save", description = "Save", clickable = true, visible = true),
        )
        val noteObsFilled = obs(
            "net.gsantner.markor",
            ObservationNode(ref = "body", type = "android.widget.EditText", text = "hello body", visible = true),
            ObservationNode(ref = "save", type = "android.widget.ImageButton", id = "net.gsantner.markor:id/action_save", description = "Save", clickable = true, visible = true),
        )
        notePolicy.evaluate(DecisionInput(TurnContext(goal = noteGoal, platform = "android"), noteObs, step = 1)) // autofill
        val saveEv = notePolicy.evaluate(DecisionInput(TurnContext(goal = noteGoal, platform = "android"), noteObsFilled, step = 2))
        assertEquals("save", ((saveEv as HybridVlmDecisionPolicy.HybridEval.Outcome).value.decision as Decision.Act).action.ref)
        val doneEv = notePolicy.evaluate(DecisionInput(TurnContext(goal = noteGoal, platform = "android"), noteObsFilled, step = 3))
        assertTrue(doneEv is HybridVlmDecisionPolicy.HybridEval.Escalate)
        assertEquals(HybridFailureReason.PREMATURE_DONE, (doneEv as HybridVlmDecisionPolicy.HybridEval.Escalate).reason)

        // 2. Calendar regression: hallucinated `open com.simplecalendar` while already inside `com.simplemobiletools.calendar.pro` is blocked.
        val calGoal = "In Simple Calendar Pro, create an event tomorrow."
        val calPolicy = HybridVlmDecisionPolicy(
            scorer = { ActionScorer { _, _, cands -> FloatArray(cands.size) { -18f } } },
            vlm = object : HybridVlmPort {
                override suspend fun decideStep(input: DecisionInput, topCandidates: List<String>, handoffNote: String): VlmStepReply =
                    VlmStepReply.Act(Action(kind = "ui.launch", app = "com.simplecalendar"), "reopen calendar")
                override fun release() = Unit
            },
        )
        val calObs = obs(
            "com.simplemobiletools.calendar.pro",
            ObservationNode(ref = "fab", type = "android.widget.Button", text = "New Event", clickable = true, visible = true),
        )
        val first = calPolicy.evaluate(DecisionInput(TurnContext(goal = calGoal, platform = "android"), calObs, step = 1))
        assertTrue(first is HybridVlmDecisionPolicy.HybridEval.Outcome)
        assertEquals("ui.scroll", ((first as HybridVlmDecisionPolicy.HybridEval.Outcome).value.decision as Decision.Act).action.kind)
        val second = calPolicy.evaluate(DecisionInput(TurnContext(goal = calGoal, platform = "android"), calObs, step = 2))
        assertTrue(second is HybridVlmDecisionPolicy.HybridEval.Escalate)
        assertEquals(HybridFailureReason.NO_PROGRESS_LOOP, (second as HybridVlmDecisionPolicy.HybridEval.Escalate).reason)
    }

    private fun obs(app: String, vararg kids: ObservationNode): Observation = Observation(
        id = "o1",
        timestamp = 0,
        screenSize = ScreenSize(1080, 2400),
        app = app,
        tree = ObservationNode(ref = "root", type = "FrameLayout", visible = true, children = kids.toList()),
    )
}
