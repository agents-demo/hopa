package com.hopa.feature.car

/** The next thing on the person's calendar, reduced to what the car needs. */
data class CarTrip(
    val title: String,
    val detail: String,
    val eta: String,
    val destination: String,
    val latitude: Double,
    val longitude: Double,
    /** True until the phone-backed source replaces the prototype data. */
    val demo: Boolean = false,
    /** A free-form destination for hosts that cannot use coordinates. */
    val geoQuery: String? = null,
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
    /** True when the price and availability are prototype values, not live data. */
    val demo: Boolean = false,
    /** What the provider can honestly say about free spaces. */
    val availability: String = "Availability unknown",
)

/** A task the phone will finish; the car only shows that the handoff was made. */
data class CarHandoff(
    val id: String,
    val task: String,
    val place: CarPlace?,
    val createdAt: Long,
)

/** A snapshot of everything the car screen may show. */
sealed interface CarSnapshot {
    data object Loading : CarSnapshot

    data class NeedsPermissions(val permissions: List<String>) : CarSnapshot

    data class Failure(val message: String) : CarSnapshot

    data class Ready(
        val trip: CarTrip?,
        val parking: List<CarPlace>,
        val charging: List<CarPlace>,
        val notice: String? = null,
    ) : CarSnapshot {
        fun places(kind: PlaceKind): List<CarPlace> = when (kind) {
            PlaceKind.PARKING -> parking
            PlaceKind.CHARGING -> charging
        }
    }
}
