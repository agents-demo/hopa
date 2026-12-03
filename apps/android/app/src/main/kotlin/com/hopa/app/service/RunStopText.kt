package com.hopa.app.service

/**
 * The notification's honest stop time, in words a person can act on. A short
 * budget keeps the familiar two-minute copy; a longer one says three minutes.
 */
object RunStopText {
    fun forBudget(watchdogMillis: Long): String =
        if (watchdogMillis > 150_000L) {
            "It stops on its own after three minutes."
        } else {
            "The run stops on its own after two minutes."
        }
}
