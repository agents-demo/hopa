package com.hopa.embed

import com.hopa.capabilities.display.client.HelperStatus
import com.hopa.capabilities.display.client.HelperSupervisor
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull

/**
 * A health check only: it asks [HelperSupervisor.health] and never starts or
 * pairs the helper. The bound covers the helper socket's own timeout.
 */
internal class HiddenScreenHealth(
    private val supervisor: HelperSupervisor,
    private val boundMillis: Long = BOUND_MILLIS,
) {
    fun isRunning(): Boolean = runBlocking {
        withTimeoutOrNull(boundMillis) { supervisor.health() }
    } == HelperStatus.Running

    private companion object {
        const val BOUND_MILLIS = 3_000L
    }
}
