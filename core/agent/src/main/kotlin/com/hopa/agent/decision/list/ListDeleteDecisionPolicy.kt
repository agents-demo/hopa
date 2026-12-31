package com.hopa.agent.decision.list

import com.hopa.agent.decision.Decision
import com.hopa.agent.decision.DecisionInput
import com.hopa.agent.decision.DecisionOutcome
import com.hopa.agent.decision.DecisionPolicy
import com.hopa.contracts.wire.Action
import com.hopa.contracts.wire.Observation
import com.hopa.contracts.wire.ObservationNode

/**
 * Deletes rows from any accessibility list that exposes a clickable Delete
 * control per row: either the extra copies of exact duplicate rows, or the
 * rows named after the colon of a delete goal. It scrolls the list until the
 * requested rows are found, taps their Delete control, confirms the dialog,
 * and ends the step once they are gone. The policy is driven by screen
 * structure, not a package name; every tap still goes through ActionExecutor.
 */
class ListDeleteDecisionPolicy : DecisionPolicy {
    override val name: String = "list-delete"

    private data class Task(val duplicates: Boolean, val targets: List<String>)

    private data class Row(
        val key: String,
        val texts: List<String>,
        val top: Int,
        val delete: ObservationNode,
    )

    private var plan: Task? = null
    private val remaining = mutableListOf<String>()
    private var armedTarget: String? = null
    private var duplicateArmed = false
    private var duplicateExtras = 0
    private var direction = "down"
    private var lastSignature = ""

    override suspend fun decide(input: DecisionInput): DecisionOutcome {
        val goal = input.context.taskGoal.ifBlank { input.context.goal }
        val active = plan ?: parseTask(goal)?.also {
            plan = it
            remaining += it.targets
        } ?: return noPath()
        val observation = input.observation ?: return noPath()

        val rows = parseRows(observation)
        if (armedTarget != null || duplicateArmed) {
            val confirm = confirmButton(observation)
            if (confirm != null && rows.isEmpty()) return confirmDelete(confirm)
        }
        if (rows.isEmpty()) return noPath()

        // Back on the list means the delete tap did not reach its dialog.
        armedTarget = null
        duplicateArmed = false
        val signature = rows.joinToString("\n") { it.key }
        if (signature == lastSignature) {
            if (active.duplicates || direction == "up") return noPath()
            direction = "up"
            return act(Action(kind = "ui.scroll", direction = direction, timeoutMs = 3000))
        }
        lastSignature = signature

        if (active.duplicates) {
            val seen = mutableSetOf<String>()
            val duplicate = rows.firstOrNull { !seen.add(it.key) }
            if (duplicate != null) {
                duplicateArmed = true
                duplicateExtras = rows.groupingBy { it.key }.eachCount()
                    .values
                    .sumOf { (it - 1).coerceAtLeast(0) }
                return act(tap(duplicate.delete))
            }
        } else {
            val pending = remaining.firstOrNull { target ->
                rows.any { row -> row.texts.any { it.equals(target, ignoreCase = true) } }
            }
            if (pending != null) {
                val row = rows.first { row -> row.texts.any { it.equals(pending, ignoreCase = true) } }
                armedTarget = pending
                return act(tap(row.delete))
            }
        }
        return act(Action(kind = "ui.scroll", direction = direction, timeoutMs = 3000))
    }

    private fun confirmDelete(confirm: ObservationNode): DecisionOutcome {
        val target = armedTarget
        if (duplicateArmed) {
            duplicateArmed = false
            val last = duplicateExtras <= 1
            duplicateExtras = 0
            return DecisionOutcome(
                Decision.Act(
                    tap(confirm),
                    then = if (last) {
                        "Deleted the extra duplicate rows; one of each unique row remains."
                    } else {
                        null
                    },
                ),
                policy = name,
            )
        }
        if (target != null) {
            remaining.removeAll { it.equals(target, ignoreCase = true) }
            armedTarget = null
            if (remaining.isEmpty()) {
                return DecisionOutcome(
                    Decision.Act(tap(confirm), then = "Deleted the requested rows."),
                    policy = name,
                )
            }
            return act(tap(confirm))
        }
        return act(Action(kind = "ui.back", timeoutMs = 3000))
    }

    private fun parseRows(observation: Observation): List<Row> {
        val flat = flatten(observation.tree)
        val rows = mutableListOf<Row>()
        for (item in flat) {
            if (!isDeleteControl(item.node)) continue
            var ancestor = item.parent
            while (ancestor != null) {
                val texts = collectTexts(ancestor.node)
                    .map { it.trim() }
                    .filter { it.isNotEmpty() && it != "$" && !it.equals("Delete", ignoreCase = true) }
                if (texts.size >= 2) {
                    val top = ancestor.node.bounds?.getOrNull(1)
                        ?: item.node.bounds?.getOrNull(1)
                        ?: 0
                    rows += Row(
                        key = texts.joinToString("|"),
                        texts = texts,
                        top = top,
                        delete = item.node,
                    )
                    break
                }
                ancestor = ancestor.parent
            }
        }
        return rows.sortedBy { it.top }
    }

    private fun isDeleteControl(node: ObservationNode): Boolean =
        node.clickable &&
            !node.text.equals("Delete", ignoreCase = true) &&
            (node.description.contains("delete", ignoreCase = true) ||
                node.id.contains("delete", ignoreCase = true))

    private fun confirmButton(observation: Observation): ObservationNode? {
        var found: ObservationNode? = null
        fun walk(node: ObservationNode) {
            val label = node.text.trim().lowercase()
            if (
                found == null && node.clickable &&
                label in setOf("confirm", "delete", "yes", "ok", "remove")
            ) {
                found = node
            }
            node.children.forEach(::walk)
        }
        walk(observation.tree)
        return found
    }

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

    private fun collectTexts(node: ObservationNode): List<String> {
        val out = mutableListOf<String>()
        fun walk(current: ObservationNode) {
            if (current.text.isNotBlank()) out += current.text
            current.children.forEach(::walk)
        }
        walk(node)
        return out
    }

    private fun act(action: Action): DecisionOutcome =
        DecisionOutcome(Decision.Act(action), policy = name)

    private fun noPath(): DecisionOutcome = DecisionOutcome(Decision.NoPath, policy = name)

    private fun tap(node: ObservationNode): Action {
        if (node.ref.isNotBlank()) {
            return Action(kind = "ui.tap", ref = node.ref, timeoutMs = 3000)
        }
        val bounds = node.bounds
        return if (bounds != null && bounds.size == 4) {
            Action(
                kind = "ui.tap",
                x = (bounds[0] + bounds[2]) / 2,
                y = (bounds[1] + bounds[3]) / 2,
                timeoutMs = 3000,
            )
        } else {
            Action(kind = "ui.tap", ref = node.ref, timeoutMs = 3000)
        }
    }

    private data class Flat(val node: ObservationNode, val parent: Flat?)

    companion object {
        /** True when this policy can own the goal (a named delete list or duplicate cleanup). */
        fun covers(goal: String): Boolean = parseTask(goal) != null

        private fun parseTask(goal: String): Task? {
            val lower = goal.lowercase()
            if (!lower.contains("delete")) return null
            if (Regex("""\bduplicates?\b""").containsMatchIn(lower)) {
                return Task(duplicates = true, targets = emptyList())
            }
            val deleteAt = lower.indexOf("delete")
            val colon = goal.indexOf(':', deleteAt)
            if (colon < 0) return null
            val names = goal.substring(colon + 1)
                .trim()
                .trimEnd('.')
                .split(',')
                .map { it.trim().removePrefix("and ").trim() }
                .filter { it.isNotEmpty() }
            return names.takeIf { it.isNotEmpty() }?.let { Task(duplicates = false, targets = it) }
        }
    }
}
