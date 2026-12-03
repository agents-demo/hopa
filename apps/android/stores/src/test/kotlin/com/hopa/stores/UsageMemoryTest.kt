package com.hopa.stores

import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class UsageMemoryTest {

    @Test
    fun `a repeated choice counts and a new app replaces it`() = runBlocking {
        val memory = InMemoryUsageMemory()
        memory.record("taxi", "com.ubercab", now = 1)
        memory.record("taxi", "com.ubercab", now = 2)
        assertEquals(2, memory.all().single().count)

        memory.record("taxi", "me.lyft.android", now = 3)
        val choice = memory.all().single()
        assertEquals("me.lyft.android", choice.packageName)
        assertEquals(1, choice.count)
    }

    @Test
    fun `tasks stay apart and can be cleared one by one`() = runBlocking {
        val memory = InMemoryUsageMemory()
        memory.record("taxi", "com.ubercab", now = 1)
        memory.record("food", "com.example.food", now = 2)

        assertEquals(setOf("taxi", "food"), memory.all().map { it.task }.toSet())

        memory.clear("taxi")
        assertEquals(listOf("food"), memory.all().map { it.task })

        memory.clearAll()
        assertTrue(memory.all().isEmpty())
    }

    @Test
    fun `the prompt block is empty without choices and factual with them`() = runBlocking {
        val memory = InMemoryUsageMemory()
        assertEquals("", memory.promptText())

        memory.record("taxi", "com.ubercab", now = 1)
        memory.record("taxi", "com.ubercab", now = 2)
        val text = memory.promptText()
        assertTrue(text.contains("taxi -> com.ubercab (2x)"))
        assertTrue(text.contains("Prefer those apps"))
    }
}
