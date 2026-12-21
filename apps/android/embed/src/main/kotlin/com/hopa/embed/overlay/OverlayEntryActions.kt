package com.hopa.embed.overlay

import com.hopa.capabilities.accessibility.overlay.EntryActions

/**
 * The floating button's real hand-off: `ask`, `stop`, `resolveApproval` and
 * `openChat` reach [OverlayRunner]; `guide` starts a [GuideSession] and
 * `guideNext` / `guideSkip` signal its current step. One session instance is
 * held for the life of the window, so a signal always reaches the run in flight.
 */
class OverlayEntryActions(
    private val runner: OverlayRunner,
    private val session: GuideSession,
) : EntryActions {
    override fun ask(goal: String) = runner.ask(goal)

    override fun guide(goal: String) = session.start(goal)

    override fun guideNext() = session.next()

    override fun guideSkip() = session.skip()

    override fun resolveApproval(allow: Boolean) = runner.resolveApproval(allow)

    override fun openChat(conversationId: String, onOpened: (Boolean) -> Unit) =
        runner.openChat(conversationId, onOpened)

    override fun stop() {
        session.stop()
        runner.stop()
    }
}
