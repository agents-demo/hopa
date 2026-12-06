package com.hopa.spaces

/** The prompts that get a tested local template instead of a model call. */
enum class SpaceTemplateKind(val title: String) {
    TIC_TAC_TOE("Tic-Tac-Toe"),
    MEMORY("Emoji Match"),
    TAP_A_MOLE("Mole Rush"),
    ;

    companion object {
        fun match(prompt: String): SpaceTemplateKind? {
            val text = prompt.lowercase()
            return when {
                (text.contains("tic") && text.contains("tac")) ||
                    text.contains("tictactoe") ||
                    text.contains("noughts") ||
                    text.contains("крестик") -> TIC_TAC_TOE

                text.contains("mole") ||
                    text.contains("whack") ||
                    text.contains("крот") -> TAP_A_MOLE

                text.contains("memory") ||
                    text.contains("matching pair") ||
                    text.contains("мемори") -> MEMORY

                else -> null
            }
        }
    }
}
