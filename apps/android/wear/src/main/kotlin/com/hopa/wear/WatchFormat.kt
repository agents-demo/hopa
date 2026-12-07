package com.hopa.wear

/** Formatting that the screen and the tests share. */
object WatchFormat {
    /** `0:42` for a run that started at [since]; `0:00` when there is no stamp. */
    fun elapsed(since: Long, now: Long): String {
        if (since <= 0L) return "0:00"
        val seconds = ((now - since).coerceAtLeast(0L) / 1000L).toInt()
        return "%d:%02d".format(seconds / 60, seconds % 60)
    }
}
