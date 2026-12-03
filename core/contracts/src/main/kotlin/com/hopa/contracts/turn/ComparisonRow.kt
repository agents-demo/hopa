package com.hopa.contracts.turn

import kotlinx.serialization.Serializable

/** One source's offer, as the comparison table shows it. */
@Serializable
data class ComparisonRow(
    val source: String,
    val title: String,
    val price: Double,
    val currency: String,
    val availability: String = "",
    val url: String,
    val capturedAt: Long,
)
