package com.hopa.spaces

/** A stable, playful tile glyph for the library, without a generated image. */
object SpaceGlyph {
    fun of(title: String, prompt: String): String {
        val text = "$title $prompt".lowercase()
        return when {
            text.contains("tic") && text.contains("tac") -> "⭕"
            text.contains("memory") || text.contains("emoji") -> "🧠"
            text.contains("mole") -> "🐹"
            text.contains("dice") || text.contains("unicorn") || text.contains("race") -> "🎲"
            text.contains("space") || text.contains("shooter") || text.contains("alien") -> "🚀"
            text.contains("quiz") || text.contains("trivia") -> "❓"
            text.contains("habit") || text.contains("tracker") -> "✅"
            text.contains("word") || text.contains("guess") -> "🔤"
            else -> "🎮"
        }
    }
}
