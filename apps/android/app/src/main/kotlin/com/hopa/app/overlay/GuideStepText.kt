package com.hopa.app.overlay

import com.hopa.contracts.wire.Action
import com.hopa.contracts.wire.ActionKind
import com.hopa.contracts.wire.ObservationNode

/**
 * The sentence guide mode shows a person for one step, instead of acting for
 * them. Pure over the wire types, no Android imports, so it is unit-testable
 * on the host.
 */
object GuideStepText {
    fun of(action: Action, node: ObservationNode?): String {
        // Payment is checked before any specific kind, so a payment action can
        // never read as a "Tap" even when it carries a ref or a labeled node.
        if (action.kind.startsWith("payment.")) {
            return "Finish the payment in the app yourself"
        }
        return when (ActionKind.fromWire(action.kind)) {
            ActionKind.UI_TAP -> tapText(node)
            ActionKind.UI_TYPE -> "Type \u201C${action.text.orEmpty()}\u201D"
            ActionKind.UI_SWIPE -> swipeText(action)
            ActionKind.UI_BACK -> "Tap Back"
            ActionKind.UI_HOME -> "Go to your home screen"
            ActionKind.UI_LAUNCH -> "Open ${action.app.orEmpty()}"
            ActionKind.SYSTEM_OPEN_LINK -> linkText(action)
            else -> "Follow the highlighted step"
        }
    }

    private fun tapText(node: ObservationNode?): String {
        val label = label(node)
        return if (label == null) "Tap the highlighted spot" else "Tap \u201C$label\u201D"
    }

    /**
     * The model may carry the address in `url` or in `text`; the executor
     * accepts either. Without one, the old generic line is the honest answer.
     */
    private fun linkText(action: Action): String {
        val link = action.url?.trim()?.takeIf { it.isNotEmpty() }
            ?: action.text?.trim()?.takeIf { it.isNotEmpty() }
        return if (link == null) "Open the link" else "Open $link"
    }

    /** Node text first, then description, else nothing. */
    private fun label(node: ObservationNode?): String? =
        node?.text?.takeIf { it.isNotBlank() }
            ?: node?.description?.takeIf { it.isNotBlank() }

    private fun swipeText(action: Action): String {
        val direction = swipeDirection(action)
        return if (direction == null) "Follow the highlighted step" else "Swipe $direction"
    }

    /**
     * The swipe direction: an explicit [Action.direction] wins, then the
     * coordinates (vertical first), then nothing. Returns null when the step
     * cannot name a direction, so the caller falls back to the generic line.
     */
    private fun swipeDirection(action: Action): String? {
        action.direction?.trim()?.takeIf { it.isNotEmpty() }?.let { return it }
        val y = action.y
        val toY = action.toY
        if (y != null && toY != null && toY != y) return if (toY < y) "up" else "down"
        val x = action.x
        val toX = action.toX
        if (x != null && toX != null && toX != x) return if (toX < x) "left" else "right"
        return null
    }
}
