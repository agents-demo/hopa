package com.hopa.spaces

import kotlinx.serialization.Serializable

/**
 * The library reads this without loading the HTML.
 *
 * [schema] is 0 for Spaces written before kind/pin/lastOpenedAt existed; the
 * store upgrades them in place on first read and writes [SCHEMA].
 */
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
    val kind: SpaceKind = SpaceKind.TOOL,
    val pinned: Boolean = false,
    val lastOpenedAt: Long? = null,
    /** True once a person moved it between Games and Tools; migrations keep it. */
    val kindManual: Boolean = false,
    val schema: Int = 0,
) {
    companion object {
        const val SCHEMA = 4
    }
}
