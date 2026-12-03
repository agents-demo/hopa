package com.hopa.app.link.callback

import com.hopa.catalog.routing.LinkCallback
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * The last answer an app sent to `hopa://callback`.
 *
 * It is shown to the person and kept for the current process; resuming a task
 * from a callback is a later step. Persisting callbacks is deliberately not
 * done here: a stale result must not look like a fresh one.
 */
class LinkCallbackStore {
    private val state = MutableStateFlow<LinkCallback?>(null)

    val last: StateFlow<LinkCallback?> = state

    fun record(callback: LinkCallback) {
        state.value = callback
    }

    fun clear() {
        state.value = null
    }
}
