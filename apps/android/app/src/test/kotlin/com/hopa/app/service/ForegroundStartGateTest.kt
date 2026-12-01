package com.hopa.app.service

import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * A `startForegroundService` that is torn down before `onStartCommand` reaches
 * `startForeground` makes Android kill the process. The gate keeps the stop
 * call off a start that has not foregrounded yet; the service then stops
 * itself when it starts and finds the run already over.
 */
class ForegroundStartGateTest {
    @Test
    fun `a fresh gate allows a stop`() {
        assertTrue(ForegroundStartGate().mayStop())
    }

    @Test
    fun `a requested start blocks a stop until the service foregrounds`() {
        val gate = ForegroundStartGate()

        gate.requested()

        assertFalse(gate.mayStop())
    }

    @Test
    fun `foregrounding opens the stop again`() {
        val gate = ForegroundStartGate()

        gate.requested()
        gate.foregrounded()

        assertTrue(gate.mayStop())
    }

    @Test
    fun `a second request blocks again after a foreground`() {
        val gate = ForegroundStartGate()

        gate.requested()
        gate.foregrounded()
        gate.requested()

        assertFalse(gate.mayStop())
    }
}
