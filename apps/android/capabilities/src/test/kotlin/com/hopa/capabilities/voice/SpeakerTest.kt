package com.hopa.capabilities.voice

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class SpeakerTest {

    @Test
    fun `the reply voice is English even on a Hebrew phone`() {
        assertEquals("en", Speaker.REPLY_LOCALE.language)
        assertEquals("US", Speaker.REPLY_LOCALE.country)
    }
}
