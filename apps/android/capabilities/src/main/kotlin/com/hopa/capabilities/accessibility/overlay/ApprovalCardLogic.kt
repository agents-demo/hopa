package com.hopa.capabilities.accessibility.overlay

/**
 * Whether the Allow button on an approval card may be tapped.
 *
 * A payment card needs the person to tick the acknowledgement box first; the
 * card owns that box, so it holds the state here rather than in the view.
 */
class ApprovalCardLogic(val isPayment: Boolean) {

    var acknowledged: Boolean = false
        private set

    val allowEnabled: Boolean
        get() = !isPayment || acknowledged

    fun setAcknowledged(value: Boolean) {
        acknowledged = value
    }
}
