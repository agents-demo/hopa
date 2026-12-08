package com.hopa.decision.classifier

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class VoiceLaneRulesTest {
    private val rules = VoiceLaneRules(LanePhrases.default)

    @Test
    fun `a guide phrase is a guide`() {
        assertEquals(VoiceLane.GUIDE, rules.classify("Show me how to turn on Wi-Fi"))
        assertEquals(VoiceLane.GUIDE, rules.classify("How do I change the wallpaper?"))
        assertEquals(VoiceLane.GUIDE, rules.classify("教我怎么做"))
    }

    @Test
    fun `an act phrase is an act`() {
        assertEquals(VoiceLane.ACT, rules.classify("Open Chrome"))
        assertEquals(VoiceLane.ACT, rules.classify("send it to my mom"))
        assertEquals(VoiceLane.ACT, rules.classify("打开设置"))
    }

    @Test
    fun `guide markers win inside a longer act sentence`() {
        assertEquals(
            VoiceLane.GUIDE,
            rules.classify("open settings and show me how to turn on Wi-Fi"),
        )
    }

    @Test
    fun `politeness is stripped before matching`() {
        assertEquals(
            VoiceLane.GUIDE,
            rules.classify("can you please show me how to share a photo"),
        )
    }

    @Test
    fun `latin markers need word boundaries`() {
        assertNull(rules.classify("reopen the browser"))
        assertNull(rules.classify("showcase mode"))
    }

    @Test
    fun `a third language matches nothing`() {
        assertNull(rules.classify("תראה לי איך מכבים את הווייפיי"))
        assertNull(rules.classify("mach es groesser"))
    }

    @Test
    fun `blank text matches nothing`() {
        assertNull(rules.classify(""))
        assertNull(rules.classify("   "))
    }

    @Test
    fun `the English fallback still classifies`() {
        val fallback = VoiceLaneRules(LanePhrases.english())
        assertEquals(VoiceLane.GUIDE, fallback.classify("teach me"))
        assertEquals(VoiceLane.ACT, fallback.classify("open"))
    }
}
