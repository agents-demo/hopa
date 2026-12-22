package com.hopa.runtime

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * One owner for "who is running on this phone": chat, a delivered task, or
 * nothing. The claim is atomic; a second caller is refused instead of fighting
 * over the same screen.
 */
class RunGate {
    private val lock = Any()
    private val _state = MutableStateFlow(RunState())
    val state: StateFlow<RunState> = _state.asStateFlow()

    private var activeTurns = 0
    private val _working = MutableStateFlow(false)

    /**
     * True while any turn is being processed, including hidden-display and
     * debug turns that do not claim the visible phone through [claim]. The
     * floating entry suppresses its icon while this or [RunState.busy] is true.
     */
    val working: StateFlow<Boolean> = _working.asStateFlow()

    /** True when this caller now owns the phone; false when someone else does. */
    fun claim(goal: String, source: RunSource): Boolean = synchronized(lock) {
        if (_state.value.busy) {
            false
        } else {
            _state.value = RunState(goal = goal, source = source)
            true
        }
    }

    /** A turn is starting; every caller must pair this with [endTurn]. */
    fun beginTurn() = synchronized(lock) {
        activeTurns += 1
        _working.value = true
    }

    /** A turn ended, whether it succeeded, failed or was cancelled. */
    fun endTurn() = synchronized(lock) {
        if (activeTurns > 0) activeTurns -= 1
        if (activeTurns == 0) _working.value = false
    }

    /** Asked by the person; the turn checks it between steps. */
    fun cancel() {
        _state.update { it.copy(cancelRequested = true) }
    }

    fun finish() = synchronized(lock) {
        _state.value = RunState()
    }

    fun isCancelled(): Boolean = _state.value.cancelRequested
}
