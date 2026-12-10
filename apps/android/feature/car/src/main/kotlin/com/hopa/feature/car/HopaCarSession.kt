package com.hopa.feature.car

import android.content.Intent
import androidx.car.app.Screen
import androidx.car.app.Session

/** One car session: the live trip card is the first screen. */
class HopaCarSession : Session() {
    private var gateway: CarGateway? = null

    override fun onCreateScreen(intent: Intent): Screen {
        val feed = gateway ?: LiveCarGateway(carContext.applicationContext).also {
            gateway = it
        }
        return HomeScreen(carContext, feed)
    }
}
