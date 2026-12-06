package com.hopa.spaces

/** A readable title for the library, derived from the prompt. */
object SpaceTitle {
    private const val MAX = 48

    fun fromPrompt(prompt: String): String {
        val clean = prompt.trim().replace(Regex("\\s+"), " ")
        if (clean.isBlank()) return "Untitled Space"
        return if (clean.length <= MAX) clean else clean.take(MAX).trimEnd() + "…"
    }
}
