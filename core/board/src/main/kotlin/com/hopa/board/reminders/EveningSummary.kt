package com.hopa.board.reminders

import com.hopa.board.time.BoardClock

/** The evening summary: the next 20:00 local at or after an instant (Homemind's `nextSummaryAt`). */
object EveningSummary {
    fun nextAt(millis: Long, zone: String): Long {
        val local = BoardClock.localParts(millis, zone)
        val date = if (local.time < ReminderTiming.SUMMARY_TIME) local.date else BoardClock.addDays(local.date, 1)
        return BoardClock.zonedToUtc(date, ReminderTiming.SUMMARY_TIME, zone)
    }
}
