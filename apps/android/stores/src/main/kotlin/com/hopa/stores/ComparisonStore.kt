package com.hopa.stores

import com.hopa.contracts.turn.ComparisonRow
import com.hopa.contracts.turn.ComparisonRules
import kotlinx.serialization.json.Json
import java.io.File

/**
 * The last few comparisons on disk, newest first.
 *
 * Only the rows the model passed through [ComparisonRules] live here; the file
 * holds a source, title, price, link and timestamp, never a page body or a
 * session token.
 */
class ComparisonStore(
    private val file: File,
    private val now: () -> Long = System::currentTimeMillis,
    private val keep: Int = 5,
) {
    private val json = Json { ignoreUnknownKeys = true }

    fun save(goal: String, rows: List<ComparisonRow>): Comparison? {
        val cleaned = ComparisonRules.clean(rows)
        if (cleaned.isEmpty()) {
            return null
        }
        val comparison = Comparison(goal = goal, rows = cleaned, createdAt = now())
        val kept = (all().filterNot { it.goal == goal } + comparison).takeLast(keep)
        write(kept)
        return comparison
    }

    fun latest(): Comparison? = all().maxByOrNull { it.createdAt }

    fun clear() {
        write(emptyList())
    }

    private fun all(): List<Comparison> {
        if (!file.exists()) {
            return emptyList()
        }
        return runCatching { json.decodeFromString<List<Comparison>>(file.readText()) }
            .getOrDefault(emptyList())
    }

    fun count(): Int = all().size

    private fun write(comparisons: List<Comparison>) {
        runCatching {
            file.parentFile?.mkdirs()
            file.writeText(json.encodeToString(comparisons))
        }
    }
}
