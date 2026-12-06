package com.hopa.capabilities.accessibility.overlay

import android.speech.SpeechRecognizer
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

    @Test
    fun `on-device is used on API 31 and above when available`() {
        assertTrue(SpeechInput.useOnDevice(onDeviceAvailable = true, sdkInt = 31))
    }

    @Test
    fun `plain recognizer is used on API 31 and above without on-device`() {
        assertFalse(SpeechInput.useOnDevice(onDeviceAvailable = false, sdkInt = 31))
    }

    @Test
    fun `plain recognizer is used on API 30 even when the on-device flag is true`() {
        assertFalse(SpeechInput.useOnDevice(onDeviceAvailable = true, sdkInt = 30))
    }

    @Test
    fun `an on-device language miss retries the plain recognizer once`() {
        assertTrue(
            SpeechInput.shouldRetryPlain(
                error = SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED,
                activeOnDevice = true,
                alreadyRetried = false,
            ),
        )
        assertTrue(
            SpeechInput.shouldRetryPlain(
                error = SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE,
                activeOnDevice = true,
                alreadyRetried = false,
            ),
        )
    }

    @Test
    fun `the retry happens only once and only for the on-device recognizer`() {
        assertFalse(
            SpeechInput.shouldRetryPlain(
                error = SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED,
                activeOnDevice = true,
                alreadyRetried = true,
            ),
        )
        assertFalse(
            SpeechInput.shouldRetryPlain(
                error = SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED,
                activeOnDevice = false,
                alreadyRetried = false,
            ),
        )
    }

    @Test
    fun `other speech errors are not retried`() {
        assertFalse(
            SpeechInput.shouldRetryPlain(
                error = SpeechRecognizer.ERROR_NO_MATCH,
                activeOnDevice = true,
                alreadyRetried = false,
            ),
        )
        assertFalse(
            SpeechInput.shouldRetryPlain(
                error = SpeechRecognizer.ERROR_NETWORK,
                activeOnDevice = true,
                alreadyRetried = false,
            ),
        )
    }
}
