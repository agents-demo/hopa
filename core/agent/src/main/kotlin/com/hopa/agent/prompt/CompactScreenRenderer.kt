package com.hopa.agent.prompt

import com.hopa.contracts.wire.Observation
import com.hopa.contracts.wire.ObservationNode

/**
 * A short screen description for an on-device model: ref, role, label and
 * state only, without OCR text, bounds or empty containers.
 *
 * A clickable row or tile often carries no label of its own; its label lives
 * in a child TextView (Samsung Files' "Downloads" tile is a LinearLayout whose
 * next child says "Downloads"). The clickable node is named after that child
 * and the duplicate child line is skipped, so a small model sees which ref to
 * tap instead of pairing the label with the following control.
 */
class CompactScreenRenderer(
    private val maxLines: Int = 60,
    private val maxLabel: Int = 80,
) {
    fun render(observation: Observation): String {
        val lines = mutableListOf("APP: ${observation.app}", "SCREEN:")
        append(observation.tree, lines, suppressLabel = null)
        if (lines.size == 2) lines += "(no labelled controls)"
        return lines.joinToString("\n")
    }

    private fun append(node: ObservationNode, lines: MutableList<String>, suppressLabel: String?) {
        if (lines.size >= maxLines) return
        val ownLabel = labelOf(node)
        val checkable = node.type.contains("Check", ignoreCase = true) || node.checked
        val interactive = node.clickable || node.scrollable || node.focused || checkable
        val inherited = if (node.clickable && ownLabel.isEmpty()) {
            firstDescendantLabel(node)
        } else {
            ""
        }
        val label = ownLabel.ifEmpty { inherited }
        val duplicate = suppressLabel != null && ownLabel == suppressLabel && !interactive
        val worthShowing = label.isNotEmpty() || node.clickable || node.scrollable ||
            node.focused || checkable
        if (node.ref.isNotEmpty() && worthShowing && node.visible &&
            !(duplicate && node.ref.isNotEmpty() && !interactive)
        ) {
            val role = node.type.substringAfterLast('.').trim()
            val flags = buildList {
                if (node.clickable) add("tap")
                if (node.scrollable) add("scroll")
                if (checkable) add(if (node.checked) "ON" else "OFF")
                if (!node.enabled) add("disabled")
                if (node.focused) add("focused")
            }.joinToString(",")
            val suffix = if (flags.isEmpty()) "" else " [$flags]"
            val shortLabel = label.replace(Regex("""\s+"""), " ").trim().take(maxLabel)
            lines += if (shortLabel.isEmpty()) {
                "${node.ref} $role$suffix"
            } else {
                "${node.ref} $role \"$shortLabel\"$suffix"
            }
        }
        val nextSuppress = when {
            inherited.isNotEmpty() -> inherited
            duplicate -> null
            else -> suppressLabel
        }
        node.children.forEach { child -> append(child, lines, nextSuppress) }
    }

    private fun labelOf(node: ObservationNode): String = node.text.trim().ifEmpty { node.description.trim() }

    private fun firstDescendantLabel(node: ObservationNode): String {
        for (child in node.children) {
            val label = labelOf(child)
            if (label.isNotEmpty()) return label
            val nested = firstDescendantLabel(child)
            if (nested.isNotEmpty()) return nested
        }
        return ""
    }
}
