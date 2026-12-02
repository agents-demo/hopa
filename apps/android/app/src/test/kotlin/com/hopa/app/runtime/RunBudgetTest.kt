package com.hopa.app.runtime

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class RunBudgetTest {
    @Test
    fun `the overlay budget overrides the default timeout`() {
        assertEquals(
            170_000L,
            RunBudget.timeoutMillis(typed = false, chained = false, budgetMillis = 170_000L),
        )
    }

    @Test
    fun `a typed chat turn keeps its default budget`() {
        assertEquals(
            180_000L,
            RunBudget.timeoutMillis(typed = true, chained = false, budgetMillis = null),
        )
    }

    @Test
    fun `a single-app chat turn keeps its default budget`() {
        assertEquals(
            120_000L,
            RunBudget.timeoutMillis(typed = false, chained = false, budgetMillis = null),
        )
    }
}
