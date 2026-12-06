package com.hopa.app.overlay

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class SpeakableTest {
    @Test
    fun `a short answer is spoken as-is`() {
        assertEquals("Done.", Speakable.of("Done."))
    }

    @Test
    fun `an answer of exactly 240 chars is spoken as-is`() {
        val answer = "a".repeat(240)
        assertEquals(answer, Speakable.of(answer))
    }

    @Test
    fun `an answer over 240 chars is replaced with the pointer`() {
        assertEquals("The answer is in HOPA.", Speakable.of("a".repeat(241)))
    }

    @Test
    fun `a blank answer is not spoken`() {
        assertEquals(null, Speakable.of(""))
        assertEquals(null, Speakable.of("   "))
    }
}
