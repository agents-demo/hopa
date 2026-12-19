package com.hopa.embed.overlay

import com.hopa.capabilities.accessibility.overlay.OverlayTexts
import com.hopa.contracts.wire.Action
import com.hopa.contracts.wire.ActionKind
import com.hopa.contracts.wire.ObservationNode

/**
 * The sentence guide mode shows a person for one step, instead of acting for
 * them. Pure over the wire types, no Android imports, so it is unit-testable on
 * the host.
 */
object GuideStepText {
    fun of(action: Action, node: ObservationNode?, texts: OverlayTexts): String {
        // Payment is checked before any specific kind, so a payment action can
        // never read as a tap even when it carries a ref or a labeled node.
        if (action.kind.startsWith("payment.")) {
            return texts.guidePaymentSelf
        }
        return when (ActionKind.fromWire(action.kind)) {
            ActionKind.UI_TAP -> tapText(node, texts)
            ActionKind.UI_TYPE -> texts.type(action.text.orEmpty())
            ActionKind.UI_SWIPE -> swipeText(action, texts)
            ActionKind.UI_BACK -> texts.tapBack
            ActionKind.UI_HOME -> texts.goHome
            ActionKind.UI_LAUNCH -> texts.openApp(action.app.orEmpty())
            ActionKind.SYSTEM_OPEN_LINK -> linkText(action, texts)
            else -> texts.followStep
        }
    }

    private fun tapText(node: ObservationNode?, texts: OverlayTexts): String {
        val label = label(node)
        return if (label == null) texts.tapSpot else texts.tapLabel(label)
    }

    /**
     * The model may carry the address in `url` or in `text`; the executor
     * accepts either. Without one, the generic line is the honest answer.
     */
    private fun linkText(action: Action, texts: OverlayTexts): String {
        val link = action.url?.trim()?.takeIf { it.isNotEmpty() }
            ?: action.text?.trim()?.takeIf { it.isNotEmpty() }
        return if (link == null) texts.openLinkGeneric else texts.openLink(link)
    }

    /** Node text first, then description, else nothing. */
    private fun label(node: ObservationNode?): String? =
        node?.text?.takeIf { it.isNotBlank() }
            ?: node?.description?.takeIf { it.isNotBlank() }

    private fun swipeText(action: Action, texts: OverlayTexts): String {
        action.direction?.trim()?.takeIf { it.isNotEmpty() }?.let { return texts.swipe(it) }
        val y = action.y
        val toY = action.toY
        if (y != null && toY != null && toY != y) {
            return texts.swipe(if (toY < y) texts.swipeUp else texts.swipeDown)
        }
        val x = action.x
        val toX = action.toX
        if (x != null && toX != null && toX != x) {
            return texts.swipe(if (toX < x) texts.swipeLeft else texts.swipeRight)
        }
        return texts.followStep
    }
}
