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

    fun parse(
        text: String,
        now: LocalDateTime = LocalDateTime.now(),
        zone: ZoneId = ZoneId.systemDefault(),
    ): EventDraft? {
        val parts = text.split("|", limit = 2)
        if (parts.size != 2) {
            return null
        }
        val title = parts[0].trim()
        if (title.isEmpty()) {
            return null
        }
        val start = start(parts[1].trim(), now) ?: return null
        return EventDraft(
            title = title,
            startMillis = start.atZone(zone).toInstant().toEpochMilli(),
            endMillis = start.plusHours(1)
                .atZone(zone).toInstant().toEpochMilli(),
        )
    }

    private fun start(value: String, now: LocalDateTime): LocalDateTime? {
        val lower = value.lowercase()
        val day = when {
            lower.startsWith("tomorrow") -> now.toLocalDate().plusDays(1)
            lower.startsWith("today") -> now.toLocalDate()
            else -> return runCatching { LocalDateTime.parse(value) }.getOrNull()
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
