package com.hopa.app.service

/**
 * The last heart rate the watch sent after a question. Kept in memory: it is
 * context for one turn, not a health record.
 */
object WatchVitals {
    private const val FRESH_MS = 10 * 60_000L

    @Volatile
    private var bpm = 0

    @Volatile
    private var at = 0L

    fun beat(bpm: Int) {
        if (bpm !in 30..220) return
        this.bpm = bpm
        at = System.currentTimeMillis()
    }

    /** Forget the reading; tests need a clean slate between cases. */
    fun clear() {
        bpm = 0
        at = 0L
    }

    /** One line for the prompt, or empty when there is no fresh reading. */
    fun promptText(now: Long = System.currentTimeMillis()): String {
        val value = bpm
        if (value !in 30..220) return ""
        val age = now - at
        if (age > FRESH_MS || age < 0L) return ""
        val whenText = if (age < 60_000L) "right now" else "about ${age / 60_000L} min ago"
        return "The person's heart rate $whenText: $value bpm."
    }

    /**
     * True while the watch is reporting a workout-level rate. The window is
     * short: a stale reading must not silence the phone for an hour.
     */
    fun training(now: Long = System.currentTimeMillis()): Boolean {
        val age = now - at
        return bpm >= TRAINING_BPM && age in 0..TRAINING_FRESH_MS
    }

    private const val TRAINING_BPM = 120
    private const val TRAINING_FRESH_MS = 3 * 60_000L
}
