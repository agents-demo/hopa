package com.hopa.spaces

import com.hopa.contracts.model.ModelMessage
import com.hopa.contracts.model.ModelPort
import com.hopa.contracts.model.ModelRequest

/**
 * Turns a prompt into one sandboxed HTML document.
 *
 * The prompt is chosen by [SpaceKind]: a tool must not grow a score, a timer or
 * an upgrade loop, which is what the old single "game or tool" prompt produced.
 * A page that fails the gate is sent back once: models usually fix a named
 * problem rather than repeat it.
 */
class ModelSpaceGenerator(private val model: ModelPort) : SpaceGenerator {
    override suspend fun generate(prompt: String, intent: SpaceKind?, onStage: (SpaceStage) -> Unit): SpaceDraft {
        val system = systemFor(intent)
        onStage(SpaceStage.GENERATING)
        val first = extract(ask(prompt, system, null))
        var problem = SpaceValidator.problem(first, intent)
        val html = if (problem == null) {
            first
        } else {
            onStage(SpaceStage.REPAIRING)
            val second = extract(ask(prompt, system, repairPrompt(problem, first)))
            problem = SpaceValidator.problem(second, intent)
            if (problem != null) throw IllegalArgumentException(problem)
            second
        }
        onStage(SpaceStage.VALIDATING)
        val safe = SpaceValidator.sanitize(html)
        val title = SpaceTitle.fromHtml(safe) ?: SpaceTitle.fromPrompt(prompt)
        return SpaceDraft(title, safe)
    }

    private suspend fun ask(prompt: String, system: String, repair: String?): String {
        val messages = buildList {
            add(ModelMessage("system", system))
            add(ModelMessage("user", prompt.trim()))
            if (repair != null) add(ModelMessage("user", repair))
        }
        return model.complete(
            ModelRequest(messages = messages, maxTokens = MAX_TOKENS),
        ).text
    }

    private fun repairPrompt(problem: String, previous: String): String = buildString {
        appendLine("Your last page was rejected: $problem")
        appendLine("Here it is, for reference:")
        appendLine("```html")
        appendLine(previous.take(REPAIR_CONTEXT))
        appendLine("```")
        appendLine("Return one corrected, complete page. Same rules.")
        append("Start with <!doctype html> and end with </html>.")
    }

    private fun extract(text: String): String {
        val fenced = FENCE.find(text)?.groupValues?.get(1)?.trim()
        if (!fenced.isNullOrBlank()) return fenced
        val lower = text.lowercase()
        val starts = listOf(
            lower.indexOf("<!doctype"),
            lower.indexOf("<html"),
        ).filter { it >= 0 }
        if (starts.isEmpty()) return text.trim()
        val from = starts.min()
        val end = lower.lastIndexOf("</html>")
        return if (end > from) text.substring(from, end + 7).trim() else text.substring(from).trim()
    }

    private companion object {
        const val MAX_TOKENS = 32768
        const val REPAIR_CONTEXT = 12000
        val FENCE = Regex(
            "```(?:html)?\\s*(.*?)```",
            setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE),
        )

        /** Everything a game and a tool share. */
        val BASE = """
            You are HOPA's Space builder. Build one tiny, self-contained mobile
            page from the user's description.

            Rules that always apply:
            - Return ONLY one fenced html block. No prose before or after it.
            - One file: inline CSS and JavaScript. No external images, fonts,
              scripts, styles, iframes, objects, embeds or network calls.
            - Mobile-first: viewport meta, large touch targets, safe-area padding,
              readable contrast, no hover-only controls. One column that fits the
              phone width; no fixed width wider than 360px, no horizontal scroll.
            - Set a solid background-color on html/body before any gradient.
            - The main content must be visible immediately, rendered as static
              HTML before JavaScript. A script failure must not blank the page;
              every visible button needs a working handler.
            - Keep it under 200 KB and compact (15-30 KB). Plain DOM, no
              frameworks. Finish the document: a complete small page beats a
              polished fragment.
            - Never claim real money, bookings, prices or availability.
            - Never ask for personal data, passwords or payments.

            Include <meta name="theme-color" content="#rrggbb"> matching the
            page background, and make html/body fill the viewport.
            Start with <!doctype html> and end with </html>.
        """.trimIndent()

        val GAME_RULES = """
            This is a GAME.
            - Include a visible title and a one-line "How to play" sentence.
            - Show a Restart control, and a clear win, lose or reset state.
            - If it needs a start, show a large Start button and a Ready state;
              never a HUD-only empty screen. Label every number (score, timer,
              best).
            - Draw the board or play area as static HTML before JavaScript.
        """.trimIndent()

        val TOOL_RULES = """
            This is a TOOL, not a game.
            - No score, timer, combo, streak, level, upgrade, currency, win or
              lose. Do not invent a progress goal.
            - Start from what the person needs to do: enter something, see a
              list, get a result. One primary action per screen.
            - Typical shape: a short form (input + Add/Save) on top, the saved
              list or the calculated result below, and a plain "Reset" or
              "Clear" only if the data needs wiping.
            - Persist everything in localStorage and restore it on load, so the
              page opens with the saved state visible.
            - Never prefill names, prices, dates or numbers the user did not
              enter; empty state says what to add.
            - Title is the tool's name; under it one line "What it does".
        """.trimIndent()

        val AUTO_RULES = """
            Decide from the description whether this is a game or a tool.
            - If the person asks to play, compete, score or beat something, it is
              a GAME: show a title, a one-line "How to play", a visible board or
              play area, a Restart control, a win/lose state and labelled numbers
              (score, timer, best).
            - If the person asks to track, list, log, calculate, plan, split or
              remember something, it is a TOOL: no score, timer, combo, levels,
              upgrades or win condition; build the input -> list/result flow and
              persist it in localStorage.
            - If it is unclear, choose the tool: a boring useful page is better
              than a game the person did not ask for.
        """.trimIndent()

        fun systemFor(intent: SpaceKind?): String = buildString {
            appendLine(BASE)
            appendLine()
            when (intent) {
                SpaceKind.TOOL -> appendLine(TOOL_RULES)
                SpaceKind.GAME -> appendLine(GAME_RULES)
                null -> appendLine(AUTO_RULES)
            }
        }.trim()
    }
}
