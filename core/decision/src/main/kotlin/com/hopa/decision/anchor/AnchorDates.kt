package com.hopa.decision.anchor

import java.time.LocalDate

/**
 * The calendar UI strings the graph templates reference, derived from the
 * device date ([now]). Same semantics as `date_context` in
 * `anchor/anchor_replay.py`: pure and locale-independent (weekday and month
 * names come from fixed English lists, never from a locale formatter, so the
 * host's locale cannot drift the selectors). The week starts on Sunday (the
 * calendar's grid).
 */
object AnchorDates {
    private val WEEKDAYS = listOf(
        "Monday",
        "Tuesday",
        "Wednesday",
        "Thursday",
        "Friday",
        "Saturday",
        "Sunday",
    )
    private val MONTHS = listOf(
        "January",
        "February",
        "March",
        "April",
        "May",
        "June",
        "July",
        "August",
        "September",
        "October",
        "November",
        "December",
    )

    fun context(now: LocalDate): Map<String, String> {
        fun cell(day: LocalDate): String =
            "${WEEKDAYS[day.dayOfWeek.value - 1]} ${"%02d".format(day.dayOfMonth)} ${MONTHS[day.monthValue - 1]}"

        // day-view / week-view header desc: "Sunday 29 November 2026,"
        fun header(day: LocalDate): String = "${cell(day)} ${day.year},"

        val today = now
        val tomorrow = today.plusDays(1)
        val dayAfter = today.plusDays(2)
        val weekStart = today.minusDays((today.dayOfWeek.value % 7).toLong())
        val weekEnd = weekStart.plusDays(6)
        val nextWeekStart = weekStart.plusDays(7)
        val nextWeekEnd = weekStart.plusDays(13)
        val firstOfMonth = today.withDayOfMonth(1)
        val nextFirst = firstOfMonth.withDayOfMonth(28).plusDays(4).withDayOfMonth(1)
        return mapOf(
            "current_month" to MONTHS[today.monthValue - 1],
            "next_month" to MONTHS[nextFirst.monthValue - 1],
            "prev_month" to MONTHS[firstOfMonth.minusDays(1).monthValue - 1],
            "year" to today.year.toString(),
            "next_month_header" to "${MONTHS[nextFirst.monthValue - 1]} ${nextFirst.year}",
            "first_cell_day" to cell(firstOfMonth),
            "next_first_cell_day" to cell(nextFirst),
            "today" to cell(today),
            "today_prefix" to header(today),
            "tomorrow_prefix" to header(tomorrow),
            "day_after_prefix" to header(dayAfter),
            "week_start_prefix" to header(weekStart),
            "week_end_prefix" to header(weekEnd),
            "next_week_start_prefix" to header(nextWeekStart),
            "next_week_end_prefix" to header(nextWeekEnd),
        )
    }

    /**
     * The text the calendar's date field accepts for the prompt's date:
     * zero-padded MM/DD/YYYY (the device is en-US). The order is the one the
     * prompt says: `2/7/2027` is February 7. Returns null for a date that does
     * not exist, so the anchors never type a guess.
     */
    fun dateInput(raw: String): String? {
        val parts = raw.trim().split(Regex("[/-]"))
        if (parts.size != 3) return null
        val month = parts[0].toIntOrNull() ?: return null
        val day = parts[1].toIntOrNull() ?: return null
        val year = parts[2].toIntOrNull() ?: return null
        val fullYear = if (year < 100) 2000 + year else year
        val date = runCatching { LocalDate.of(fullYear, month, day) }.getOrNull() ?: return null
        return "%02d/%02d/%04d".format(date.monthValue, date.dayOfMonth, date.year)
    }
}
