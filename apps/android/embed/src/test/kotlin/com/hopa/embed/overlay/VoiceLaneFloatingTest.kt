package com.hopa.embed.overlay

import com.hopa.decision.classifier.LanePhrases
import com.hopa.decision.classifier.VoiceLane
import com.hopa.decision.classifier.VoiceLaneRules
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

/** FR-612: the 30 quickstart sentences route with rules alone. */
class VoiceLaneFloatingTest {
    private val rules = VoiceLaneRules(LanePhrases.default)

    @Test
    fun `the thirty quickstart sentences route as listed`() {
        val expected = listOf(
            "How do I turn on dark mode" to VoiceLane.GUIDE,
            "Show me how to change the ringtone" to VoiceLane.GUIDE,
            "How to add a Wi-Fi network" to VoiceLane.GUIDE,
            "Teach me to set an alarm" to VoiceLane.GUIDE,
            "Walk me through backing up photos" to VoiceLane.GUIDE,
            "Guide me to the battery settings" to VoiceLane.GUIDE,
            "Explain how to share my location" to VoiceLane.GUIDE,
            "Where do I change the font size" to VoiceLane.GUIDE,
            "Help me understand app permissions" to VoiceLane.GUIDE,
            "How do I block a number" to VoiceLane.GUIDE,
            "Show me how to turn on hotspot" to VoiceLane.GUIDE,
            "How to clear the cache" to VoiceLane.GUIDE,
            "Walk me through pairing headphones" to VoiceLane.GUIDE,
            "Where do I find downloads" to VoiceLane.GUIDE,
            "How do I mute group chats" to VoiceLane.GUIDE,
            "Open the camera" to VoiceLane.ACT,
            "Launch the calculator" to VoiceLane.ACT,
            "Send Dana I'm running late" to VoiceLane.ACT,
            "Find the nearest pharmacy" to VoiceLane.ACT,
            "Call mom" to VoiceLane.ACT,
            "Play my workout playlist" to VoiceLane.ACT,
            "Book a table for two tonight" to VoiceLane.ACT,
            "Install the weather app" to VoiceLane.ACT,
            "Activate do not disturb" to VoiceLane.ACT,
            "Open Wi-Fi settings" to VoiceLane.ACT,
            "Send the last photo to Dana" to VoiceLane.ACT,
            "Find my parking reminder" to VoiceLane.ACT,
            "Play the news podcast" to VoiceLane.ACT,
            "Open the clock app" to VoiceLane.ACT,
            "Launch maps" to VoiceLane.ACT,
        )

        assertEquals(30, expected.size)
        for ((sentence, lane) in expected) {
            assertEquals(lane, rules.classify(sentence), sentence)
        }
    }

    @Test
    fun `the five model-fallback sentences have no phrase match`() {
        val fallback = listOf(
            "Dark mode please",
            "Make the screen dimmer at night",
            "I can't hear my alarm",
            "My battery dies fast",
            "Text is too small",
        )
        for (sentence in fallback) {
            assertNull(rules.classify(sentence), sentence)
        }
    }
}
