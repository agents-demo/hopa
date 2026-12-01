package com.hopa.app.service

import java.util.concurrent.atomic.AtomicBoolean

/**
 * The gap between `startForegroundService` and the service's `startForeground`.
 *
 * Android kills the process when a foreground service is torn down before it
 * calls `startForeground`. A run can end that fast: a delivery with no screen
 * is refused in milliseconds, and the runner's stop then lands before the
 * service was ever created. While a start is outstanding the stop is withheld;
 * the service itself stops on its idle check once it does start.
 */
class ForegroundStartGate {
    private val awaiting = AtomicBoolean(false)

    /** A `startForegroundService` call is on its way. */
    fun requested() {
        awaiting.set(true)
    }

    /** `startForeground` has returned; the promise is kept. */
    fun foregrounded() {
        awaiting.set(false)
    }

    /** Safe to call `stopService` only once the start has foregrounded. */
    fun mayStop(): Boolean = !awaiting.get()
}
