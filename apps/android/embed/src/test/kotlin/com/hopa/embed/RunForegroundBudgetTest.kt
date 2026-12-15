package com.hopa.embed

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class RunForegroundBudgetTest {
    @Test
    fun `the foreground budget starts once and later starts do not extend it`() {
        val budget = RunForegroundBudget(limitMillis = 180_000L)

        assertTrue(budget.begin(1_000L))
        assertEquals(180_000L, budget.remainingMillis(1_000L))
        assertFalse(budget.begin(60_000L))
        assertEquals(120_000L, budget.remainingMillis(61_000L))
        assertFalse(budget.expired(180_999L))
        assertTrue(budget.expired(181_000L))
    }

    @Test
    fun `a fresh service instance gets a fresh foreground budget`() {
        val first = RunForegroundBudget(limitMillis = 180_000L)
        val second = RunForegroundBudget(limitMillis = 180_000L)

        assertTrue(first.begin(0L))
        assertFalse(first.begin(1_000L))
        assertTrue(second.begin(2_000L))
        assertEquals(178_000L, second.remainingMillis(4_000L))
    }
}
