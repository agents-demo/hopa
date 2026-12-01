package com.hopa.app.link.sync

import com.hopa.backend.link.BackendState
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/**
 * A reconnect while the app stays in the foreground must pull again: the
 * gateway does not replay what a peer wrote while the socket was down, and v0
 * has no push wake for sync.
 */
class LiveSyncTriggerTest {
    private val live = BackendState.Live(deviceId = "d1", queued = 0, peers = emptyList())

    @Test
    fun `entering live runs a pass, a repeated live and a departure run none`() {
        var passes = 0
        val trigger = LiveSyncTrigger { passes += 1 }

        trigger.onState(BackendState.Disconnected)
        assertEquals(0, passes)

        trigger.onState(live)
        assertEquals(1, passes)

        // A presence or queue re-emit is not a reconnect.
        trigger.onState(live)
        assertEquals(1, passes)

        trigger.onState(BackendState.Connecting)
        assertEquals(1, passes)

        trigger.onState(live)
        assertEquals(2, passes)
    }

    @Test
    fun `a failed state that recovers runs one more pass`() {
        var passes = 0
        val trigger = LiveSyncTrigger { passes += 1 }

        trigger.onState(live)
        trigger.onState(BackendState.Failed("timeout", needsPairing = false))
        trigger.onState(live)

        assertEquals(2, passes)
    }
}
