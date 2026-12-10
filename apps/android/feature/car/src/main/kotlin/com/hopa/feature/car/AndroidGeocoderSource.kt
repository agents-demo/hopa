package com.hopa.feature.car

import android.content.Context
import android.location.Geocoder
import java.util.Locale

internal class AndroidGeocoderSource(private val context: Context) {
    @Suppress("DEPRECATION")
    fun resolve(name: String): LatLng? {
        if (name.isBlank() || !Geocoder.isPresent()) return null
        return runCatching {
            Geocoder(context, Locale.getDefault())
                .getFromLocationName(name, 1)
                ?.firstOrNull()
                ?.let { LatLng(it.latitude, it.longitude) }
        }.getOrNull()
    }
}
