package com.hopa.stores

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

class TokenBudgetTest {
    @TempDir
    lateinit var folder: File

    private val day = 1_700_000_000_000L

    @Test
    fun `a fresh day allows a turn and counts its tokens`() {
        val budget = TokenBudget(perTurn = 100, perDay = 300)

        val gate = budget.gate(at = day)
        assertTrue(gate.allowed)
        assertEquals(0, gate.usage.today)

        val usage = budget.record(40, at = day)
        assertEquals(40, usage.today)
        assertEquals(100, usage.perTurn)
        assertEquals(300, usage.perDay)
        assertFalse(usage.warning)
    }

    @Test
    fun `the daily cap refuses the next turn`() {
        val budget = TokenBudget(perTurn = 100, perDay = 300)
        budget.record(300, at = day)

        val gate = budget.gate(at = day + 1)

        assertFalse(gate.allowed)
        assertTrue(gate.reason.contains("300"))
        assertEquals(300, gate.usage.today)
    }

    @Test
    fun `four fifths of the daily cap is a warning`() {
        val budget = TokenBudget(perTurn = 100, perDay = 300)
        budget.record(239, at = day)
        assertFalse(budget.usage(at = day).warning)

        budget.record(1, at = day)
        assertTrue(budget.usage(at = day).warning)
    }

    @Test
    fun `a new day starts from zero and the count survives a restart`() {
        val file = File(folder, "tokens.txt")
        TokenBudget(file, perTurn = 100, perDay = 300).record(120, at = day)

        val sameDay = TokenBudget(file, perTurn = 100, perDay = 300)
        assertEquals(120, sameDay.usage(at = day + 1_000).today)

        val nextDay = TokenBudget(file, perTurn = 100, perDay = 300)
        assertEquals(0, nextDay.usage(at = day + 86_400_000).today)
    }

    @Test
    fun `zero per day means no daily cap`() {
        val budget = TokenBudget(perTurn = 100, perDay = 0)
        budget.record(1_000_000, at = day)

        assertTrue(budget.gate(at = day).allowed)
    }

    @Test
    fun `clear forgets the saved count and removes the file`() {
        val file = File(folder, "tokens.txt")
        val budget = TokenBudget(file, perTurn = 100, perDay = 300)
        budget.record(200, at = day)

        budget.clear()

        assertEquals(0, budget.usage(at = day).today)
        assertFalse(file.exists())
    }
}
