package com.hopa.capabilities.accessibility.overlay

/**
 * Everything the floating entry button can show, in one sealed type.
 *
 * The window draws this; the controller moves between them. [Running],
 * [GuideStep] and [Approval] are "a run is active" states: a hide or a service
 * disconnect while one of them is showing must stop the run first.
 */
sealed interface EntryState {
    data object Hidden : EntryState
    data object Icon : EntryState
    data object Menu : EntryState
    data class Input(val mode: InputMode, val voice: Boolean = false) : EntryState {
        /** Voice starts listening; the keyboard would cover the card and compete with it. */
        val wantsKeyboard: Boolean get() = !voice
    }
    data class Running(val text: String) : EntryState
    data class GuideStep(val index: Int, val total: Int, val text: String, val bounds: List<Int>?) : EntryState
    data class Approval(val title: String, val detail: String, val isPayment: Boolean) : EntryState

    /**
     * What the run answered. [conversationId] is the thread the run wrote its
     * goal and answer into, so the card can offer a way back into it; results
     * with no conversation (a stop, a leave, a busy gate) leave it null.
     */
    data class Result(
        val text: String,
        val conversationId: String? = null,
        /** Shows the "Model settings" action, e.g. when Guide needs HOPA. */
        val showModelSettings: Boolean = false,
    ) : EntryState
}
