package com.hopa.agent.action

/** A duration the clock app understands, parsed from "20m Tea" or "90s". */
object TimerText {

    data class Timer(val seconds: Int, val label: String)

    private val PATTERN = Regex(
        """^\s*(\d{1,4})\s*(s|sec|m|min|h|hr)\b\s*(.*)$""",
        RegexOption.IGNORE_CASE,
    )

    fun parse(text: String): Timer? {
        val match = PATTERN.find(text) ?: return null
        val value = match.groupValues[1].toIntOrNull() ?: return null
        val seconds = when (match.groupValues[2].lowercase().first()) {
            's' -> value
            'm' -> value * 60
            else -> value * 3600
        }
        if (seconds <= 0) return null
        return Timer(seconds, match.groupValues[3].trim().take(40))
    }
}
