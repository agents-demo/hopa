package com.hopa.capabilities.accessibility.overlay

import com.hopa.decision.classifier.LanePhrases
import com.hopa.decision.classifier.VoiceLane
import com.hopa.decision.classifier.VoiceLaneRules
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class VoiceLaneChooserTest {
    private val rules = VoiceLaneRules(LanePhrases.english())

    @Test
    fun `a matching phrase never asks the advisor`() = runBlocking {
        var asked = 0
        val chooser = VoiceLaneChooser(rules) { asked++; VoiceLane.GUIDE }
        assertEquals(VoiceLane.ACT, chooser.choose("open Chrome"))
        assertEquals(0, asked)
    }

    @Test
    fun `an unmatched phrase asks the advisor`() = runBlocking {
        val chooser = VoiceLaneChooser(rules) { VoiceLane.GUIDE }
        assertEquals(VoiceLane.GUIDE, chooser.choose("make it bigger"))
    }

    @Test
    fun `no advisor falls to act`() = runBlocking {
        val chooser = VoiceLaneChooser(rules, advisor = null)
        assertEquals(VoiceLane.ACT, chooser.choose("make it bigger"))
    }

    @Test
    fun `an advisor that answers nothing falls to act`() = runBlocking {
        val chooser = VoiceLaneChooser(rules) { null }
        assertEquals(VoiceLane.ACT, chooser.choose("make it bigger"))
    }

    @Test
    fun `an advisor that throws falls to act`() = runBlocking {
        val chooser = VoiceLaneChooser(rules) { error("no network") }
        assertEquals(VoiceLane.ACT, chooser.choose("make it bigger"))
    }

    @Test
    fun `an advisor cancellation is not swallowed`() {
        val chooser = VoiceLaneChooser(rules) { throw kotlinx.coroutines.CancellationException("stop") }
        org.junit.jupiter.api.Assertions.assertThrows(kotlinx.coroutines.CancellationException::class.java) {
            runBlocking { chooser.choose("make it bigger") }
        }
    }

    @Test
    fun `a third language falls to act`() = runBlocking {
        val chooser = VoiceLaneChooser(rules) { null }
        assertEquals(VoiceLane.ACT, chooser.choose("תראה לי איך"))
    }
}
