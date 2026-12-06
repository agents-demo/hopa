package com.hopa.feature.car

/**
 * The narrow seam between the car screen and the phone side.
 *
 * This slice ships a deterministic demo source so the car flow can be built and
 * reviewed without a POI provider. A later slice replaces [DemoCarGateway] with
 * a phone-backed implementation; the screens only see this interface.
 */
interface CarGateway {
    fun trip(): CarTrip

    fun places(kind: PlaceKind): List<CarPlace>

    /** Create a phone handoff for a task the car must not execute itself. */
    fun handOff(task: String, place: CarPlace? = null): CarHandoff
}
