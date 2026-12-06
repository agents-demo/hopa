package com.hopa.feature.car

import android.content.Intent
import androidx.car.app.Session
import androidx.car.app.Screen

/** One car session: the home trip card is the first screen. */
class HopaCarSession : Session() {
    private val gateway: CarGateway = DemoCarGateway()

    override fun onCreateScreen(intent: Intent): Screen = HomeScreen(carContext, gateway)
}
