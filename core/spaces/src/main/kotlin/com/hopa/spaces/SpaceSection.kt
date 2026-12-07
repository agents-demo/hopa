package com.hopa.spaces

/** One sticky group: "Today", "Pinned" and so on. A null label means no header. */
data class SpaceSection(
    val label: String?,
    val spaces: List<SpaceSummary>,
)
