package com.hopa.capabilities.accessibility.overlay

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class SpeechLanguagesTest {

    @Test
    fun `a Chinese phone listens in Chinese`() {
        assertEquals("zh-CN", SpeechLanguages.recognizerLanguage("zh"))
        assertEquals("zh-CN", SpeechLanguages.recognizerLanguage("ZH"))
        assertEquals("zh-CN", SpeechLanguages.recognizerLanguage("zh-Hant"))
    }

    @Test
    fun `every other phone listens in English`() {
        assertEquals("en-US", SpeechLanguages.recognizerLanguage("en"))
        assertEquals("en-US", SpeechLanguages.recognizerLanguage("he"))
        assertEquals("en-US", SpeechLanguages.recognizerLanguage("de"))
        assertEquals("en-US", SpeechLanguages.recognizerLanguage(null))
        assertEquals("en-US", SpeechLanguages.recognizerLanguage(""))
    }
}
