package com.hopa.capabilities.accessibility.overlay

import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class SpeechInputTest {

    @Test
    fun `no recognizer means no mic`() {
        assertFalse(SpeechInput.canUse(recognizerAvailable = false, permissionGranted = true))
    }

    @Test
    fun `no permission means no mic`() {
        assertFalse(SpeechInput.canUse(recognizerAvailable = true, permissionGranted = false))
    }

    @Test
    fun `recognizer and permission enable the mic`() {
        assertTrue(SpeechInput.canUse(recognizerAvailable = true, permissionGranted = true))
    }

    @Test
    fun `micEnabled delegates to canUse`() {
        assertTrue(SpeechInput.micEnabled(recognizerAvailable = true, permissionGranted = true))
        assertFalse(SpeechInput.micEnabled(recognizerAvailable = false, permissionGranted = true))
        assertFalse(SpeechInput.micEnabled(recognizerAvailable = true, permissionGranted = false))
    }
}
