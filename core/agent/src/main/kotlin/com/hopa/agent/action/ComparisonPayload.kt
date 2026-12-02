package com.hopa.agent.action

import com.hopa.contracts.turn.ComparisonRow
import com.hopa.contracts.turn.ComparisonRules
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull

/**
 * The rows a `compare.show` step carries.
 *
 * The model writes one JSON object with a `rows` array; every row needs a
 * source, title, price, currency, an http(s) url and a capture time. Invalid
 * rows are dropped through [ComparisonRules], so the table never shows an
 * invented price or a non-web link. A missing time becomes the current time.
 */
object ComparisonPayload {
    fun parse(text: String, now: Long = System.currentTimeMillis()): List<ComparisonRow> {
        val root = runCatching { Json.parseToJsonElement(text) as? JsonObject }.getOrNull()
            ?: return emptyList()
        val array = root["rows"] as? JsonArray ?: return emptyList()
        val rows = array.mapNotNull { element ->
            val row = element as? JsonObject ?: return@mapNotNull null
            ComparisonRow(
                source = row.string("source"),
                title = row.string("title"),
                price = row.double("price") ?: return@mapNotNull null,
                currency = row.string("currency"),
                availability = row.string("availability"),
                url = row.string("url"),
                capturedAt = row.long("capturedAt") ?: now,
            )
        }
        return ComparisonRules.clean(rows)
    }

    private fun JsonObject.string(key: String): String =
        runCatching { this[key]?.jsonPrimitive?.content.orEmpty() }.getOrDefault("")

    private fun JsonObject.double(key: String): Double? =
        runCatching { this[key]?.jsonPrimitive?.doubleOrNull }.getOrNull()

    private fun JsonObject.long(key: String): Long? = runCatching { this[key]?.jsonPrimitive?.longOrNull }.getOrNull()
}
