package com.hopa.embed.overlay

import com.hopa.capabilities.accessibility.overlay.OverlayTexts

/**
 * What an answer says aloud. Long answers are read in the app, not spoken:
 * TTS of a wall of text buries the one thing the person asked for, so a long
 * answer is replaced by a pointer to the brand.
 */
object Speakable {
    fun of(answer: String, texts: OverlayTexts): String? = when {
        answer.isBlank() -> null
        answer.length <= MAX_SPOKEN_LENGTH -> answer
        else -> texts.speakablePointer
    }

    private const val MAX_SPOKEN_LENGTH = 240
}
