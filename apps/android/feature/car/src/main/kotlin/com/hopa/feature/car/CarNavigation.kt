package com.hopa.feature.car

import android.content.Intent
import android.net.Uri
import androidx.car.app.CarContext

/** The one place that turns a trip into the host's navigation intent. */
object CarNavigation {
    fun geoUri(trip: CarTrip): Uri = trip.geoQuery?.let { query ->
        Uri.parse("geo:0,0?q=${Uri.encode(query)}")
    } ?: Uri.parse("geo:${trip.latitude},${trip.longitude}")

    fun start(carContext: CarContext, trip: CarTrip): Boolean = runCatching {
        carContext.startCarApp(Intent(CarContext.ACTION_NAVIGATE, geoUri(trip)))
    }.isSuccess
}
