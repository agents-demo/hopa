package com.hopa.feature.car

import java.util.concurrent.atomic.AtomicLong

/** Deterministic data for the end-to-end prototype; the real source is slice 5. */
class DemoCarGateway : CarGateway {
    private val counter = AtomicLong(0)

    override fun trip(): CarTrip = CarTrip(
        title = "10:30 · Design review",
        detail = "18 min · 6.2 km · arrive 10:24",
        eta = "18 min",
        destination = "Azrieli Center",
        latitude = 32.073_100,
        longitude = 34.792_500,
    )

    override fun places(kind: PlaceKind): List<CarPlace> = when (kind) {
        PlaceKind.PARKING -> listOf(
            CarPlace(
                id = "khan",
                kind = kind,
                title = "Khan Parking",
                subtitle = "4 min walk · 0.3 km from destination",
                price = "NIS 18/hr",
                detail = "12 spots · covered · 24/7",
                latitude = 32.071_900,
                longitude = 34.790_100,
            ),
            CarPlace(
                id = "azrieli",
                kind = kind,
                title = "Azrieli Mall",
                subtitle = "6 min walk · 0.5 km from destination",
                price = "NIS 22/hr",
                detail = "Covered · EV charging",
                latitude = 32.074_200,
                longitude = 34.792_900,
            ),
            CarPlace(
                id = "rothschild",
                kind = kind,
                title = "Rothschild Lot",
                subtitle = "8 min walk · 0.7 km from destination",
                price = "NIS 14/hr",
                detail = "4 spots · open air",
                latitude = 32.069_800,
                longitude = 34.787_600,
            ),
        )

        PlaceKind.CHARGING -> listOf(
            CarPlace(
                id = "azrieli-fast",
                kind = kind,
                title = "Azrieli Fast Charge",
                subtitle = "2 min walk · 0.2 km from destination",
                price = "NIS 2.10/kWh",
                detail = "150 kW · 4 stalls · available",
                latitude = 32.074_600,
                longitude = 34.793_200,
            ),
            CarPlace(
                id = "sarona-charge",
                kind = kind,
                title = "Sarona Charge Point",
                subtitle = "7 min walk · 0.6 km from destination",
                price = "NIS 1.85/kWh",
                detail = "50 kW · 2 stalls · one free",
                latitude = 32.071_500,
                longitude = 34.786_900,
            ),
        )
    }

    override fun handOff(task: String, place: CarPlace?): CarHandoff {
        require(CarPolicy.canHandOff(task)) { "payment or checkout stays on the phone" }
        return CarHandoff(
            id = "handoff-${counter.incrementAndGet()}",
            task = task,
            place = place,
            createdAt = System.currentTimeMillis(),
        )
    }
}
