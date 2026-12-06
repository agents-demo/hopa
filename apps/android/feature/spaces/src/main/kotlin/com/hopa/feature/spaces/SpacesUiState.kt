package com.hopa.feature.spaces

import com.hopa.spaces.SpaceStage
import com.hopa.spaces.SpaceSummary

/** The library state; the runner has its own small state. */
data class SpacesUiState(
    val spaces: List<SpaceSummary> = emptyList(),
    val loading: Boolean = true,
    val building: Boolean = false,
    val stage: SpaceStage? = null,
    val error: String? = null,
    val notice: String? = null,
)
