package com.hopa.stores

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

class ProviderCallBudgetTest {
    @TempDir
    lateinit var folder: File

    @Test
    fun `a turn cap refuses the next call`() {
        val budget = ProviderCallBudget(perTurn = 1, perDay = 10)
        budget.take("acme", "run-1", at = 1_000)

        assertThrows(IllegalStateException::class.java) {
            budget.take("acme", "run-1", at = 1_001)
        }
    }

    @Test
    fun `another turn does not spend the first turn's count`() {
        val budget = ProviderCallBudget(perTurn = 1, perDay = 10)
        budget.take("acme", "run-1", at = 1_000)
        budget.take("acme", "run-2", at = 1_001)

        assertEquals(2, budget.usage("acme", "run-2", at = 1_002).today)
    }

    @Test
    fun `a day cap is persisted and survives a new instance`() {
        val file = File(folder, "provider-calls.json")
        ProviderCallBudget(file, perTurn = 10, perDay = 1)
            .take("acme", "run-1", at = 1_000)

        val next = ProviderCallBudget(file, perTurn = 10, perDay = 1)

        assertThrows(IllegalStateException::class.java) {
            next.take("acme", "run-2", at = 2_000)
        }
    }

    @Test
    fun `a new day starts with an empty count`() {
        val file = File(folder, "provider-calls.json")
        ProviderCallBudget(file, perDay = 1).take("acme", "run-1", at = 1_000)

        val nextDay = ProviderCallBudget(file, perDay = 1)
        nextDay.take("acme", "run-2", at = 86_400_000 + 1)

        assertEquals(1, nextDay.usage("acme", at = 86_400_000 + 2).today)
    }

    @Test
    fun `clear forgets the day and removes the file`() {
        val file = File(folder, "provider-calls.json")
        val budget = ProviderCallBudget(file, perDay = 1)
        budget.take("acme", "run-1", at = 1_000)

        budget.clear()

        assertEquals(0, budget.usage("acme", at = 1_001).today)
        assertFalse(file.exists())
        budget.take("acme", "run-2", at = 1_002)
    }
}
