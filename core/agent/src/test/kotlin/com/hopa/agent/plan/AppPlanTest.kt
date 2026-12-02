package com.hopa.agent.plan

import com.hopa.contracts.ports.InstalledApp
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class AppPlanTest {

    private val installed = listOf(
        InstalledApp("com.google.android.apps.maps", "Maps"),
        InstalledApp("com.samsung.android.calendar", "Calendar"),
        InstalledApp("com.android.chrome", "Chrome"),
    )

    @Test
    fun `plan lines are scoped to the installed app they name`() {
        val plan = AppPlan.of(
            goal = "Go to the office",
            lines = listOf("Open Maps and find the office", "Add the arrival to Calendar", "Open Chrome"),
            installed = installed,
        )

        assertEquals(3, plan.steps.size)
        assertEquals("com.google.android.apps.maps", plan.steps[0].app)
        assertEquals("com.samsung.android.calendar", plan.steps[1].app)
        assertEquals("com.android.chrome", plan.steps[2].app)
        assertEquals(PlanState.PROPOSED, plan.state)
    }

    @Test
    fun `a line without a known app keeps an empty app`() {
        val plan = AppPlan.of("Think about it", listOf("Decide what to do"), installed)

        assertEquals("", plan.steps.single().app)
    }

    @Test
    fun `the state moves from proposed through a run`() {
        val plan = AppPlan.of("Go", listOf("Open Maps"), installed)

        assertEquals(PlanState.APPROVED, plan.approve().state)
        assertEquals(PlanState.RUNNING, plan.approve().start().state)
        assertEquals(PlanState.DONE, plan.approve().start().finish(failed = false).state)
        assertEquals(PlanState.FAILED, plan.approve().start().finish(failed = true).state)
        assertEquals(PlanState.PROPOSED, plan.state)
    }
}
