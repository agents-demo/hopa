package com.hopa.agent.prompt

import com.hopa.contracts.wire.Observation
import com.hopa.contracts.wire.ObservationNode

/**
 * A short screen description for an on-device model: ref, role, label and
 * state only, without OCR text, bounds or empty containers.
 */
class CompactScreenRenderer(
    private val maxLines: Int = 60,
    private val maxLabel: Int = 80,
) {
    fun render(observation: Observation): String {
        val lines = mutableListOf("APP: ${observation.app}", "SCREEN:")
        append(observation.tree, lines)
        if (lines.size == 2) lines += "(no labelled controls)"
        return lines.joinToString("\n")
    }

    private fun append(node: ObservationNode, lines: MutableList<String>) {
        if (lines.size >= maxLines) return
        val label = node.text.trim().ifEmpty { node.description.trim() }
        val checkable = node.type.contains("Check", ignoreCase = true) || node.checked
        val worthShowing = label.isNotEmpty() || node.clickable || node.scrollable ||
            node.focused || checkable
        if (node.ref.isNotEmpty() && worthShowing && node.visible) {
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
        node.children.forEach { child -> append(child, lines) }
    }
}
