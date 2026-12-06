package com.hopa.feature.car

import androidx.car.app.CarContext
import androidx.car.app.Screen
import androidx.car.app.model.Action
import androidx.car.app.model.Pane
import androidx.car.app.model.PaneTemplate
import androidx.car.app.model.Row
import androidx.car.app.model.Template

/** One place, two phone-side actions; the car does not book or pay. */
class PlaceDetailsScreen(
    carContext: CarContext,
    private val gateway: CarGateway,
    private val place: CarPlace,
) : Screen(carContext) {
    override fun onGetTemplate(): Template {
        val pane = Pane.Builder()
            .addRow(
                Row.Builder()
                    .setTitle(place.subtitle)
                    .addText("${place.price} · ${place.detail}")
                    .build(),
            )
            .addAction(
                Action.Builder()
                    .setTitle("Reserve on phone")
                    .setOnClickListener { handOff("Reserve ${place.title}") }
                    .build(),
            )
            .addAction(
                Action.Builder()
                    .setTitle("Remember this spot")
                    .setOnClickListener { handOff("Remember ${place.title}") }
                    .build(),
            )
            .build()
        return PaneTemplate.Builder(pane)
            .setTitle(place.title)
            .setHeaderAction(Action.BACK)
            .build()
    }

    private fun handOff(task: String) {
        val handoff = gateway.handOff(task, place)
        val sent = CarHandoffCenter(carContext).send(handoff)
        screenManager.push(
            HandoffScreen(
                carContext,
                headline = if (sent) "Sent to the phone" else "Open HOPA on the phone",
                detail = if (sent) {
                    "Finish “$task” there; the car did not place a booking."
                } else {
                    "Allow notifications for HOPA, then try again."
                },
            ),
        )
    }
}
