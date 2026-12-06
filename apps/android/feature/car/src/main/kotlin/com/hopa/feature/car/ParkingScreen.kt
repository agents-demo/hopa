package com.hopa.feature.car

import androidx.car.app.CarContext
import androidx.car.app.Screen
import androidx.car.app.model.Action
import androidx.car.app.model.CarLocation
import androidx.car.app.model.ItemList
import androidx.car.app.model.Place
import androidx.car.app.model.PlaceListMapTemplate
import androidx.car.app.model.PlaceMarker
import androidx.car.app.model.Row
import androidx.car.app.model.Template

/** Parking or charging near the real destination, on the host's map. */
class ParkingScreen(
    carContext: CarContext,
    private val gateway: CarGateway,
    private val kind: PlaceKind,
) : Screen(carContext) {
    override fun onGetTemplate(): Template = when (val snapshot = gateway.snapshot) {
        is CarSnapshot.Loading -> {
            gateway.refresh { invalidate() }
            loading()
        }

        is CarSnapshot.NeedsPermissions -> CarScreens.message(
            carContext,
            title = "HOPA needs calendar and location before it can find places nearby.",
            icon = R.drawable.ic_car_calendar,
            headerAction = Action.BACK,
            actions = listOf(
                Action.Builder()
                    .setTitle("Allow")
                    .setOnClickListener { requestPermissions() }
                    .build(),
                openPhoneAction(),
            ),
        )

        is CarSnapshot.Failure -> CarScreens.message(
            carContext,
            title = snapshot.message,
            icon = R.drawable.ic_car_warning,
            headerAction = Action.BACK,
            actions = listOf(
                Action.Builder()
                    .setTitle("Try again")
                    .setOnClickListener { gateway.refresh { invalidate() } }
                    .build(),
                openPhoneAction(),
            ),
        )

        is CarSnapshot.Ready -> {
            val trip = snapshot.trip
            val places = snapshot.places(kind)
            when {
                trip == null -> CarScreens.message(
                    carContext,
                    title = "No upcoming event, so there is no destination to search around.",
                    icon = R.drawable.ic_car_calendar,
                    headerAction = Action.BACK,
                )

                places.isEmpty() -> CarScreens.message(
                    carContext,
                    title = snapshot.notice ?: "No places found nearby.",
                    icon = R.drawable.ic_car_warning,
                    headerAction = Action.BACK,
                    actions = listOf(openPhoneAction()),
                )

                else -> list(trip, places)
            }
        }
    }

    private fun loading(): Template = PlaceListMapTemplate.Builder()
        .setTitle(title())
        .setHeaderAction(Action.BACK)
        .setItemList(ItemList.Builder().build())
        .setLoading(true)
        .build()

    private fun list(trip: CarTrip, places: List<CarPlace>): Template {
        val items = ItemList.Builder()
        places.forEach { place ->
            items.addItem(
                Row.Builder()
                    .setTitle(place.title)
                    .addText(if (place.demo) "Demo · ${place.subtitle}" else place.subtitle)
                    .addText(
                        CarBrand.accentSlice(
                            "${place.price} · ${place.detail}",
                            0,
                            place.price.length,
                        ),
                    )
                    .setImage(icon())
                    .setBrowsable(true)
                    .setOnClickListener {
                        screenManager.push(PlaceDetailsScreen(carContext, gateway, place))
                    }
                    .build(),
            )
        }
        if (places.any { !it.demo }) {
            items.addItem(
                Row.Builder()
                    .setTitle("Data © OpenStreetMap contributors")
                    .addText("ODbL · price at entrance · availability unknown")
                    .build(),
            )
        }
        val anchor = Place.Builder(CarLocation.create(trip.latitude, trip.longitude))
            .setMarker(
                PlaceMarker.Builder()
                    .setIcon(
                        CarBrand.icon(
                            carContext,
                            R.drawable.ic_car_navigation,
                            CarBrand.accent,
                        ),
                        PlaceMarker.TYPE_ICON,
                    )
                    .build(),
            )
            .build()
        return PlaceListMapTemplate.Builder()
            .setTitle(title())
            .setHeaderAction(Action.BACK)
            .setItemList(items.build())
            .setAnchor(anchor)
            .setCurrentLocationEnabled(true)
            .build()
    }

    private fun title(): String = when (kind) {
        PlaceKind.PARKING -> "Parking near the destination"
        PlaceKind.CHARGING -> "Charging near the destination"
    }

    private fun icon() = when (kind) {
        PlaceKind.PARKING -> CarBrand.icon(carContext, R.drawable.ic_car_parking, CarBrand.accent)
        PlaceKind.CHARGING -> CarBrand.icon(carContext, R.drawable.ic_car_charging, CarBrand.live)
    }

    private fun requestPermissions() {
        carContext.requestPermissions(CarPermissions.required) { _, _ ->
            gateway.refresh { invalidate() }
        }
    }

    private fun openPhoneAction(): Action = Action.Builder()
        .setTitle("Open HOPA on phone")
        .setOnClickListener {
            val handoff = gateway.handOff("Find ${kind.name.lowercase()} near the destination")
            val sent = CarHandoffCenter(carContext).send(handoff)
            screenManager.push(
                HandoffScreen(
                    carContext,
                    headline = if (sent) "Sent to the phone" else "Open HOPA on the phone",
                    detail = if (sent) {
                        "Finish the search there; the car did not invent a result."
                    } else {
                        "Allow notifications for HOPA, then tap again."
                    },
                ),
            )
        }
        .build()
}
