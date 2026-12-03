package com.hopa.agent.prompt

import com.hopa.contracts.turn.PlanStep

/**
 * The approved multi-app plan as the model reads it.
 *
 * The router hint is step-scoped: while a plan app is in front, its step is the
 * current one; otherwise the first plan app this turn has not opened yet. That
 * keeps a three-app comparison on its own step instead of repeating the first
 * suggestion for the whole turn.
 */
object PlanBlock {
    fun current(steps: List<PlanStep>, foreground: String, launched: Set<String>, step: Int): PlanStep? {
        if (steps.isEmpty()) {
            return null
        }
        steps.firstOrNull { it.app.isNotBlank() && it.app.equals(foreground, ignoreCase = true) }
            ?.let { return it }
        val opened = launched.map { it.lowercase() }.toSet()
        steps.firstOrNull { it.app.isNotBlank() && it.app.lowercase() !in opened }
            ?.let { return it }
        return steps.getOrNull(step)
    }

    fun text(steps: List<PlanStep>, current: PlanStep?): String {
        if (steps.isEmpty()) {
            return ""
        }
        val currentIndex = steps.indexOf(current)
        return buildString {
            append("APP PLAN (approved):\n")
            steps.forEachIndexed { index, step ->
                append("${index + 1}) ${step.goal}")
                if (step.app.isNotBlank()) {
                    append(" [${step.app}]")
                }
                if (index == currentIndex) {
                    append("  <- current")
                }
                append('\n')
            }
            append("Follow this order. When the current step is done, start the next one; ")
            append("do not restart a step that already worked.")
        }
    }
}
