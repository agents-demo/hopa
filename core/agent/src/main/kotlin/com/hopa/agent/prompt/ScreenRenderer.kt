package com.hopa.agent.prompt

import com.hopa.contracts.wire.Observation
import com.hopa.contracts.wire.ObservationNode

class ScreenRenderer(
    private val maxLines: Int = 120,
) {
    fun render(observation: Observation): String {
        val lines = mutableListOf("SCREEN TREE:", observation.text, "", "ELEMENTS:")
        append(observation.tree, lines)
        if (lines.size == 4) {
            lines += "(no labelled controls)"
        }
        return lines.joinToString("\n")
    }

    private fun append(node: ObservationNode, lines: MutableList<String>) {
        if (lines.size >= maxLines) {
            return
        }
        val textValue = node.text.trim()
        val descValue = node.description.trim()
        val ownLabel = when {
            // A filled input shows both its field name (hint/description) and
            // its value, so the model can tell First name from Last name.
            node.type.contains("EditText", ignoreCase = true) &&
                textValue.isNotEmpty() && descValue.isNotEmpty() && textValue != descValue ->
                "$descValue = $textValue"
            textValue.isNotEmpty() -> textValue
            else -> descValue
        }
        val idLabel = node.id.substringAfterLast('/').replace('_', ' ').trim()
        val actionId = idLabel.contains("action", ignoreCase = true)
        val label = ownLabel.ifEmpty {
            if (node.clickable || interactive(node) || actionId) idLabel else ""
        }
        val checkable = node.type in CHECKABLE || node.checked
        val worthShowing = label.isNotEmpty() || node.clickable || node.scrollable ||
            node.focused || checkable
        // Empty structural containers are noise; the controls and text they
        // hold get their own lines with usable bounds.
        if (node.ref.isNotEmpty() && worthShowing) {
            val bounds = node.bounds?.joinToString(",") ?: ""
            val flags = buildList {
                if (node.clickable) add("clickable")
                if (node.scrollable) add("scrollable")
                if (checkable) add(if (node.checked) "ON" else "OFF")
                if (!node.enabled) add("disabled")
                if (node.focused) add("focused")
            }.joinToString(" ")
            val suffix = if (flags.isEmpty()) "" else " ($flags)"
            lines += "${node.ref} ${node.type} $label [$bounds]$suffix".trimEnd()
        }
        for (child in node.children) {
            if (lines.size >= maxLines) {
                return
            }
            append(child, lines)
        }
    }

    private fun interactive(node: ObservationNode): Boolean = node.type in INTERACTIVE

    private companion object {
        val CHECKABLE = setOf("Switch", "CheckBox", "RadioButton", "ToggleButton")
        val INTERACTIVE = CHECKABLE + setOf(
            "EditText",
            "Button",
            "ImageButton",
            "TextView",
            "SeekBar",
            "Spinner",
            "Tab",
        )
    }
}
