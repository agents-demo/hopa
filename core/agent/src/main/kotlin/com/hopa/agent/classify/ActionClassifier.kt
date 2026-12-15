package com.hopa.agent.classify

import com.hopa.catalog.data.ApprovalPolicyData
import com.hopa.contracts.approval.PaymentContext
import com.hopa.contracts.approval.RiskLevel
import com.hopa.contracts.wire.Action
import com.hopa.contracts.wire.Observation
import com.hopa.contracts.wire.ObservationNode

class ActionClassifier {
    fun classify(action: Action, observation: Observation?): RiskLevel {
        if (action.kind in ApprovalPolicyData.PAYMENT_KINDS) {
            return RiskLevel.PAYMENT
        }
        if (isPaymentScreen(action, observation) && action.kind in ApprovalPolicyData.INTERACTIVE_KINDS) {
            return RiskLevel.PAYMENT
        }
        if (action.kind in ApprovalPolicyData.SENSITIVE_KINDS) {
            return RiskLevel.SENSITIVE
        }
        if (action.kind in ApprovalPolicyData.ALLOWED_KINDS) {
            return RiskLevel.READ
        }
        return RiskLevel.SENSITIVE
    }

    /**
     * A payment screen for THIS action. A payment action verb anywhere on the
     * screen ("Pay now", "Checkout") gates every tap on it: a generic confirm
     * button's own label cannot disarm a checkout screen. The amount check is
     * local to the tap - the target's own row decides (its subtree and the
     * subtree of its nearest clickable ancestor), so an amount on a different
     * card (an inbox email about a $300 bill) does not turn a tap on another
     * control into a payment. One exception: a generic terminal button
     * (Confirm, Submit, Complete booking, Authorize...) carries no amount of
     * its own - the amount and the payment words sit in a sibling summary
     * card - so such a tap is gated by the whole screen. Without a ref, or a
     * ref that is not on the tree, the WHOLE screen decides (fail closed):
     * the gate never gets looser than before.
     */
    fun isPaymentScreen(action: Action, observation: Observation?): Boolean {
        val full = textOf(observation) ?: return false
        if (hasPaymentAction(full)) {
            return true
        }
        val local = localText(action, observation) ?: full
        if (hasAmount(local) && containsAny(local, ApprovalPolicyData.PAYMENT_WORDS)) {
            return true
        }
        // The submit button of a checkout: its own subtree carries no amount,
        // the sibling summary card does. The whole screen gates the terminal
        // tap; an inbox's Compose next to a bill preview does not.
        if (isTerminalButton(local) && hasAmount(full) && containsAny(full, ApprovalPolicyData.PAYMENT_WORDS)) {
            return true
        }
        return false
    }

    /** The text the action acts on: the target's row when the ref is on the tree, else the whole screen. */
    private fun localText(action: Action, observation: Observation?): String? {
        val full = textOf(observation) ?: return null
        // Only a tap is local to its target. Typing, swiping and scrolling
        // keep the whole-screen check: a card field on a payment screen must
        // stay gated no matter where the amount is drawn.
        if (action.kind !in TAP_KINDS) {
            return full
        }
        val ref = action.ref
        if (ref.isNullOrBlank()) {
            return full
        }
        val tree = observation?.tree ?: return full
        val hit = flatten(tree).firstOrNull { it.node.ref == ref } ?: return full
        // The row the tap lands on: the ref node, or its nearest clickable ancestor.
        var row = hit
        var up = hit.parent
        while (up != null && !row.node.clickable) {
            row = up
            up = up.parent
        }
        val local = subtreeText(row.node)
        return local.ifBlank { full }
    }

    fun extractPaymentContext(observation: Observation?): PaymentContext {
        val text = textOf(observation) ?: return PaymentContext(
            consequence = ApprovalPolicyData.PAYMENT_CONSEQUENCE,
        )
        var amount = ""
        var currency = ""
        var merchant = ""
        for (line in text.lines()) {
            val trimmed = line.trim()
            if (trimmed.isEmpty()) {
                continue
            }
            if (amount.isEmpty()) {
                val match = ApprovalPolicyData.CURRENCY_RE.find(trimmed)
                if (match != null) {
                    amount = match.value.trim()
                    val token = ApprovalPolicyData.CURRENCY_TOKEN_RE.find(amount)
                    if (token != null) {
                        currency = token.value
                    }
                }
            }
            if (merchant.isEmpty()) {
                val lower = trimmed.lowercase()
                if (ApprovalPolicyData.MERCHANT_PREFIXES.any { lower.startsWith(it) }) {
                    val index = trimmed.indexOf(':')
                    merchant = if (index >= 0) trimmed.substring(index + 1).trim() else trimmed
                }
            }
        }
        return PaymentContext(
            amount = amount,
            currency = currency,
            merchant = merchant,
            consequence = ApprovalPolicyData.PAYMENT_CONSEQUENCE,
        )
    }

    private fun textOf(observation: Observation?): String? {
        if (observation == null) {
            return null
        }
        if (observation.text.isNotEmpty()) {
            return observation.text
        }
        val lines = mutableListOf<String>()
        fun walk(node: ObservationNode) {
            if (node.text.isNotEmpty()) {
                lines += node.text
            }
            if (node.description.isNotEmpty()) {
                lines += node.description
            }
            node.children.forEach(::walk)
        }
        walk(observation.tree)
        return lines.joinToString("\n")
    }

    private fun hasPaymentAction(text: String): Boolean {
        for (line in text.lines()) {
            val trimmed = line.trim().lowercase()
            if (trimmed.isEmpty() || trimmed.length > 24) {
                continue
            }
            if (trimmed in ApprovalPolicyData.PAYMENT_ACTIONS) {
                return true
            }
        }
        return false
    }

    private fun hasAmount(text: String): Boolean = ApprovalPolicyData.CURRENCY_RE.containsMatchIn(text) ||
        ApprovalPolicyData.TOTAL_RE.containsMatchIn(text)

    /**
     * A button whose label is a terminal action with no amount of its own
     * ("Confirm", "Continue", "Complete booking", "Submit order",
     * "Authorize"): the transaction's amount and payment words live in a
     * sibling summary card, so the whole screen gates the tap.
     */
    private fun isTerminalButton(local: String): Boolean {
        for (line in local.lines()) {
            val trimmed = line.trim().lowercase()
            if (trimmed.isEmpty() || trimmed.length > 24) {
                continue
            }
            if (TERMINAL_BUTTONS.any { trimmed.startsWith(it) }) {
                return true
            }
        }
        return false
    }

    private fun containsAny(text: String, words: List<String>): Boolean {
        val lower = text.lowercase()
        return words.any { lower.contains(it.lowercase()) }
    }

    /** The tree as a flat list with parent links, for the row the tap lands on. */
    private fun flatten(root: ObservationNode): List<Flat> {
        val out = mutableListOf<Flat>()
        fun walk(node: ObservationNode, parent: Flat?) {
            val flat = Flat(node, parent)
            out += flat
            node.children.forEach { walk(it, flat) }
        }
        walk(root, null)
        return out
    }

    /** Every text and description in a node's own subtree. */
    private fun subtreeText(node: ObservationNode): String {
        val lines = mutableListOf<String>()
        fun walk(current: ObservationNode) {
            if (current.text.isNotEmpty()) {
                lines += current.text
            }
            if (current.description.isNotEmpty()) {
                lines += current.description
            }
            current.children.forEach(::walk)
        }
        walk(node)
        return lines.joinToString("\n")
    }

    private data class Flat(val node: ObservationNode, val parent: Flat?)

    private companion object {
        /** The tap kinds whose payment check is local to the tapped row. */
        val TAP_KINDS = setOf("ui.tap", "ui.doubleTap", "ui.longPress", "web.click")

        /**
         * Button labels whose tap ends a transaction. The amount check stays
         * whole-screen only for these: the summary card is a sibling of the
         * button, not its subtree.
         */
        val TERMINAL_BUTTONS = setOf(
            "confirm",
            "continue",
            "submit",
            "complete",
            "authorize",
            "approve",
            "proceed",
            "pay",
            "buy",
            "place",
            "checkout",
            "order",
            "purchase",
            "finish",
            "accept",
            "book",
        )
    }
}
