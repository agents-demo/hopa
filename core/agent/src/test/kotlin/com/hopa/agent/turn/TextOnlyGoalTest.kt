package com.hopa.agent.turn

import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class TextOnlyGoalTest {
    @Test
    fun `plain talk is answered without the screen`() {
        assertTrue(TextOnlyGoal.matches("say OK"))
        assertTrue(TextOnlyGoal.matches("Say hello"))
        assertTrue(TextOnlyGoal.matches("Tell me a joke"))
        assertTrue(TextOnlyGoal.matches("What is 2 + 2?"))
        assertTrue(TextOnlyGoal.matches("Translate hello to Spanish"))
        assertTrue(TextOnlyGoal.matches("Write a haiku"))
        assertTrue(TextOnlyGoal.matches("Hello"))
        assertTrue(TextOnlyGoal.matches("thanks!"))
        assertTrue(TextOnlyGoal.matches("скажи ок"))
    }

    @Test
    fun `device work stays on the device path`() {
        assertFalse(TextOnlyGoal.matches("Open WhatsApp"))
        assertFalse(TextOnlyGoal.matches("Say hi to mom on WhatsApp"))
        assertFalse(TextOnlyGoal.matches("Set an alarm for 7"))
        assertFalse(TextOnlyGoal.matches("What is on my screen?"))
        assertFalse(TextOnlyGoal.matches("Send the last photo to Dana"))
        assertFalse(TextOnlyGoal.matches("yes"))
        assertFalse(TextOnlyGoal.matches(""))
    }
}
