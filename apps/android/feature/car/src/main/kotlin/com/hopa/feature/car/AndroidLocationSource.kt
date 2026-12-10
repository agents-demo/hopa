package com.hopa.feature.car

import android.content.Context
import android.location.LocationManager

internal class AndroidLocationSource(private val context: Context) {
    fun current(): LatLng? {
        val manager = context.getSystemService(LocationManager::class.java) ?: return null
        val providers = listOf(
            LocationManager.GPS_PROVIDER,
            LocationManager.NETWORK_PROVIDER,
            LocationManager.PASSIVE_PROVIDER,
        )
        return providers
            .mapNotNull { provider -> runCatching { manager.getLastKnownLocation(provider) }.getOrNull() }
            .maxByOrNull { it.time }
            ?.let { LatLng(it.latitude, it.longitude) }
    }
}
