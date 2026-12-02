package com.hopa.contracts.turn

/**
 * What a comparison may carry.
 *
 * A row without a source, a title, a non-negative price or an http(s) link is
 * dropped: the table is a reading aid, never a purchase surface. Prices from
 * different currencies are kept as they came; the table never converts them.
 */
object ComparisonRules {
    const val MAX_ROWS = 20

    fun valid(row: ComparisonRow): Boolean {
        if (row.source.isBlank() || row.title.isBlank() || row.currency.isBlank()) {
            return false
        }
        if (!row.price.isFinite() || row.price < 0) {
            return false
        }
        val url = row.url.trim()
        return url.startsWith("https://", ignoreCase = true) ||
            url.startsWith("http://", ignoreCase = true)
    }

    fun clean(rows: List<ComparisonRow>): List<ComparisonRow> = rows.filter(::valid)
        .distinctBy { it.source.lowercase() to it.title.lowercase() to it.url }
        .take(MAX_ROWS)
}
