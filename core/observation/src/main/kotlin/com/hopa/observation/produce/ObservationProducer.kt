package com.hopa.observation.produce

import com.hopa.contracts.json.ObservationHasher
import com.hopa.contracts.wire.Observation
import com.hopa.contracts.wire.ObservationNode
import com.hopa.contracts.wire.ScreenSize
import com.hopa.observation.tree.ObservationLimits

/**
 * Turns a raw screen tree into the observation the contract describes: refs in
 * pre-order, password fields dropped, emails/phones/cards/codes redacted, the
 * node and text caps applied, and the canonical hash attached.
 *
 * The producer is idempotent for an observation that already carries refs and
 * fits the caps, which is what lets the hash fixtures round-trip.
 */
class ObservationProducer(
    private val limits: ObservationLimits = ObservationLimits(),
    /**
     * Debug evaluation benchmarks may need to match a phone number, email or
     * order id shown in an app against the goal. Release and normal debug code
     * keep private-value redaction on; only the debug evaluation driver can
     * turn it off for a benchmark run.
     */
    private val redactPrivateValues: Boolean = true,
) {
    fun produce(raw: Observation): Observation {
        val modal = modalTree(raw.tree, raw.screenSize)
        val visibleTree = modal ?: raw.tree
        val flat = mutableListOf<Item>()
        flatten(visibleTree, parent = -1, parentDropped = false, into = flat)
        val focusPath = focusPath(flat)
        val kept = select(flat, focusPath)
        val tree = rebuild(kept)

        // Derive modal text from the retained/redacted tree so a secret node
        // dropped by select() cannot leak through the text block and a second
        // produce() call stays idempotent.
        val redactedText = redact(if (modal != null) treeText(tree) else raw.text)
        val text = redactedText.take(limits.maxTextChars)
        val truncated = raw.truncated ||
            kept.size < flat.size ||
            redactedText.length > text.length

        val normalized = raw.copy(text = text, tree = tree, truncated = truncated, hash = "")
        return normalized.copy(hash = ObservationHasher.hash(normalized))
    }

    /**
     * A full-screen modal hides the page behind it, but WebView trees often
     * keep exposing the covered list at the same time. Keeping only the modal
     * and its ancestors stops the model from tapping controls that are not
     * actually on screen.
     */
    private fun modalTree(tree: ObservationNode, screen: ScreenSize): ObservationNode? {
        val screenArea = screen.width.toLong() * screen.height.toLong()
        if (screen.width <= 0 || screen.height <= 0 || screenArea <= 0) return null
        val path = modalPath(tree, screen, screenArea, emptyList(), visible = true) ?: return null
        if (path.isEmpty()) return null
        fun keepPath(node: ObservationNode, depth: Int): ObservationNode {
            if (depth == path.size) return node
            val child = node.children.getOrNull(path[depth]) ?: return node
            return node.copy(children = listOf(keepPath(child, depth + 1)))
        }
        return keepPath(tree, 0)
    }

    private fun treeText(root: ObservationNode): String {
        val lines = mutableListOf<String>()
        fun walk(node: ObservationNode) {
            if (node.text.isNotBlank()) lines += node.text
            if (node.description.isNotBlank() && node.description != node.text) {
                lines += node.description
            }
            node.children.forEach(::walk)
        }
        walk(root)
        return lines.joinToString("\n")
    }

    private fun modalPath(
        node: ObservationNode,
        screen: ScreenSize,
        screenArea: Long,
        path: List<Int>,
        visible: Boolean,
    ): List<Int>? {
        val nodeVisible = visible && node.visible
        if (nodeVisible && isFullScreenModal(node, screen, screenArea)) return path
        node.children.forEachIndexed { index, child ->
            modalPath(child, screen, screenArea, path + index, nodeVisible)?.let { return it }
        }
        return null
    }

    private fun isFullScreenModal(node: ObservationNode, screen: ScreenSize, screenArea: Long): Boolean {
        val bounds = node.bounds ?: return false
        if (bounds.size != 4) return false
        val width = (bounds[2] - bounds[0]).coerceAtLeast(0).toLong()
        val height = (bounds[3] - bounds[1]).coerceAtLeast(0).toLong()
        if (width == 0L || height == 0L) return false
        if (width * height * 4 < screenArea * 3) return false
        if (width < screen.width.toLong() * 3 / 4) return false
        if (height < screen.height.toLong() * 3 / 4) return false
        val type = node.type.substringAfterLast('.').lowercase()
        val id = node.id.substringAfterLast('/').lowercase()
        val description = node.description.lowercase()
        val typeModal = type == "dialog" || type.endsWith("dialog") ||
            type.contains("modal") || type.contains("popup")
        // Match dialog/modal ids only as a whole name or a token at an edge:
        // a file-browser container named `ui__filesystem_dialog__root` is a
        // normal page, not a modal, and must not hide the toolbar.
        val idModal = id == "modal" || id == "dialog" ||
            id.startsWith("modal_") || id.startsWith("dialog_") ||
            id.endsWith("modal") || id.endsWith("_modal") || id.endsWith("-modal") ||
            id.endsWith("dialog") || id.endsWith("_dialog") || id.endsWith("-dialog")
        val descModal = description == "modal" || description == "dialog" || description == "popup" ||
            description.startsWith("modal ") || description.startsWith("dialog ") ||
            description.startsWith("popup ")
        return typeModal || idModal || descModal
    }

    private fun flatten(node: ObservationNode, parent: Int, parentDropped: Boolean, into: MutableList<Item>) {
        val index = into.size
        val dropped = parentDropped || isSecret(node)
        into += Item(node, parent, dropped)
        for (child in node.children) {
            flatten(child, index, dropped, into)
        }
    }

    private fun focusPath(flat: List<Item>): Set<Int> {
        val focused = flat.indexOfLast { it.node.focused && !it.dropped }
        if (focused < 0) {
            return emptySet()
        }
        val path = mutableSetOf<Int>()
        var cursor = focused
        while (cursor >= 0) {
            path += cursor
            cursor = flat[cursor].parent
        }
        return path
    }

    private fun select(flat: List<Item>, focusPath: Set<Int>): List<Kept> {
        val kept = mutableListOf<Kept>()
        val newIndex = mutableMapOf<Int, Int>()
        val reserve = focusPath.count { index -> !flat[index].dropped }
        val budget = (limits.maxNodes - reserve).coerceAtLeast(0)
        var regular = 0
        var refs = 0
        for ((index, item) in flat.withIndex()) {
            if (item.dropped) {
                continue
            }
            if (index !in focusPath) {
                if (regular >= budget) {
                    continue
                }
                regular += 1
            }
            val parentIndex = item.parent
            val newParent = if (parentIndex < 0) {
                -1
            } else {
                newIndex[parentIndex] ?: continue
            }
            val node = item.node.copy(
                ref = item.node.ref.ifBlank { "e${++refs}" },
                text = redact(item.node.text),
                description = redact(item.node.description),
                children = emptyList(),
            )
            kept += Kept(newParent, node)
            newIndex[index] = kept.lastIndex
        }
        return kept
    }

    private fun rebuild(kept: List<Kept>): ObservationNode {
        if (kept.isEmpty()) {
            return ObservationNode(type = "root")
        }
        val children = List(kept.size) { mutableListOf<Int>() }
        for ((index, item) in kept.withIndex()) {
            if (item.parent >= 0) {
                children[item.parent] += index
            }
        }
        fun build(index: Int): ObservationNode {
            val node = kept[index].node
            val kids = children[index]
            return if (kids.isEmpty()) node else node.copy(children = kids.map(::build))
        }
        return build(0)
    }

    private fun isSecret(node: ObservationNode): Boolean {
        val haystack = listOf(node.id, node.description, node.text, node.type)
            .joinToString(" ")
        return SECRET_FIELD.containsMatchIn(haystack)
    }

    /**
     * The same redaction the tree gets, for text an Android OCR pass adds to
     * an observation. Public so the screen reader can reuse the rules instead
     * of keeping a second, weaker copy.
     */
    fun redactText(value: String): String = redact(value)

    private fun redact(value: String): String {
        if (value.isEmpty() || !redactPrivateValues) {
            return value
        }
        var text = EMAIL.replace(value, "[email]")
        text = CARD.replace(text, "[card]")
        text = PHONE.replace(text, "[phone]")
        if (OTP_HINT.containsMatchIn(value)) {
            text = OTP.replace(text, "[otp]")
        }
        return text
    }

    private data class Item(
        val node: ObservationNode,
        val parent: Int,
        val dropped: Boolean,
    )

    private data class Kept(
        val parent: Int,
        val node: ObservationNode,
    )

    private companion object {
        val EMAIL = Regex("[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}")
        val CARD = Regex("\\b(?:\\d[ -]?){13,19}\\b")
        val PHONE = Regex("\\b(?!\\d{4}-\\d{2}-\\d{2}\\b)\\+?\\d[\\d ()-]{7,}\\d")
        val OTP = Regex("\\b\\d{4,8}\\b")
        val OTP_HINT = Regex("(?i)code|otp|verification|passcode|\\u043a\\u043e\\u0434")
        val SECRET_FIELD = Regex(
            "(?i)password|passwd|passcode|one[- ]?time|\\botp\\b|verification code|\\bpin\\b",
        )
    }
}
