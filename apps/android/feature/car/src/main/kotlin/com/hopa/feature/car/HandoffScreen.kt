package com.hopa.feature.car

import androidx.car.app.CarContext
import androidx.car.app.Screen
import androidx.car.app.model.Action
import androidx.car.app.model.Template

/** The car's honest end state for a phone handoff. */
class HandoffScreen(
    carContext: CarContext,
    private val headline: String,
    private val detail: String,
) : Screen(carContext) {
    override fun onGetTemplate(): Template = CarScreens.message(
        carContext,
        title = "$headline. $detail",
        headerAction = Action.BACK,
    )
}
