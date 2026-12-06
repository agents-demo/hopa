package com.hopa.feature.car

import android.content.Intent
import android.net.Uri
import androidx.car.app.CarContext
import androidx.car.app.Screen
import androidx.car.app.model.Action
import androidx.car.app.model.ItemList
import androidx.car.app.model.ListTemplate
import androidx.car.app.model.Row
import androidx.car.app.model.Template

/**
 * The first screen: next trip, then the four actions that are safe in a car.
 *
 * The screen never reads a phone screen or a notification. It asks the narrow
 * [CarGateway] for the trip and offers a handoff for anything complex.
 */
class HomeScreen(
    carContext: CarContext,
    private val gateway: CarGateway,
) : Screen(carContext) {
    override fun onGetTemplate(): Template {
        val trip = gateway.trip()
        val list = ItemList.Builder()
            .addItem(
                Row.Builder()
                    .setTitle("Parking near ${trip.destination}")
                    .addText("3 options · from NIS 14/hr")
                    .setBrowsable(true)
                    .setOnClickListener { openPlaces(PlaceKind.PARKING) }
                    .build(),
            )
            .addItem(
                Row.Builder()
                    .setTitle("Charging on the route")
                    .addText("2 fast chargers · from NIS 1.85/kWh")
                    .setBrowsable(true)
                    .setOnClickListener { openPlaces(PlaceKind.CHARGING) }
                    .build(),
            )
            .addItem(
                Row.Builder()
                    .setTitle("Navigate to ${trip.destination}")
                    .addText("${trip.eta} · hand off to the car's navigation")
                    .setOnClickListener { navigate(trip) }
                    .build(),
            )
            .addItem(
                Row.Builder()
                    .setTitle("I'm running late")
                    .addText("Draft the message on your phone")
                    .setOnClickListener { handOff("Draft a message that I am 15 minutes late") }
                    .build(),
            )
            .build()

        return ListTemplate.Builder()
            .setTitle("HOPA Drive · ${trip.title}")
            .setHeaderAction(Action.APP_ICON)
            .setSingleList(list)
            .build()
    }

    private fun openPlaces(kind: PlaceKind) {
        screenManager.push(ParkingScreen(carContext, gateway, kind))
    }

    private fun navigate(trip: CarTrip) {
        val intent = Intent(
            CarContext.ACTION_NAVIGATE,
            Uri.parse("geo:${trip.latitude},${trip.longitude}"),
        )
        runCatching { carContext.startCarApp(intent) }
            .onFailure {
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
                    "Finish the message there; nothing was sent from the car."
                } else {
                    "Allow notifications for HOPA, then try again."
                },
            ),
        )
    }
}
