package com.hopa.feature.car

import androidx.car.app.CarContext
import androidx.car.app.Screen
import androidx.car.app.model.Action
import androidx.car.app.model.Pane
import androidx.car.app.model.PaneTemplate
import androidx.car.app.model.Row
import androidx.car.app.model.Template

/**
 * The concierge home: the next real calendar event, one real parking pick and
 * two actions. Loading, permission and failure states are branded too; nothing
 * is invented while the live source is missing.
 */
class HomeScreen(
    carContext: CarContext,
    private val gateway: CarGateway,
) : Screen(carContext) {
    override fun onGetTemplate(): Template = when (val snapshot = gateway.snapshot) {
        is CarSnapshot.Loading -> {
            gateway.refresh { invalidate() }
            CarScreens.message(
                carContext,
                title = "HOPA is checking your next trip…",
                loading = true,
            )
        }

        is CarSnapshot.NeedsPermissions -> CarScreens.message(
            carContext,
            title = "HOPA needs your calendar and location to show the next trip.",
            icon = R.drawable.ic_car_calendar,
            actions = listOf(
                Action.Builder()
                    .setTitle("Allow")
                    .setOnClickListener { requestPermissions() }
                    .build(),
                openPhoneAction("Allow calendar and location in HOPA"),
            ),
        )

        is CarSnapshot.Failure -> CarScreens.message(
            carContext,
            title = snapshot.message,
            icon = R.drawable.ic_car_warning,
            actions = listOf(
                Action.Builder()
                    .setTitle("Try again")
                    .setOnClickListener { gateway.refresh { invalidate() } }
                    .build(),
                openPhoneAction("Open HOPA to check the trip"),
            ),
        )

        is CarSnapshot.Ready -> if (snapshot.trip == null) {
            noEvent()
        } else {
            home(snapshot)
        }
    }

    private fun home(snapshot: CarSnapshot.Ready): Template {
        val trip = snapshot.trip ?: return noEvent()
        val parking = snapshot.parking.firstOrNull()
        val etaLine = "${trip.title} — ${trip.eta}."
        val etaStart = etaLine.indexOf(trip.eta)
        val pane = Pane.Builder()
            .addRow(
                Row.Builder()
                    .setTitle("HOPA")
                    .addText(
                        CarBrand.accentSlice(
                            etaLine,
                            etaStart,
                            etaStart + trip.eta.length,
                        ),
                    )
                    .addText(
                        parking?.let { "I found ${it.title}, ${it.subtitle}." }
                            ?: (snapshot.notice ?: "I couldn't find parking nearby."),
                    )
                    .setImage(CarBrand.mascot(carContext))
                    .addAction(
                        Action.Builder()
                            .setTitle("Ask HOPA")
                            .setIcon(
                                CarBrand.icon(
                                    carContext,
                                    R.drawable.ic_car_mic,
                                    CarBrand.accent,
                                ),
                            )
                            .setOnClickListener { askHopa(trip) }
                            .build(),
                    )
                    .build(),
            )
            .apply {
                if (parking != null) {
                    addRow(
                        Row.Builder()
                            .setTitle(parking.title)
                            .addText(
                                CarBrand.accentSlice(
                                    "${parking.price} · ${parking.detail}",
                                    0,
                                    parking.price.length,
                                ),
                            )
                            .addText(parking.availability)
                            .setImage(
                                CarBrand.icon(
                                    carContext,
                                    R.drawable.ic_car_parking,
                                    CarBrand.accent,
                                ),
                            )
                            .build(),
                    )
                }
            }
            .addAction(
                Action.Builder()
                    .setTitle("Take me there")
                    .setOnClickListener { navigate(trip) }
                    .build(),
            )
            .addAction(
                Action.Builder()
                    .setTitle("Other options")
                    .setOnClickListener { screenManager.push(OptionsScreen(carContext, gateway)) }
                    .build(),
            )
            .build()

        return PaneTemplate.Builder(pane)
            .setTitle("HOPA")
            .setHeaderAction(Action.APP_ICON)
            .build()
    }

    private fun noEvent(): Template = CarScreens.message(
        carContext,
        title = "No upcoming event. I won't invent a trip — open HOPA on the phone to plan one.",
        icon = R.drawable.ic_car_calendar,
        actions = listOf(openPhoneAction("Plan a trip in HOPA")),
    )

    private fun requestPermissions() {
        carContext.requestPermissions(CarPermissions.required) { _, _ ->
            gateway.refresh { invalidate() }
        }
    }

    private fun openPhoneAction(task: String): Action = Action.Builder()
        .setTitle("Open HOPA on phone")
        .setOnClickListener {
            val handoff = gateway.handOff(task)
            val sent = CarHandoffCenter(carContext).send(handoff)
            screenManager.push(
                HandoffScreen(
                    carContext,
                    headline = if (sent) "HOPA is on your phone" else "Open HOPA on the phone",
                    detail = if (sent) {
                        "Finish this there; the car stays glanceable."
                    } else {
                        "Allow notifications for HOPA, then tap again."
                    },
                ),
            )
        }
        .build()

    private fun askHopa(trip: CarTrip) {
        val task = "Ask HOPA about the trip to ${trip.destination}"
        val handoff = gateway.handOff(task)
        val sent = CarHandoffCenter(carContext).send(handoff)
        screenManager.push(
            HandoffScreen(
                carContext,
                headline = if (sent) "HOPA is on your phone" else "Open HOPA on the phone",
                detail = if (sent) {
                    "Ask anything about this trip there; the car keeps driving."
                } else {
                    "Allow notifications for HOPA, then tap again."
                },
            ),
        )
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
}
