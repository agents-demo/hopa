package com.hopa.app.link.sync

import com.hopa.backend.link.BackendState

/**
 * Runs a pass whenever the backend link enters `Live`.
 *
 * A socket that drops and reconnects while the app stays in the foreground
 * must pull again: the gateway does not replay what a peer wrote while this
 * phone was offline, and v0 has no push wake for sync. A repeated `Live`
 * (presence, queue count) is not a reconnect and does not add a pass.
 */
internal class LiveSyncTrigger(private val onConnected: () -> Unit) {
    private var wasLive = false

    fun onState(state: BackendState) {
        val live = state is BackendState.Live
        if (live && !wasLive) {
            onConnected()
        }
        wasLive = live
    }
}
