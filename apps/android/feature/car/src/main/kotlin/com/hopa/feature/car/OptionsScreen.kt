package com.hopa.feature.car

import androidx.car.app.CarContext
import androidx.car.app.Screen
import androidx.car.app.model.Action
import androidx.car.app.model.ItemList
import androidx.car.app.model.ListTemplate
import androidx.car.app.model.Row
import androidx.car.app.model.Template

/** The alternatives behind the concierge card: parking, charging, voice, message. */
class OptionsScreen(
    carContext: CarContext,
    private val gateway: CarGateway,
) : Screen(carContext) {
    override fun onGetTemplate(): Template {
        val snapshot = gateway.snapshot as? CarSnapshot.Ready
        val trip = snapshot?.trip
        val destination = trip?.destination ?: "your destination"
        val parkingCount = snapshot?.parking?.size ?: 0
        val chargingCount = snapshot?.charging?.size ?: 0
        val liveLabel = if (snapshot == null) "Checking live data…" else "real POI data"

        val list = ItemList.Builder()
            .addItem(
                Row.Builder()
                    .setTitle("Parking near $destination")
                    .addText("$parkingCount options · $liveLabel")
                    .setImage(
                        CarBrand.icon(
                            carContext,
                            R.drawable.ic_car_parking,
                            CarBrand.accent,
                        ),
                    )
                    .setBrowsable(true)
                    .setOnClickListener {
                        screenManager.push(ParkingScreen(carContext, gateway, PlaceKind.PARKING))
                    }
                    .build(),
            )
            .addItem(
                Row.Builder()
                    .setTitle("Charging on the route")
                    .addText("$chargingCount chargers · $liveLabel")
                    .setImage(
                        CarBrand.icon(
                            carContext,
                            R.drawable.ic_car_charging,
                            CarBrand.live,
                        ),
                    )
                    .setBrowsable(true)
                    .setOnClickListener {
                        screenManager.push(ParkingScreen(carContext, gateway, PlaceKind.CHARGING))
                    }
                    .build(),
            )
            .addItem(
                Row.Builder()
                    .setTitle("Ask HOPA")
                    .addText("Finish the request on your phone")
                    .setImage(
                        CarBrand.icon(
                            carContext,
                            R.drawable.ic_car_mic,
                            CarBrand.accent,
                        ),
                    )
                    .setOnClickListener { handOff("Ask HOPA for help with this trip") }
                    .build(),
            )
            .addItem(
                Row.Builder()
                    .setTitle("I'm running late")
                    .addText("Draft the message on your phone")
                    .setOnClickListener { handOff("Draft a message that I am 15 minutes late") }
                    .build(),
            )
            .apply {
                if (trip != null) {
                    addItem(
                        Row.Builder()
                            .setTitle("Navigate to $destination")
                            .addText("Hand off to the car's navigation")
                            .setImage(
                                CarBrand.icon(
                                    carContext,
                                    R.drawable.ic_car_navigation,
                                    CarBrand.accent,
                                ),
                            )
                            .setOnClickListener { navigate(trip) }
                            .build(),
                    )
                }
            }
            .build()

        return ListTemplate.Builder()
            .setTitle("HOPA · other options")
            .setHeaderAction(Action.BACK)
            .setSingleList(list)
            .build()
    }

    private fun navigate(trip: CarTrip) {
        if (!CarNavigation.start(carContext, trip)) {
            screenManager.push(
                HandoffScreen(
                    carContext,
                    headline = "Navigation is not available here",
                    detail = "Open Google Maps on the phone, or ask HOPA to navigate.",
                ),
            )
        }
    }

    private fun handOff(task: String) {
        val handoff = gateway.handOff(task)
        val sent = CarHandoffCenter(carContext).send(handoff)
        screenManager.push(
            HandoffScreen(
                carContext,
                headline = if (sent) "Sent to the phone" else "Open HOPA on the phone",
                detail = if (sent) {
                    "Finish “$task” there; nothing was sent from the car."
                } else {
                    "Allow notifications for HOPA, then try again."
                },
            ),
        )
    }
}
