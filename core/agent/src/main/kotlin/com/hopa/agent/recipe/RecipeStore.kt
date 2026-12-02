package com.hopa.agent.recipe

import com.hopa.contracts.wire.Action
import java.io.File

/**
 * Recipes on disk: goal, the actions that worked and what the run answered.
 * Replaying a recipe is the cheap path - no model, no tokens, the same taps.
 *
 * A line is versioned. `v3` adds the summary, one result per step and the app
 * versions that worked; `v2` lines (hashes and anchors) and the oldest lines
 * still read, so an update never loses what the person already had.
 */
class RecipeStore(file: File) {
    private val file = file
    private val separator = "\u001f"

    fun save(
        goal: String,
        steps: List<Action>,
        anchors: List<String> = emptyList(),
        screenHash: String = "",
        endHash: String = "",
        summary: String = "",
        results: List<String> = emptyList(),
        versions: Map<String, String> = emptyMap(),
    ) {
        if (goal.isBlank() || steps.isEmpty()) {
            return
        }
        val existing = all().filterNot { normalise(it.goal) == normalise(goal) }
        val lines = (
            existing.takeLast(MAX) +
                Recipe(
                    goal = goal,
                    steps = steps,
                    at = System.currentTimeMillis(),
                    anchors = anchors,
                    screenHash = screenHash,
                    endHash = endHash,
                    summary = summary,
                    results = results,
                    versions = versions,
                )
            )
            .map(::encode)
        runCatching { file.writeText(lines.joinToString("\n") + "\n") }
    }

    fun find(goal: String): Recipe? = all().firstOrNull { normalise(it.goal) == normalise(goal) }

    fun all(): List<Recipe> {
        if (!file.exists()) {
            return emptyList()
        }
        return runCatching {
            file.readLines().mapNotNull(::decode)
        }.getOrDefault(emptyList())
    }

    fun delete(goal: String) {
        val remaining = all().filterNot { normalise(it.goal) == normalise(goal) }
        runCatching {
            file.writeText(remaining.joinToString("\n") + if (remaining.isEmpty()) "" else "\n")
        }
    }

    fun clear() {
        runCatching { file.delete() }
    }

    private fun normalise(value: String): String = value.lowercase().replace(Regex("\\s+"), " ").trim()

    private fun encode(recipe: Recipe): String {
        val versions = recipe.versions.entries.joinToString(PAIR) { "${it.key}=${it.value}" }
        val results = recipe.results.joinToString(PAIR)
        val headers = listOf(
            VERSION,
            recipe.at.toString(),
            clean(recipe.goal),
            recipe.screenHash,
            recipe.endHash,
            clean(recipe.summary),
            versions,
            results,
        )
        val steps = recipe.steps.mapIndexed { index, action ->
            listOf(
                action.kind,
                action.app.orEmpty(),
                action.ref.orEmpty(),
                action.text.orEmpty(),
                action.url.orEmpty(),
                action.x?.toString().orEmpty(),
                action.y?.toString().orEmpty(),
                action.toX?.toString().orEmpty(),
                action.toY?.toString().orEmpty(),
                action.timeoutMs.toString(),
                recipe.anchorAt(index),
            ).joinToString(separator)
        }
        return headers.joinToString(separator) + separator + steps.joinToString(ACTION_SEP)
    }

    private fun decode(line: String): Recipe? {
        val parts = line.split(separator)
        return when (parts.firstOrNull()) {
            VERSION -> decodeV3(parts.drop(1))
            VERSION_2 -> decodeV2(parts.drop(1), versioned = true)
            else -> decodeV2(parts, versioned = false)
        }
    }

    private fun decodeV3(parts: List<String>): Recipe? {
        if (parts.size < 7) {
            return null
        }
        val at = parts[0].toLongOrNull() ?: return null
        val versions = parts[5].split(PAIR)
            .filter { it.isNotBlank() }
            .mapNotNull { entry ->
                val split = entry.indexOf('=')
                if (split <= 0) {
                    null
                } else {
                    entry.substring(0, split) to entry.substring(split + 1)
                }
            }
            .toMap()
        val results = parts[6].split(PAIR).filter { it.isNotBlank() }
        val steps = parts.drop(7).joinToString(separator)
            .split(ACTION_SEP)
            .mapNotNull(::decodeStep)
        if (steps.isEmpty()) {
            return null
        }
        return Recipe(
            goal = parts[1],
            steps = steps.map { it.first },
            at = at,
            anchors = steps.map { it.second },
            screenHash = parts[2],
            endHash = parts[3],
            summary = parts[4],
            results = results,
            versions = versions,
            revision = 3,
        )
    }

    private fun decodeV2(parts: List<String>, versioned: Boolean): Recipe? {
        if (parts.size < 3) {
            return null
        }
        val at = parts[0].toLongOrNull() ?: return null
        val goal = parts[1]
        // Two older shapes: hashes but no anchors, and steps straight after the goal.
        val hasHashes = versioned || (parts.size >= 5 && parts[2].startsWith(HASH_PREFIX))
        val screenHash = if (hasHashes) parts[2] else ""
        val endHash = if (hasHashes) parts.getOrNull(3).orEmpty() else ""
        val steps = parts.drop(if (hasHashes) 4 else 2).joinToString(separator)
            .split(ACTION_SEP)
            .mapNotNull(::decodeStep)
        if (steps.isEmpty()) {
            return null
        }
        return Recipe(
            goal = goal,
            steps = steps.map { it.first },
            at = at,
            anchors = steps.map { it.second },
            screenHash = screenHash,
            endHash = endHash,
            revision = if (versioned) 2 else 1,
        )
    }

    private fun decodeStep(raw: String): Pair<Action, String>? {
        val f = raw.split(separator)
        if (f.size < 10) {
            return null
        }
        return Action(
            kind = f[0],
            app = f[1].ifBlank { null },
            ref = f[2].ifBlank { null },
            text = f[3].ifBlank { null },
            url = f[4].ifBlank { null },
            x = f[5].toIntOrNull(),
            y = f[6].toIntOrNull(),
            toX = f[7].toIntOrNull(),
            toY = f[8].toIntOrNull(),
            timeoutMs = f[9].toIntOrNull() ?: 3000,
        ) to f.getOrNull(10).orEmpty()
    }

    private fun clean(value: String): String = value
        .replace('\n', ' ')
        .replace(separator, " ")
        .replace(ACTION_SEP, " ")
        .replace(PAIR, " ")

    private companion object {
        const val MAX = 30
        const val ACTION_SEP = "\u001e"
        const val PAIR = "\u001d"
        const val HASH_PREFIX = "sha256:"
        const val VERSION = "v3"
        const val VERSION_2 = "v2"
    }
}
