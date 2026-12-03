package com.hopa.stores

import kotlinx.serialization.Serializable

/** The latest comparison: read-only, with a timestamp on every row. */
@Serializable
data class Comparison(
    val goal: String = "",
    val rows: List<com.hopa.contracts.turn.ComparisonRow> = emptyList(),
    val createdAt: Long,
)
