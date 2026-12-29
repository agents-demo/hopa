package com.hopa.agent.action

import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * Parse `title|when`, where when is an ISO local date-time or `tomorrow 10:00`
 * / `today 15:30`. The model does not need to know epoch milliseconds; the
 * client converts a human time once, and the person still saves the event.
 */
object EventText {
    private val TIME = DateTimeFormatter.ofPattern("H:mm")
    private val DURATION = Regex(
        """^(?:(?<hours>\d+)\s*h(?:ours?)?)?\s*(?:(?<minutes>\d+)\s*m(?:in(?:ute)?s?)?)?$""",
        RegexOption.IGNORE_CASE,
    )

    fun parse(
        text: String,
        now: LocalDateTime = LocalDateTime.now(),
        zone: ZoneId = ZoneId.systemDefault(),
    ): EventDraft? {
        val parts = text.split("|")
        if (parts.size < 2) {
            return null
        }
        val title = parts[0].trim()
        if (title.isEmpty()) {
            return null
        }
        val start = start(parts[1].trim(), now) ?: return null
        val rest = parts.drop(2).map { it.trim() }
        var durationMinutes = 60L
        var description = ""
        if (rest.isNotEmpty()) {
            val first = rest.first()
            val parsedDuration = duration(first)
            if (parsedDuration != null) {
                durationMinutes = parsedDuration
                description = rest.drop(1).joinToString("|").trim()
            } else {
                description = rest.joinToString("|").trim()
            }
        }
        return EventDraft(
            title = title,
            startMillis = start.atZone(zone).toInstant().toEpochMilli(),
            endMillis = start.plusMinutes(durationMinutes)
                .atZone(zone).toInstant().toEpochMilli(),
            description = description,
        )
    }

    private fun duration(value: String): Long? {
        if (value.isEmpty()) return null
        val match = DURATION.matchEntire(value) ?: return null
        val hours = match.groups["hours"]?.value?.toLongOrNull() ?: 0L
        val minutes = match.groups["minutes"]?.value?.toLongOrNull() ?: 0L
        if (hours == 0L && minutes == 0L) return null
        return hours * 60L + minutes
    }

    private fun start(value: String, now: LocalDateTime): LocalDateTime? {
        val lower = value.lowercase()
        val normalized = if (value.length >= 16 && value[10] == ' ') {
            value.substring(0, 10) + "T" + value.substring(11)
        } else {
            value
        }
        if (!lower.startsWith("tomorrow") && !lower.startsWith("today")) {
            runCatching { LocalDateTime.parse(normalized) }.getOrNull()?.let { return it }
            val time = runCatching {
                LocalTime.parse(value.trim().removePrefix("at").trim(), TIME)
            }.getOrNull() ?: return null
            return now.toLocalDate().atTime(time)
        }
        val day = if (lower.startsWith("tomorrow")) {
            now.toLocalDate().plusDays(1)
        } else {
            now.toLocalDate()
        }
        val clock = lower
            .removePrefix("tomorrow")
            .removePrefix("today")
            .trim()
            .removePrefix("at")
            .trim()
        val time = runCatching { LocalTime.parse(clock, TIME) }.getOrNull() ?: return null
        return day.atTime(time)
    }
}
