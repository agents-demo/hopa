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

    private val slash = Regex("""^(\d{1,2})[-/](\d{1,2})[-/](\d{2,4})$""")
    private val monthFirst = Regex("""^([A-Za-z]+)\.?\s+(\d{1,2})(?:st|nd|rd|th)?,?\s+(\d{4})$""")
    private val dayFirst = Regex("""^(\d{1,2})(?:st|nd|rd|th)?\s+([A-Za-z]+)\.?,?\s+(\d{4})$""")
    private val monthDay = Regex("""^([A-Za-z]+)\.?\s+(\d{1,2})(?:st|nd|rd|th)?$""")
    private val dayMonth = Regex("""^(\d{1,2})(?:st|nd|rd|th)?\s+([A-Za-z]+)\.?$""")
    private val iso = Regex("""^(\d{4})-(\d{2})-(\d{2})$""")
    private val weekdayAfterNext = Regex("""^the\s+([a-z]+)\s+after\s+next$""")
    private val weekdayQualified = Regex("""^(?:this|next)\s+([a-z]+)$""")
    private val weekdayBare = Regex("""^([a-z]+)$""")

    private fun monthIndex(name: String): Int? {
        val lowered = name.lowercase()
        if (lowered.length < 3) return null
        return MONTHS.indexOfFirst { it.lowercase().startsWith(lowered) }.takeIf { it >= 0 }?.plus(1)
    }

    private fun weekdayIndex(name: String): Int? {
        val lowered = name.lowercase()
        if (lowered.length < 3) return null
        return WEEKDAYS.indexOfFirst { it.lowercase().startsWith(lowered) }.takeIf { it >= 0 }?.plus(1)
    }

    private fun parseMonthDay(raw: String, year: Int): LocalDate? {
        monthDay.matchEntire(raw)?.let { m ->
            val month = monthIndex(m.groupValues[1]) ?: return null
            val day = m.groupValues[2].toIntOrNull() ?: return null
            return runCatching { LocalDate.of(year, month, day) }.getOrNull()
        }
        dayMonth.matchEntire(raw)?.let { m ->
            val day = m.groupValues[1].toIntOrNull() ?: return null
            val month = monthIndex(m.groupValues[2]) ?: return null
            return runCatching { LocalDate.of(year, month, day) }.getOrNull()
        }
        return null
    }

    private fun relativeWeekday(norm: String): Pair<Int, Int>? {
        weekdayAfterNext.matchEntire(norm)?.let { m ->
            weekdayIndex(m.groupValues[1])?.let { return it to 1 }
        }
        weekdayQualified.matchEntire(norm)?.let { m ->
            weekdayIndex(m.groupValues[1])?.let { return it to 0 }
        }
        weekdayBare.matchEntire(norm)?.let { m ->
            weekdayIndex(m.groupValues[1])?.let { return it to 0 }
        }
        return null
    }

    /**
     * A mission date into a [LocalDate], or null. Formats: M/D/Y or M-D-Y
     * (D/M/Y when the first number is not a month), "Month D, Y" / "Month D Y",
     * "D Month Y", ISO Y-M-D. Month names match the fixed English list by
     * prefix (3+ letters), the same locale-independent convention as
     * `parse_date` in `anchor/anchor_replay.py`.
     */
    fun parseMissionDate(value: String): LocalDate? {
        val raw = (value).trim()
        slash.matchEntire(raw)?.let { m ->
            var month = m.groupValues[1].toIntOrNull() ?: return null
            var day = m.groupValues[2].toIntOrNull() ?: return null
            var year = m.groupValues[3].toIntOrNull() ?: return null
            if (year < 100) year += 2000
            if (month !in 1..12 || day !in 1..31) {
                val swap = month
                month = day
                day = swap
            }
            return runCatching { LocalDate.of(year, month, day) }.getOrNull()
        }
        monthFirst.matchEntire(raw)?.let { m ->
            val month = monthIndex(m.groupValues[1]) ?: return null
            val day = m.groupValues[2].toIntOrNull() ?: return null
            val year = m.groupValues[3].toIntOrNull() ?: return null
            return runCatching { LocalDate.of(year, month, day) }.getOrNull()
        }
        dayFirst.matchEntire(raw)?.let { m ->
            val month = monthIndex(m.groupValues[2]) ?: return null
            val day = m.groupValues[1].toIntOrNull() ?: return null
            val year = m.groupValues[3].toIntOrNull() ?: return null
            return runCatching { LocalDate.of(year, month, day) }.getOrNull()
        }
        iso.matchEntire(raw)?.let { m ->
            return runCatching {
                LocalDate.of(
                    m.groupValues[1].toInt(),
                    m.groupValues[2].toInt(),
                    m.groupValues[3].toInt(),
                )
            }.getOrNull()
        }
        return null
    }

    /** True when [value] has a recognisable date or relative-date form. */
    fun isRecognizableMissionDate(value: String): Boolean {
        val raw = value.trim()
        val norm = raw.lowercase().replace(Regex("\\s+"), " ")
        if (norm in setOf("today", "yesterday", "tomorrow")) return true
        if (relativeWeekday(norm) != null) return true
        if (parseMissionDate(raw) != null) return true
        return parseMonthDay(raw, 2000) != null
    }

    /**
     * A mission date into a [LocalDate], resolving the relative words the
     * prompts use (today / yesterday / tomorrow / weekdays / "the X after
     * next") against [today], plus month-day dates without a year.
     */
    fun resolveMissionDate(value: String, today: LocalDate): LocalDate? {
        val raw = value.trim()
        val norm = raw.lowercase().replace(Regex("\\s+"), " ")
        when (norm) {
            "today" -> return today
            "yesterday" -> return today.minusDays(1)
            "tomorrow" -> return today.plusDays(1)
        }
        relativeWeekday(norm)?.let { (target, extraWeeks) ->
            var ahead = (target - today.dayOfWeek.value + 7) % 7
            if (ahead == 0) ahead = 7
            return today.plusDays((ahead + extraWeeks * 7).toLong())
        }
        parseMissionDate(raw)?.let { return it }
        return parseMonthDay(raw, today.year)
    }

    private fun renderLabel(template: String, date: LocalDate): String {
        val weekday = WEEKDAYS[date.dayOfWeek.value - 1]
        return template
            .replace("{weekday}", weekday)
            .replace("{wd}", weekday.take(3))
            .replace("{month}", MONTHS[date.monthValue - 1])
            .replace("{mon}", MONTHS[date.monthValue - 1].take(3))
            .replace("{yyyy}", date.year.toString())
            .replace("{yy}", "%02d".format(date.year % 100))
            .replace("{dd}", "%02d".format(date.dayOfMonth))
            .replace("{d}", date.dayOfMonth.toString())
    }

    /** The label the app displays for [date] when the device date is [today]. */
    fun uiDateLabel(date: LocalDate, today: LocalDate, spec: DateLabelsSpec): String {
        val daysBetween = java.time.temporal.ChronoUnit.DAYS.between(date, today)
        val template = when {
            daysBetween == 0L -> spec.today
            daysBetween == 1L -> spec.yesterday
            daysBetween == -1L && spec.tomorrow.isNotEmpty() -> spec.tomorrow
            daysBetween > 1L && daysBetween < spec.relativeDays -> spec.weekday
            daysBetween < 0L -> {
                val ahead = -daysBetween
                val inFutureWindow = spec.futureDays?.let { ahead < it } ?: true
                if (inFutureWindow) {
                    spec.weekday
                } else {
                    if (date.year == today.year) spec.sameYear else spec.otherYear
                }
            }
            date.year == today.year -> spec.sameYear
            else -> spec.otherYear
        }
        return renderLabel(template, date)
    }

    private fun headerLabels(date: LocalDate, today: LocalDate, spec: DateLabelsSpec): List<String> {
        val header = spec.header ?: DateHeaderSpec()
        val daysBetween = java.time.temporal.ChronoUnit.DAYS.between(date, today)
        val templates = when {
            daysBetween == 0L -> listOf(header.today)
            daysBetween == 1L -> listOf(header.yesterday)
            daysBetween == -1L -> listOf(header.tomorrow, header.weekday)
            daysBetween < 0L -> {
                val ahead = -daysBetween
                val inFutureWindow = spec.futureDays?.let { ahead < it } ?: (ahead < spec.relativeDays)
                if (inFutureWindow) {
                    listOf(header.weekday)
                } else {
                    listOf(if (date.year == today.year) header.sameYear else header.otherYear)
                }
            }
            daysBetween < spec.relativeDays -> listOf(header.weekday)
            else -> listOf(if (date.year == today.year) header.sameYear else header.otherYear)
        }
        return templates.map { renderLabel(it, date) }.distinct()
    }

    /**
     * Fill the relative-label variables an app configures in `date_labels`
     * from the parsed mission dates and the device date [today]. A date that
     * cannot be parsed, or an interval whose start is after its end, is a
     * problem: the caller hands the turn to the model instead of guessing.
     */
    fun applyDateLabels(spec: DateLabelsSpec, variables: MutableMap<String, String>, today: LocalDate): List<String> {
        val problems = ArrayList<String>()
        val parsed = HashMap<String, LocalDate>()
        for ((field, target) in spec.fields) {
            val raw = variables[field] ?: continue
            val date = resolveMissionDate(raw, today)
            if (date == null) {
                problems += "$field '$raw' is not a recognizable date"
                continue
            }
            parsed[field] = date
            variables[target] = uiDateLabel(date, today, spec)
        }
        for ((token, range) in spec.ranges) {
            val startRaw = variables[range.start]
            val endRaw = variables[range.end]
            if (startRaw == null || endRaw == null) continue
            val start = parsed[range.start] ?: resolveMissionDate(startRaw, today)
            val end = parsed[range.end] ?: resolveMissionDate(endRaw, today)
            if (start == null) {
                if (spec.fields[range.start] == null) problems += "${range.start} '$startRaw' is not a recognizable date"
                continue
            }
            if (end == null) {
                if (spec.fields[range.end] == null) problems += "${range.end} '$endRaw' is not a recognizable date"
                continue
            }
            val startDate: LocalDate = start
            val endDate: LocalDate = end
            parsed[range.start] = startDate
            parsed[range.end] = endDate
            if (startDate.isAfter(endDate)) {
                problems += "$token: start date $startRaw is after end date $endRaw"
                continue
            }
            val labels = LinkedHashSet<String>()
            var day = startDate
            while (!day.isAfter(endDate)) {
                labels += uiDateLabel(day, today, spec)
                day = day.plusDays(1)
            }
            if (labels.isEmpty()) problems += "$token: no date labels in range" else variables[token] = labels.joinToString("|")
        }
        for ((token, week) in spec.weeks) {
            val base = when (week.start.lowercase()) {
                "sunday" -> today.minusDays((today.dayOfWeek.value % 7).toLong())
                "monday" -> today.minusDays((today.dayOfWeek.value - 1).toLong())
                else -> {
                    problems += "$token: unsupported week start '${week.start}'"
                    continue
                }
            }
            val first = base.plusWeeks(week.offset.toLong())
            val labels = LinkedHashSet<String>()
            for (offset in 0L..6L) {
                val day = first.plusDays(offset)
                if (week.header) {
                    labels += headerLabels(day, today, spec)
                } else {
                    labels += uiDateLabel(day, today, spec)
                }
            }
            if (labels.isEmpty()) problems += "$token: no week labels" else variables[token] = labels.joinToString("|")
        }
        return problems
    }

    /**
     * Fill the date templating tokens for apps declaring app.json `dates`
     * (Agoda): for each field named in the spec the mission value is parsed
     * and the driver adds `<field>day`, `<field>month`, `<field>monthyear`
     * and `<field>short`, plus `nights` / `nightslabel` for the range.
     * Returns the problems; any problem means the dates are unusable and the
     * turn must be handed to the model. Same semantics as `mission_dates` in
     * `anchor/anchor_replay.py`.
     */
    fun missionDates(spec: DatesSpec, variables: MutableMap<String, String>, today: LocalDate): List<String> {
        val problems = ArrayList<String>()
        val parsed = HashMap<String, LocalDate>()
        for (name in spec.fields) {
            val raw = variables[name] ?: continue
            val date = parseMissionDate(raw)
            if (date == null) {
                problems += "$name '$raw' is not a recognizable date"
                continue
            }
            parsed[name] = date
            variables["${name}day"] = date.dayOfMonth.toString()
            variables["${name}month"] = MONTHS[date.monthValue - 1]
            variables["${name}monthyear"] = "${MONTHS[date.monthValue - 1]} ${date.year}"
            variables["${name}short"] = "${WEEKDAYS[date.dayOfWeek.value - 1].take(3)}, " +
                "${MONTHS[date.monthValue - 1].take(3)} ${date.dayOfMonth}"
        }
        val start = parsed["start"]
        val end = parsed["end"]
        if (start != null && end != null) {
            val nights = java.time.temporal.ChronoUnit.DAYS.between(start, end)
            if (nights < 1) {
                problems += "check-out (${variables["end"]}) must be after check-in (${variables["start"]})"
            } else {
                variables["nights"] = nights.toString()
                variables["nightslabel"] = "$nights night${if (nights == 1L) "" else "s"}"
            }
            if (start.isBefore(today)) {
                problems += "the check-in date ${variables["start"]} is in the past (device date $today)"
            }
        }
        return problems
    }
}
