package com.hopa.feature.car

/** The next thing on the person's calendar, reduced to what the car needs. */
data class CarTrip(
    val title: String,
    val detail: String,
    val eta: String,
    val destination: String,
    val latitude: Double,
    val longitude: Double,
)

enum class PlaceKind {
    PARKING,
    CHARGING,
}

/** One parking or charging option. The car never receives a raw provider payload. */
data class CarPlace(
    val id: String,
    val kind: PlaceKind,
    val title: String,
    val subtitle: String,
    val price: String,
    val detail: String,
    val latitude: Double,
    val longitude: Double,
)

/** A task the phone will finish; the car only shows that the handoff was made. */
data class CarHandoff(
    val id: String,
    val task: String,
    val place: CarPlace?,
    val createdAt: Long,
)
