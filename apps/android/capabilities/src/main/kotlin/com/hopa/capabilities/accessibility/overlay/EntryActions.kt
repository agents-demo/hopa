package com.hopa.capabilities.accessibility.overlay

/**
 * The real work the button hands off to, out of scope for this task.
 *
 * The controller calls these when a run starts, steps, is approved or stops;
 * the window calls back into the controller with progress and results.
 */
interface EntryActions {
    fun ask(goal: String)
    fun guide(goal: String)
    fun guideNext()
    fun guideSkip()
    fun resolveApproval(allow: Boolean)
    fun stop()

    /**
     * Bring HOPA's chat forward on [conversationId]. [onOpened] reports whether
     * the app accepted the jump; a false answer leaves the card on screen.
     */
    fun openChat(conversationId: String, onOpened: (Boolean) -> Unit)
}
