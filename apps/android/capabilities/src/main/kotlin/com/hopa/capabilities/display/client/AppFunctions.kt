package com.hopa.capabilities.display.client

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.longOrNull

/**
 * The helper answers `appfn <package>` with the platform's AppFunctions JSON.
 * The card walks the tree for `schemaName` values; the capability screen also
 * needs the callable id and the schema version, so it reads all three.
 */
object AppFunctions {
    fun names(json: String): List<String> = functions(json).map { it.name }.distinct()

    fun functions(json: String): List<DeclaredFunction> {
        val root = runCatching { Json.parseToJsonElement(json) }.getOrNull() ?: return emptyList()
        val found = mutableListOf<DeclaredFunction>()
        collect(root, found)
        return found.distinctBy { it.functionId.ifBlank { it.name } }
    }

    /**
     * The full callable id for what the model wrote. A model often sends the
     * schema name (`showStopwatch`) or a guessed `package#name`; the platform
     * only accepts the id the app published, so match those short forms against
     * the catalogue before calling. An unknown value is returned unchanged and
     * the app's own error explains it.
     */
    fun resolve(functions: List<DeclaredFunction>, ref: String): String {
        val wanted = ref.trim()
        if (wanted.isEmpty()) {
            return wanted
        }
        functions.firstOrNull { it.functionId == wanted }?.let { return it.functionId }
        val short = wanted.substringAfterLast('#').substringAfterLast('_')
        functions.firstOrNull {
            it.name.equals(wanted, ignoreCase = true) || it.name.equals(short, ignoreCase = true)
        }?.let { return it.functionId }
        functions.firstOrNull {
            it.functionId.endsWith("#$wanted") || it.functionId.endsWith("_$wanted")
        }?.let { return it.functionId }
        return wanted
    }

    /**
     * The functions to show for [goal], most relevant first.
     *
     * The prompt only has room for a few functions per app. When the person names
     * one ("call getAlarms"), it must survive that cut: a function whose name or
     * callable id contains a goal word comes before the rest. Ties keep the
     * platform order, so the result stays stable.
     */
    fun ranked(functions: List<DeclaredFunction>, goal: String, limit: Int): List<DeclaredFunction> {
        if (limit <= 0) {
            return emptyList()
        }
        val words = goal.lowercase()
            .split(Regex("[^a-z0-9]+"))
            .filter { it.length >= 4 }
        if (words.isEmpty()) {
            return functions.take(limit)
        }
        return functions
            .sortedByDescending { relevance(it, words) }
            .take(limit)
    }

    private fun relevance(function: DeclaredFunction, words: List<String>): Int {
        val name = function.name.lowercase()
        val id = function.functionId.lowercase()
        val short = id.substringAfterLast('#').substringAfterLast('.').substringAfterLast('/')
        var score = 0
        if (words.any { name.contains(it) || short.contains(it) }) {
            score += 3
        }
        if (function.category.isNotBlank()) {
            val category = function.category.lowercase()
            if (words.any { category.contains(it) || it.contains(category) }) {
                score += 1
            }
        }
        return score
    }

    private fun collect(element: JsonElement, out: MutableList<DeclaredFunction>) {
        when (element) {
            is JsonObject -> {
                val names = strings(element["schemaName"])
                if (names.isNotEmpty()) {
                    val id = strings(element["functionId"]).firstOrNull().orEmpty()
                    val category = strings(element["schemaCategory"]).firstOrNull().orEmpty()
                    val version = (element["schemaVersion"] as? JsonArray)
                        ?.firstOrNull()
                        ?.let { (it as? JsonPrimitive)?.longOrNull }
                        ?: 0L
                    val packageName = strings(element["packageName"]).firstOrNull().orEmpty()
                    names.forEach { name ->
                        out += DeclaredFunction(
                            packageName = packageName,
                            name = name,
                            functionId = id,
                            category = category,
                            version = version,
                        )
                    }
                } else {
                    element.values.forEach { collect(it, out) }
                }
            }

            is JsonArray -> element.forEach { collect(it, out) }
            else -> Unit
        }
    }

    private fun strings(element: JsonElement?): List<String> =
        (element as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
            ?.filter { it.isNotBlank() }
            .orEmpty()
}
