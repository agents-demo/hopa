package com.hopa.app.overlay

import com.hopa.capabilities.accessibility.overlay.EntryActions

/**
 * The floating button's real hand-off: `ask`, `stop` and `resolveApproval`
 * reach [OverlayRunner]; the guide methods are inert until Task 11 wires them
 * to a GuideSession.
 */
class OverlayEntryActions(
    private val runner: OverlayRunner,
) : EntryActions {
    override fun ask(goal: String) = runner.ask(goal)

    override fun guide(goal: String) = Unit

    override fun guideNext() = Unit

    override fun guideSkip() = Unit

    override fun resolveApproval(allow: Boolean) = runner.resolveApproval(allow)

    override fun stop() = runner.stop()
}
