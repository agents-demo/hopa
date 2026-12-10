package com.hopa.feature.car

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager

/** Runtime permissions the live car feed needs. */
object CarPermissions {
    val required: List<String> = listOf(
        Manifest.permission.READ_CALENDAR,
        Manifest.permission.ACCESS_COARSE_LOCATION,
        Manifest.permission.ACCESS_FINE_LOCATION,
    )

    fun missing(context: Context): List<String> {
        val granted = { permission: String ->
            context.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED
        }
        val result = mutableListOf<String>()
        if (!granted(Manifest.permission.READ_CALENDAR)) {
            result += Manifest.permission.READ_CALENDAR
        }
        val coarse = granted(Manifest.permission.ACCESS_COARSE_LOCATION)
        val fine = granted(Manifest.permission.ACCESS_FINE_LOCATION)
        if (!coarse && !fine) {
            result += Manifest.permission.ACCESS_COARSE_LOCATION
            result += Manifest.permission.ACCESS_FINE_LOCATION
        }
        return result
    }
}
