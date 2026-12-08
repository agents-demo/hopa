package com.hopa.capabilities.accessibility.overlay

/**
 * Tells a late lane answer whether the card that asked for it still exists.
 * Pure so the rule is host-tested: the panel itself has no host tests.
 */
class ListenTicket {
    private var latest = 0
    private var open = false

    fun begin(): Int {
        latest++
        open = true
        return latest
    }

    fun cancel() {
        open = false
    }

    fun isCurrent(ticket: Int): Boolean = open && ticket == latest
}
