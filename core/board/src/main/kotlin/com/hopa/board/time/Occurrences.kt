package com.hopa.board.time

import com.hopa.board.model.Item
import com.hopa.board.model.ItemStatus

/**
 * The occurrences of an item, as Homemind's `occurrences` (`core.ts`). A one-off item gives itself
 * when it starts in range. A weekly item repeats at the same local time in the group's zone, so it
 * stays at 16:30 across a daylight-saving change, and skips its cancelled dates.
 */
object Occurrences {
    /** Safety bound on how many days one expansion walks. */
    private const val MAX_EXPAND_DAYS = 400

    /** The occurrences of [item] that start in `[fromMs, toMs)`. */
    fun of(item: Item, fromMs: Long, toMs: Long, zone: String): List<Occurrence> {
        val start = item.start ?: return emptyList()
        if (item.status == ItemStatus.CANCELLED) return emptyList()
        val startMs = BoardClock.millis(start)
        val duration = item.end?.let { BoardClock.millis(it) - startMs }
        fun make(date: String, ms: Long) = Occurrence(
            itemId = item.id,
            date = date,
            start = BoardClock.iso(ms),
            end = duration?.let { BoardClock.iso(ms + it) },
        )
        val recurrence = item.recurrence
            ?: return if (startMs in fromMs until toMs) {
                listOf(make(BoardClock.localParts(startMs, zone).date, startMs))
            } else {
                emptyList()
            }

        val first = BoardClock.localParts(startMs, zone)
        val exceptions = recurrence.exceptions.orEmpty().toSet()
        val fromDate = BoardClock.localParts(fromMs, zone).date
        val lastDate = BoardClock.localParts(toMs, zone).date
        var date = maxOf(first.date, fromDate)
        val out = mutableListOf<Occurrence>()
        var walked = 0
        while (walked < MAX_EXPAND_DAYS && date <= lastDate) {
            val repeats = recurrence.until.let { it == null || date <= it } &&
                BoardClock.weekday(date) in recurrence.byWeekday
            if (repeats && date !in exceptions) {
                val ms = BoardClock.zonedToUtc(date, first.time, zone)
                if (ms in fromMs until toMs) out += make(date, ms)
            }
            date = BoardClock.addDays(date, 1)
            walked += 1
        }
        return out
    }
}
