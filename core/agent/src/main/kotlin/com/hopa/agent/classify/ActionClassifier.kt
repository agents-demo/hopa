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
        if (action.kind in ApprovalPolicyData.INTERACTIVE_KINDS &&
            action.kind !in NON_COMMITTING_GESTURES &&
            isPaymentScreen(action, observation)
        ) {
            return RiskLevel.PAYMENT
        }
        if (action.kind in ApprovalPolicyData.SENSITIVE_KINDS) {
            return RiskLevel.SENSITIVE
        }
        if (isOutgoingSend(action, observation)) {
            return RiskLevel.SENSITIVE
        }
        if (action.kind in ApprovalPolicyData.ALLOWED_KINDS) {
            return RiskLevel.READ
        }
        return RiskLevel.SENSITIVE
    }

    /**
     * A tap on an outward Send control (Messages' Send button, a mail draft's
     * Send, a web form's Send): the only tap that sends a message directly
     * instead of through `system.sendMessage`. Only the resolved target's own
     * labels and its nearest clickable ancestor decide, so a message body that
     * happens to contain "send" cannot gate an unrelated tap. Without a ref or
     * coordinates there is no target, and ordinary taps stay READ: a screen
     * that merely shows a Send button does not gate every tap on it.
     */
    fun isOutgoingSend(action: Action, observation: Observation?): Boolean {
        if (action.kind !in TAP_KINDS) {
            return false
        }
        val tree = observation?.tree ?: return false
        val flat = flatten(tree)
        val target = resolveTapTarget(action, flat) ?: return false
        if (hasSendLabel(target.node) || hasOutgoingLabel(target.node, observation)) {
            return true
        }
        var up = target.parent
        while (up != null && !up.node.clickable) {
            up = up.parent
        }
        return up != null &&
            (hasSendLabel(up.node) || hasOutgoingLabel(up.node, observation))
    }

    private fun resolveTapTarget(action: Action, flat: List<Flat>): Flat? {
        val ref = action.ref
        if (!ref.isNullOrBlank()) {
            val hit = flat.firstOrNull { it.node.ref == ref }
            if (hit != null) {
                return hit
            }
        }
        val x = action.x ?: return null
        val y = action.y ?: return null
        var best: Flat? = null
        for (item in flat) {
            val node = item.node
            if (!node.visible) {
                continue
            }
            val bounds = node.bounds ?: continue
            if (bounds.size != 4) {
                continue
            }
            if (x < bounds[0] || x > bounds[2] || y < bounds[1] || y > bounds[3]) {
                continue
            }
            if (best == null || item.depth > best.depth) {
                best = item
            }
        }
        return best
    }

    /** The node's own labels: id, description, and visible text when it reads as a control label. */
    private fun hasSendLabel(node: ObservationNode): Boolean {
        if (hasSendToken(node.id) || hasSendToken(node.description)) {
            return true
        }
        if (hasChineseSendLabel(node.id) || hasChineseSendLabel(node.description)) {
            return true
        }
        if (isWholeSendLabel(node)) {
            return true
        }
        if (!looksLikeControlLabel(node)) {
            return false
        }
        return hasSendToken(node.text) || hasChineseSendLabel(node.text)
    }

    /**
     * A clickable text node whose whole label is the Send word (a CJK app's
     * clickable TextView "发送" with no resource id). Exact equality only, so
     * a sentence like "Can you send it?" stays message content.
     */
    private fun isWholeSendLabel(node: ObservationNode): Boolean {
        if (!node.clickable || node.type.lowercase().contains("edittext")) {
            return false
        }
        val text = node.text.trim()
        if (text.isEmpty()) {
            return false
        }
        if (text.lowercase() in WHOLE_SEND_LABELS) {
            return true
        }
        return text in CHINESE_SEND_LABELS
    }

    /**
     * Outward actions in comment and message forms: Post, Reply, Publish and
     * similar whole labels, and Submit when the screen is a conversation or
     * comment form. A generic Submit button on a drawing or settings form
     * stays a normal tap.
     */
    private fun hasOutgoingLabel(node: ObservationNode, observation: Observation): Boolean {
        val type = node.type.lowercase()
        if (type.contains("edittext")) {
            return false
        }
        val control = node.clickable || type.contains("button")
        if (!control) {
            return false
        }
        val labels = listOf(
            node.text.trim(),
            node.description.trim(),
            idLabel(node.id),
        ).map { label -> label.lowercase().replace(Regex("\\s+"), " ") }
            .filter { it.isNotEmpty() }
        if (labels.any { it in ALWAYS_OUTGOING_LABELS }) {
            return true
        }
        val contextual = labels.any { it in CONTEXTUAL_OUTGOING_LABELS }
        return contextual && CONVERSATION_CONTEXT.containsMatchIn(textOf(observation).orEmpty())
    }

    /** A message bubble or text field carries content, not a button label. */
    private fun looksLikeControlLabel(node: ObservationNode): Boolean {
        val type = node.type.lowercase()
        if (type.contains("edittext") || type.contains("textview") || type == "text") {
            return false
        }
        if (!node.clickable && !type.contains("button")) {
            return false
        }
        val text = node.text.trim()
        if (text.isEmpty() || text.length > 24) {
            return false
        }
        if (text.any { it in ".?!,;:\n" }) {
            return false
        }
        return text.split(Regex("\\s+")).size <= 3
    }

    private fun hasSendToken(value: String): Boolean {
        if (value.isEmpty()) {
            return false
        }
        return TOKEN_RE.findAll(value).any { it.value.equals("send", ignoreCase = true) }
    }

    private fun hasChineseSendLabel(value: String): Boolean = CHINESE_SEND_LABELS.any { value.contains(it) }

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
        if (
            isTerminalButton(local) && hasAmount(full) &&
            (
                containsAny(full, ApprovalPolicyData.PAYMENT_WORDS) ||
                    containsAny(local, ApprovalPolicyData.PAYMENT_WORDS) ||
                    isBarePaymentLabel(full) ||
                    isBarePaymentLabel(local)
                )
        ) {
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
        val tree = observation?.tree ?: return full
        // Resolve both a ref and coordinates to the actual node they hit; a
        // coordinate gesture on a large image must use that image's row, not
        // payment words that OCR happens to see inside the picture.
        val hit = resolveTapTarget(action, flatten(tree))
            ?: return subtreeText(tree).ifBlank { full }
        // The row the tap lands on: the ref node, or its nearest clickable ancestor.
        var row = hit
        var up = hit.parent
        while (up != null && !row.node.clickable) {
            row = up
            up = up.parent
        }
        // An unlabeled toolbar/FAB icon is identified by its id ("fb_main_add"),
        // not by the amounts and unrelated "Payment" rows elsewhere on the
        // screen. Keep the check local to the control; a completely unlabeled
        // control falls back to the whole screen instead of failing open.
        val local = subtreeText(row.node).trim().ifBlank { idLabel(row.node.id) }
        return local.ifBlank { full }
    }

    private fun idLabel(id: String): String =
        id.substringAfterLast('/')
            .replace(Regex("([a-z0-9])([A-Z])"), "$1 $2")
            .replace(Regex("[-_]"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()

    private fun camelSpaced(text: String): String =
        text.replace(Regex("([a-z0-9])([A-Z])"), "$1 $2")
            .replace(Regex("([A-Z]+)([A-Z][a-z])"), "$1 $2")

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
            val trimmed = camelSpaced(line).trim().lowercase()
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

    /**
     * Match payment words as whole words: a transaction named "Rent Payment"
     * or "Freelance Payment" is a description of money already spent, not a
     * "Pay" control. CJK labels have no spaces, so they still match as text.
     */
    private fun containsAny(text: String, words: List<String>): Boolean {
        val lower = camelSpaced(text).lowercase()
        return words.any { word ->
            val needle = word.lowercase()
            if (needle.all { it.code < 128 }) {
                val pattern = "(?<![a-z0-9])" + Regex.escape(needle) + "(?![a-z0-9])"
                Regex(pattern).containsMatchIn(lower)
            } else {
                lower.contains(needle)
            }
        }
    }

    /** A control whose own label is just "Payment" or "Pay" still ends a transaction. */
    private fun isBarePaymentLabel(local: String): Boolean =
        local.lines().any { line ->
            val trimmed = line.trim().lowercase()
            trimmed == "payment" || trimmed == "pay"
        }

    /** The tree as a flat list with parent links, for the row the tap lands on. */
    private fun flatten(root: ObservationNode): List<Flat> {
        val out = mutableListOf<Flat>()
        fun walk(node: ObservationNode, parent: Flat?, depth: Int) {
            val flat = Flat(node, parent, depth)
            out += flat
            node.children.forEach { walk(it, flat, depth + 1) }
        }
        walk(root, null, 0)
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

    private data class Flat(val node: ObservationNode, val parent: Flat?, val depth: Int = 0)

    private companion object {
        /** The tap kinds whose payment check is local to the tapped row. */
        val TAP_KINDS = setOf("ui.tap", "ui.doubleTap", "ui.longPress", "web.click")

        /** Moving the view never commits a payment; only taps/typing can. */
        val NON_COMMITTING_GESTURES = setOf("ui.swipe", "ui.scroll")

        /** Splits ids and labels at non-alphanumerics and camelCase boundaries. */
        val TOKEN_RE = Regex("[A-Z]+(?=[A-Z][a-z])|[A-Z]?[a-z]+|[A-Z]+|[0-9]+")
        val CHINESE_SEND_LABELS = listOf("发送", "發送", "送出", "傳送")
        val WHOLE_SEND_LABELS = setOf("send", "send message")
        val ALWAYS_OUTGOING_LABELS = setOf(
            "tweet",
            "publish",
            "post comment",
            "add comment",
            "post reply",
            "reply post",
            "send reply",
            "send post",
            "submit comment",
        )
        val CONTEXTUAL_OUTGOING_LABELS = setOf("post", "reply", "submit", "comment")
        val CONVERSATION_CONTEXT = Regex(
            "(?i)\\b(?:comment|comments|reply|replies|message|messages|draft|thread|thought)\\b",
        )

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
