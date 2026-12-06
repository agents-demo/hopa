package com.hopa.feature.car

import androidx.car.app.CarContext
import androidx.car.app.Screen
import androidx.car.app.model.Action
import androidx.car.app.model.ItemList
import androidx.car.app.model.PlaceListMapTemplate
import androidx.car.app.model.Row
import androidx.car.app.model.Template

/** Parking or charging near the destination, with the host's map. */
class ParkingScreen(
    carContext: CarContext,
    private val gateway: CarGateway,
    private val kind: PlaceKind,
) : Screen(carContext) {
    override fun onGetTemplate(): Template {
        val places = gateway.places(kind)
        val list = ItemList.Builder()
        places.forEach { place ->
            list.addItem(
                Row.Builder()
                    .setTitle(place.title)
                    .addText(place.subtitle)
                    .addText("${place.price} · ${place.detail}")
                    .setBrowsable(true)
                    .setOnClickListener {
                        screenManager.push(PlaceDetailsScreen(carContext, gateway, place))
                    }
                    .build(),
            )
        }
        return PlaceListMapTemplate.Builder()
            .setTitle(if (kind == PlaceKind.PARKING) "Parking near the destination" else "Charging on the route")
            .setHeaderAction(Action.BACK)
            .setItemList(list.build())
            .setCurrentLocationEnabled(false)
            .build()
    }
}
