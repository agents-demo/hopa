package com.hopa.agent.decision.hybrid

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class HybridEscalationTest {

    @Test
    fun step_and_time_budgets_escalate_cleanly() {
        var now = 1_000L
        val tracker = HybridProgressTracker(
            budget = HybridBudget(maxSteps = 2, budgetMillis = 240_000L),
            clock = { now },
        )
        assertNull(tracker.checkBudget())
        tracker.recordAction("ui.tap", "tap|b1")
        tracker.recordAction("ui.tap", "tap|b2")
        assertEquals(HybridFailureReason.STEP_LIMIT, tracker.checkBudget())

        val timeTracker = HybridProgressTracker(
            budget = HybridBudget(maxSteps = 12, budgetMillis = 240_000L),
            clock = { now },
        )
        assertNull(timeTracker.checkBudget())
        now += 240_000L
        assertEquals(HybridFailureReason.TIME_BUDGET, timeTracker.checkBudget())
    }

    @Test
    fun noop_streak_and_scroll_edge_stall_trigger_tier_b_escalation() {
        val tapTracker = HybridProgressTracker(budget = HybridBudget(maxNoOpStreak = 3))
        assertNull(tapTracker.observeBeforeAction("H1"))
        tapTracker.recordAction("ui.tap", "tap|x")
        assertNull(tapTracker.observeBeforeAction("H1"))
        tapTracker.recordAction("ui.tap", "tap|y")
        assertNull(tapTracker.observeBeforeAction("H1"))
        tapTracker.recordAction("ui.tap", "tap|z")
        assertEquals(HybridFailureReason.NO_PROGRESS_LOOP, tapTracker.observeBeforeAction("H1"))

        val scrollTracker = HybridProgressTracker(budget = HybridBudget(maxScrollEdgeStalls = 2))
        assertNull(scrollTracker.observeBeforeAction("S1"))
        scrollTracker.recordAction("ui.scroll", "scroll|down")
        assertNull(scrollTracker.observeBeforeAction("S1"))
        scrollTracker.recordAction("ui.scroll", "scroll|down")
        assertEquals(HybridFailureReason.SCROLL_EDGE_STALL, scrollTracker.observeBeforeAction("S1"))
    }

    @Test
    fun two_state_cycle_triggers_cycle_detected() {
        val tracker = HybridProgressTracker(budget = HybridBudget(maxCycleHits = 2))
        assertNull(tracker.observeBeforeAction("A"))
        tracker.recordAction("ui.tap", "tap|tab2")
        assertNull(tracker.observeBeforeAction("B"))
        tracker.recordAction("ui.tap", "tap|tab1")
        assertNull(tracker.observeBeforeAction("A"))
        tracker.recordAction("ui.tap", "tap|tab2")
        assertNull(tracker.observeBeforeAction("B")) // cycleHit #1 (A-B-A-B)
        tracker.recordAction("ui.tap", "tap|tab1")
        assertEquals(HybridFailureReason.CYCLE_DETECTED, tracker.observeBeforeAction("A")) // cycleHit #2
        assertTrue(tracker.effectiveMutations > 0)
    }

    @Test
    fun tier_c_false_done_checks_catch_unsatisfied_unproven_and_premature_done() {
        val tracker = HybridProgressTracker()
        assertEquals(
            HybridFailureReason.UNSATISFIED_FIELDS,
            tracker.checkDoneClaim("Create an event", "Done.", hasUnsatisfiedFields = true),
        )
        assertEquals(
            HybridFailureReason.UNPROVEN_ANSWER,
            tracker.checkDoneClaim("What time is it?", "I cannot find the time on screen."),
        )
        assertEquals(
            HybridFailureReason.PREMATURE_DONE,
            tracker.checkDoneClaim("Create a calendar event tomorrow", "Event created!"),
        )
        assertEquals(
            HybridFailureReason.PREMATURE_DONE,
            tracker.checkDoneClaim("Turn wifi off.", "Done!"),
        )
        assertEquals(
            HybridFailureReason.PREMATURE_DONE,
            tracker.checkDoneClaim("Switch bluetooth on.", "Turned on."),
        )
        // After a real screen-changing mutation, done claim passes Tier C.
        tracker.observeBeforeAction("FORM")
        tracker.recordAction("ui.tap", "tap|save")
        tracker.observeBeforeAction("SAVED")
        assertNull(tracker.checkDoneClaim("Create a calendar event tomorrow", "Event created!"))
    }
}
