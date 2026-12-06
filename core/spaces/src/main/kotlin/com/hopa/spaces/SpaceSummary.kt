package com.hopa.spaces

import kotlinx.serialization.Serializable

/** The library reads this without loading the HTML. */
@Serializable
data class SpaceSummary(
    val id: String,
    val title: String,
    val prompt: String = "",
    val createdAt: Long,
    val updatedAt: Long,
    val version: Int,
    val sizeBytes: Long = 0,
    val glyph: String = "",
)
