package com.hopa.spaces

/**
 * Prompt patterns that get a tested local page instead of a model call. Each
 * template knows whether it is a game or a tool, so a "Tool" request never
 * lands on a game board.
 */
enum class SpaceTemplateKind(val title: String, val kind: SpaceKind) {
    TIC_TAC_TOE("Tic-Tac-Toe", SpaceKind.GAME),
    MEMORY("Emoji Match", SpaceKind.GAME),
    TAP_A_MOLE("Mole Rush", SpaceKind.GAME),
    SPLIT_BILL("Bill Splitter", SpaceKind.TOOL),
    CHECKLIST("Quick List", SpaceKind.TOOL),
    POMODORO("Pomodoro", SpaceKind.TOOL),
    UNIT_PRICE("Price per Unit", SpaceKind.TOOL),
    HABIT("Habit Tracker", SpaceKind.TOOL),
    ;

    fun render(): String = when (this) {
        TIC_TAC_TOE -> TicTacToeTemplate.render()
        MEMORY -> MemoryTemplate.render()
        TAP_A_MOLE -> TapAMoleTemplate.render()
        SPLIT_BILL -> SplitBillTemplate.render()
        CHECKLIST -> ChecklistTemplate.render()
        POMODORO -> PomodoroTemplate.render()
        UNIT_PRICE -> UnitPriceTemplate.render()
        HABIT -> HabitTrackerTemplate.render()
    }

    companion object {
        /**
         * [intent] narrows the search: a game request never gets a tracker and
         * a tool request never gets a board.
         */
        fun match(prompt: String, intent: SpaceKind? = null): SpaceTemplateKind? {
            val template = detect(prompt) ?: return null
            return if (intent == null || intent == template.kind) template else null
        }

        private fun detect(prompt: String): SpaceTemplateKind? {
            val text = prompt.lowercase()
            return when {
                text.contains("split") &&
                    (
                        text.contains("bill") || text.contains("check") ||
                            text.contains("restaurant") || text.contains("friends")
                        ) -> SPLIT_BILL

                text.contains("bill splitter") || text.contains("who owes") -> SPLIT_BILL
                text.contains("разделить счёт") || text.contains("разделить счет") -> SPLIT_BILL

                text.contains("checklist") || text.contains("shopping list") ||
                    text.contains("to-do") || text.contains("todo") ||
                    text.contains("packing") || text.contains("grocer") -> CHECKLIST

                text.contains("pomodoro") || text.contains("focus timer") ||
                    text.contains("25 minute") || text.contains("помидор") -> POMODORO

                text.contains("price per unit") || text.contains("unit price") ||
                    text.contains("cheaper") || text.contains("price compare") ||
                    text.contains("цена за") -> UNIT_PRICE

                text.contains("habit") || text.contains("привычк") -> HABIT

                (text.contains("tic") && text.contains("tac")) ||
                    text.contains("tictactoe") ||
                    text.contains("noughts") ||
                    text.contains("крестик") -> TIC_TAC_TOE

                text.contains("mole") || text.contains("whack") ||
                    text.contains("крот") -> TAP_A_MOLE

                text.contains("memory") || text.contains("matching pair") ||
                    text.contains("мемори") -> MEMORY

                else -> null
            }
        }
    }
}
