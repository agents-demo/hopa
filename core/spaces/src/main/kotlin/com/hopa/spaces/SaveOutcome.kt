package com.hopa.spaces

/** The saved Space and, when the 50-Space cap forced it, the title removed. */
data class SaveOutcome(
    val summary: SpaceSummary,
    val evictedTitle: String? = null,
)
