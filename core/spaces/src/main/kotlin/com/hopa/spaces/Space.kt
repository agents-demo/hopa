package com.hopa.spaces

import kotlinx.serialization.Serializable

/** One generated mini-app. The HTML is the whole artifact. */
@Serializable
data class Space(
    val id: String,
    val title: String,
    val prompt: String,
    val html: String,
    val createdAt: Long,
    val updatedAt: Long,
    val version: Int,
    val glyph: String = "",
    val kind: SpaceKind = SpaceKind.TOOL,
    val pinned: Boolean = false,
    val lastOpenedAt: Long? = null,
    val kindManual: Boolean = false,
) {
    fun summary(): SpaceSummary = SpaceSummary(
        id = id,
        title = title,
        prompt = prompt,
        createdAt = createdAt,
        updatedAt = updatedAt,
        version = version,
        sizeBytes = html.toByteArray(Charsets.UTF_8).size.toLong(),
        glyph = glyph,
        kind = kind,
        pinned = pinned,
        lastOpenedAt = lastOpenedAt,
        kindManual = kindManual,
        schema = SpaceSummary.SCHEMA,
    )
}
