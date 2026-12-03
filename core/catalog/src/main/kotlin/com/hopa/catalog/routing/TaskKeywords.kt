package com.hopa.catalog.routing

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * The keyword book behind [TaskClass], kept in a resource so the Kotlin source
 * stays English while the product still recognizes the languages people speak.
 */
@Serializable
private data class TaskKeywordFile(
    val version: Int = 1,
    val keywords: Map<String, List<String>> = emptyMap(),
)

internal object TaskKeywords {
    private const val RESOURCE = "/com/hopa/catalog/routing/task-keywords.json"

    private val book: Map<String, List<String>> by lazy { load() }

    operator fun get(task: String): List<String> = book[task].orEmpty()

    private fun load(): Map<String, List<String>> {
        val stream = TaskKeywords::class.java.getResourceAsStream(RESOURCE) ?: return emptyMap()
        return runCatching {
            stream.use {
                Json { ignoreUnknownKeys = true }
                    .decodeFromString<TaskKeywordFile>(it.readBytes().decodeToString())
                    .keywords
            }
        }.getOrDefault(emptyMap())
    }
}
