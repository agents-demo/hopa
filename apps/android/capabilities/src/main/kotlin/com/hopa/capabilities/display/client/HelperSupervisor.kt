package com.hopa.capabilities.display.client

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * One owner for the helper's life: start it when nothing answers, say whether it
 * is alive, and stop it when the person asks.
 *
 * Before this the start was fire-and-forget: `setsid app_process ... &` returned
 * "started" whatever happened next, and a helper left behind by an old install
 * kept running with `ppid=1` while the app believed the display was stopped.
 *
 * Every effect is injected - [ping], [start], [stop], [pause] - so the state
 * machine is unit tested without a phone, a socket or adb.
 */
class HelperSupervisor(
    private val ping: () -> Boolean,
    private val start: suspend () -> Boolean,
    private val stop: () -> Unit,
    private val pause: suspend (Long) -> Unit,
    private val settleMs: Long = SETTLE_MS,
    private val attempts: Int = ATTEMPTS,
    private val retryAfterMs: Long = RETRY_AFTER_MS,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val lock = Mutex()
    private val _status = MutableStateFlow<HelperStatus>(HelperStatus.Stopped)
    val status: StateFlow<HelperStatus> = _status.asStateFlow()

    @Volatile
    private var failedAt: Long? = null

    /**
     * Make sure a helper answers, starting one if needed. Called before a turn
     * opens the background display, so every turn begins with an answer or a
     * reason, never with a socket that "looks" connected.
     *
     * A failed start can take a long time (adbd's TLS connect waits for its
     * timeout), so the same failure is reused for [retryAfterMs] instead of
     * paying that wait on every message in `auto` mode. Explicit setup passes
     * [force] to retry immediately.
     */
    suspend fun ensure(force: Boolean = false): HelperStatus = lock.withLock {
        val failed = _status.value
        if (!force &&
            failed is HelperStatus.Failed &&
            failedAt?.let { clock() - it < retryAfterMs } == true
        ) {
            return@withLock failed
        }
        if (answers()) {
            failedAt = null
            return@withLock HelperStatus.Running
        }
        _status.value = HelperStatus.Starting
        val started = runCatching { start() }.getOrDefault(false)
        if (!started) {
            return@withLock fail("The hidden screen did not start. Open Act and set it up.")
        }
        // adbd answers "started" before the socket is bound; give it a moment.
        repeat(attempts) {
            if (answers()) {
                failedAt = null
                return@withLock HelperStatus.Running
            }
            pause(settleMs)
        }
        fail("The hidden screen started but did not answer.")
    }

    /**
     * A check without a start: used when a screen opens, so a helper that died
     * while the app was away is named instead of being called running.
     */
    suspend fun health(): HelperStatus = lock.withLock {
        if (answers()) {
            failedAt = null
            HelperStatus.Running
        } else {
            // A health probe is not a start failure: do not hold the start
            // path in the cooldown when the person explicitly asks to start it.
            _status.value = HelperStatus.Failed("The hidden screen stopped answering.")
            _status.value
        }
    }

    /** Forget a recent failure after an explicit setup step paired or started a helper. */
    fun clearFailure() {
        failedAt = null
        if (_status.value is HelperStatus.Failed) {
            _status.value = HelperStatus.Stopped
        }
    }

    /** The display was released: drop the socket and say so. */
    fun release() {
        runCatching { stop() }
        failedAt = null
        _status.value = HelperStatus.Stopped
    }

    private fun answers(): Boolean {
        val alive = runCatching { ping() }.getOrDefault(false)
        if (alive) {
            _status.value = HelperStatus.Running
        }
        return alive
    }

    private fun fail(reason: String): HelperStatus {
        failedAt = clock()
        _status.value = HelperStatus.Failed(reason)
        return _status.value
    }

    private companion object {
        /** Longer than adbd needs to fork app_process and bind the socket. */
        const val SETTLE_MS = 500L
        const val ATTEMPTS = 10
        const val RETRY_AFTER_MS = 30_000L
    }
}
