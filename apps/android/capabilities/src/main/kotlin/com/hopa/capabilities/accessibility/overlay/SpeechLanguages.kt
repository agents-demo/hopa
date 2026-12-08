package com.hopa.capabilities.accessibility.overlay

/**
 * The mic never follows the phone blindly: Chinese phones listen in Chinese,
 * every other phone listens in English. Simplified markers live in the lane
 * phrase book, so every Chinese variant is mapped to zh-CN rather than its own
 * script.
 */
object SpeechLanguages {
    fun recognizerLanguage(language: String?): String =
        if (language?.lowercase()?.startsWith("zh") == true) "zh-CN" else "en-US"
}
