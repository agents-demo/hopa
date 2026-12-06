package com.hopa.spaces

import com.hopa.contracts.model.ModelMessage
import com.hopa.contracts.model.ModelPort
import com.hopa.contracts.model.ModelRequest

/**
 * Turns a prompt into one sandboxed HTML document.
 *
 * The model is asked for a fenced block; prose around it is tolerated, but the
 * result must pass [SpaceValidator] before HOPA stores or runs it. A page that
 * fails the gate is sent back once: models usually fix a named problem rather
 * than repeat it.
 */
class ModelSpaceGenerator(private val model: ModelPort) : SpaceGenerator {
    override suspend fun generate(prompt: String, onStage: (SpaceStage) -> Unit): SpaceDraft {
        onStage(SpaceStage.GENERATING)
        val first = extract(ask(prompt, null))
        var problem = SpaceValidator.problem(first)
        val html = if (problem == null) {
            first
        } else {
            onStage(SpaceStage.REPAIRING)
            val second = extract(ask(prompt, repairPrompt(problem, first)))
            problem = SpaceValidator.problem(second)
            if (problem != null) throw IllegalArgumentException(problem)
            second
        }
        onStage(SpaceStage.VALIDATING)
        val safe = SpaceValidator.sanitize(html)
        val title = SpaceTitle.fromHtml(safe) ?: SpaceTitle.fromPrompt(prompt)
        return SpaceDraft(title, safe)
    }

    private suspend fun ask(prompt: String, repair: String?): String {
        val messages = buildList {
            add(ModelMessage("system", SYSTEM))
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

        val SYSTEM = """
            You are HOPA's Space builder. Build one tiny, self-contained mobile
            web game or interactive tool from the user's description.

            Rules:
            - Return ONLY one fenced html block. No prose before or after it.
            - One file: inline CSS and JavaScript. No external images, fonts,
              scripts, styles, iframes, objects, embeds or network calls.
            - Mobile-first: viewport meta, large touch targets, safe-area padding,
              readable contrast, no hover-only controls. Use one column that fits
              the phone width; no sidebar and no fixed width wider than 360px.
              Every board or grid must fit without horizontal scrolling.
            - Set a solid background-color on html/body before any gradient, so the
              page stays readable if a gradient is not rendered.
            - Include a visible title, a Restart control, and a clear win/lose
              or reset state where it makes sense.
            - Put a one-line “How to play” sentence under the title.
            - The play area must be visible immediately. If the game needs a
              start, show a large Start button and a Ready state; never show a
              HUD-only empty screen. Label every number (score, timer, best).
            - Render the board/play area as static HTML before JavaScript. A
              script failure must not remove the board or instructions; every
              visible button must have a working handler.
            - Keep it under 200 KB, and keep the code compact: target 15–30 KB,
              avoid long CSS resets and repeated rules. Prefer plain DOM and
              canvas; no frameworks. Finish the document; a complete small game
              is better than a polished fragment.
            - Never claim real money, bookings, prices or availability.
            - Never ask for personal data, passwords or payments.

            Include <meta name="theme-color" content="#rrggbb"> matching the
            page background, and make html/body fill the viewport.
            Start with <!doctype html> and end with </html>.
        """.trimIndent()
    }
}
