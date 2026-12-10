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
            text.contains("birthday") -> "🎂"
            text.contains("countdown") || text.contains("reminder") || text.contains("alarm") ->
                "⏰"
            text.contains("pomodoro") || text.contains("focus") -> "🍅"
            text.contains("bill") || text.contains("split") || text.contains("budget") ||
                text.contains("money") || text.contains("tip") -> "💸"
            text.contains("packing") || text.contains("checklist") || text.contains("to-do") ||
                text.contains("todo") || text.contains("shopping") -> "✅"
            text.contains("habit") || text.contains("tracker") || text.contains("streak") -> "📅"
            text.contains("calculator") || text.contains("convert") -> "🧮"
            text.contains("note") || text.contains("journal") || text.contains("diary") -> "📝"
            text.contains("picker") || text.contains("random") || text.contains("wheel") ||
                text.contains("choose") || text.contains("pick") || text.contains("choice") ->
                "🎯"
            text.contains("quiz") || text.contains("trivia") -> "❓"
            text.contains("word") || text.contains("guess") -> "🔤"
            else -> "🎮"
        }
    }
}
