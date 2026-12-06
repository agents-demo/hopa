package com.hopa.app.overlay

/**
 * What an answer says aloud. Long answers are read in the app, not spoken:
 * TTS of a wall of text buries the one thing the person asked for, so a long
 * answer is replaced by a pointer to HOPA.
 */
object Speakable {
    fun of(answer: String): String? = when {
        answer.isBlank() -> null
        answer.length <= MAX_SPOKEN_LENGTH -> answer
        else -> "The answer is in HOPA."
    }

    private const val MAX_SPOKEN_LENGTH = 240
}
