package com.hopa.spaces

import kotlinx.serialization.Serializable

/**
 * A rough split for the library filter. The templates are always games, a
 * game-ish prompt wins next, and a page with score/timer/restart signals is
 * treated as a game too. Everything else is a tool. It is a heuristic, so the
 * sheet lets a person move a Space by hand ([SpaceSummary.kindManual]).
 */
@Serializable
enum class SpaceKind {
    GAME,
    TOOL,
    ;

    companion object {
        fun of(title: String, prompt: String, html: String = ""): SpaceKind {
            if (SpaceTemplateKind.match(prompt) != null) return GAME
            val text = "$title $prompt".lowercase()
            if (GAME_WORDS.any { text.contains(it) }) return GAME
            return fromPage(html)
        }

        /** Looks at the generated page when the words say nothing. */
        fun fromPage(html: String): SpaceKind {
            if (html.isBlank()) return TOOL
            val page = html.lowercase()
            val game = GAME_PAGE_SIGNALS.count { page.contains(it) }
            val tool = TOOL_PAGE_SIGNALS.count { page.contains(it) }
            return if (game >= 3 && game > tool) GAME else TOOL
        }

        private val GAME_WORDS = listOf(
            "game", "play", "score", "level", "race", "puzzle", "quiz", "trivia",
            "tap", "mole", "dice", "memory", "guess", "shoot", "jump", "snake",
            "tetris", "win", "board", "cards", "arcade", "match", "quest", "runner",
        )

        private val GAME_PAGE_SIGNALS = listOf(
            ">score<", ">time<", ">level<", ">combo<", ">best<", ">crates<",
            "restart", "high score", "you win", "game over", "start harvest",
            ">moves<",
        )

        private val TOOL_PAGE_SIGNALS = listOf(
            "<input", "<textarea", "<select", "checkbox", "<form",
            "add item", "to-do", "todo", "checklist", "save note",
        )
    }
}
