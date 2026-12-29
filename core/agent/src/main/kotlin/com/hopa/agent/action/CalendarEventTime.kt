package com.hopa.agent.action

import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

/**
 * The start time of a calendar event, parsed from the person's goal. The model
 * no longer has to copy minutes: "tomorrow at 10" is 10:00 even when the turn
 * happens at 10:28.
 */
object CalendarEventTime {
    private val ISO = Regex("""\b(\d{4}-\d{2}-\d{2})[T\s](\d{1,2}):(\d{2})\b""")
    private val DAY_TIME = Regex(
        """\b(tomorrow|today)(?:\s+at)?\s+(\d{1,2})(?::(\d{2}))?\s*(am|pm)?\b""",
        RegexOption.IGNORE_CASE,
    )
    private val BARE_TIME = Regex(
        """\b(?:at|for|@)\s+(\d{1,2}):(\d{2})\s*(am|pm)?\b""",
        RegexOption.IGNORE_CASE,
    )

    fun parse(goal: String, now: LocalDateTime = LocalDateTime.now(), zone: ZoneId = ZoneId.systemDefault()): Long? =
        start(goal, now)?.atZone(zone)?.toInstant()?.toEpochMilli()

    private fun start(goal: String, now: LocalDateTime): LocalDateTime? {
        ISO.find(goal)?.let { match ->
            val date = runCatching { LocalDate.parse(match.groupValues[1]) }.getOrNull()
                ?: return null
            val hour = match.groupValues[2].toIntOrNull() ?: return null
            val minute = match.groupValues[3].toIntOrNull() ?: return null
            return at(date, hour, minute)
        }
        val match = DAY_TIME.find(goal)
        if (match != null) {
            val day = if (match.groupValues[1].equals("tomorrow", true)) {
                now.toLocalDate().plusDays(1)
            } else {
                now.toLocalDate()
            }
            val hour = withMeridiem(
                match.groupValues[2].toIntOrNull() ?: return null,
                match.groupValues[4],
            )
            val minute = match.groupValues[3].toIntOrNull() ?: 0
            return at(day, hour, minute)
        }
        val bare = BARE_TIME.find(goal) ?: return null
        val hour = withMeridiem(
            bare.groupValues[1].toIntOrNull() ?: return null,
            bare.groupValues[3],
        )
        val minute = bare.groupValues[2].toIntOrNull() ?: return null
        return at(now.toLocalDate(), hour, minute)
    }

    private fun withMeridiem(hour: Int, meridiem: String): Int = when {
        meridiem.equals("pm", true) && hour in 1..11 -> hour + 12
        meridiem.equals("am", true) && hour == 12 -> 0
        else -> hour
    }

    private fun at(day: LocalDate, hour: Int, minute: Int): LocalDateTime? {
        if (hour !in 0..23 || minute !in 0..59) {
            return null
        }
        return day.atTime(hour, minute)
    }
}
