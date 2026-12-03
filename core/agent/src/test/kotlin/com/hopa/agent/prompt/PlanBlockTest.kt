package com.hopa.agent.prompt

import com.hopa.contracts.turn.PlanStep
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class PlanBlockTest {
    private val steps = listOf(
        PlanStep("Open Calculator", "com.android.calculator"),
        PlanStep("Open Contacts", "com.android.contacts"),
        PlanStep("Open Gallery", "com.android.gallery"),
    )

    @Test
    fun the_first_unopened_step_is_current() {
        assertEquals(
            steps[0],
            PlanBlock.current(steps, foreground = "", launched = emptySet(), step = 0),
        )
        assertEquals(
            steps[1],
            PlanBlock.current(steps, foreground = "", launched = setOf(steps[0].app), step = 1),
        )
    }

    @Test
    fun the_app_in_front_keeps_its_step() {
        assertEquals(
            steps[0],
            PlanBlock.current(steps, foreground = steps[0].app, launched = setOf(steps[0].app), step = 1),
        )
    }

    @Test
    fun the_text_lists_every_step_and_marks_the_current_one() {
        val text = PlanBlock.text(steps, steps[1])

        assertTrue(text.contains("APP PLAN (approved):"))
        assertTrue(text.contains("1) Open Calculator"))
        assertTrue(text.contains("2) Open Contacts"))
        assertTrue(text.contains("<- current"))
        assertTrue(text.contains("do not restart"))
    }

    @Test
    fun no_plan_is_no_text() {
        assertNull(PlanBlock.current(emptyList(), "", emptySet(), 0))
        assertEquals("", PlanBlock.text(emptyList(), null))
    }
}
