package com.hopa.feature.car

/** What one Overpass request produced, split by category. */
data class OverpassResult(
    val parking: List<CarPlace>,
    val charging: List<CarPlace>,
)
