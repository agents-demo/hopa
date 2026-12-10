package com.hopa.feature.car

import org.json.JSONObject
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Free, real POI data from OpenStreetMap.
 *
 * OSM does not have live occupancy or a reliable price feed. The parser never
 * invents either: it says “Price at entrance” and “Availability unknown” unless
 * the community tags actually contain a value.
 */
internal object OverpassParser {
    private const val MAX_PER_KIND = 6
    private const val MAX_RADIUS_METERS = 800

    fun parse(
        json: String,
        destination: LatLng,
        now: Long = System.currentTimeMillis(),
    ): OverpassResult {
        val elements = runCatching {
            JSONObject(json).optJSONArray("elements")
        }.getOrNull() ?: return OverpassResult(emptyList(), emptyList())

        val parking = mutableListOf<CarPlace>()
        val charging = mutableListOf<CarPlace>()
        for (index in 0 until elements.length()) {
            val element = elements.optJSONObject(index) ?: continue
            val tags = element.optJSONObject("tags") ?: continue
            if (tags.optString("access") in setOf("private", "no")) continue
            val point = pointOf(element) ?: continue
            val distance = distanceMeters(destination, point)
            if (distance > MAX_RADIUS_METERS) continue
            val walkMinutes = max(1, (distance / 80.0).roundToInt())
            val subtitle = "$walkMinutes min walk · ${distanceLabel(distance)} from destination"
            val id = "${element.optString("type")}/${element.optLong("id")}"
            when (tags.optString("amenity")) {
                "parking" -> parking += CarPlace(
                    id = id,
                    kind = PlaceKind.PARKING,
                    title = tags.optString("name").ifBlank { "Parking" },
                    subtitle = subtitle,
                    price = parkingPrice(tags),
                    detail = parkingDetail(tags),
                    latitude = point.latitude,
                    longitude = point.longitude,
                    demo = false,
                    availability = "Availability unknown",
                )

                "charging_station" -> charging += CarPlace(
                    id = id,
                    kind = PlaceKind.CHARGING,
                    title = tags.optString("name").ifBlank { "EV charging" },
                    subtitle = subtitle,
                    price = chargingPrice(tags),
                    detail = chargingDetail(tags),
                    latitude = point.latitude,
                    longitude = point.longitude,
                    demo = false,
                    availability = "Availability unknown",
                )
            }
        }
        return OverpassResult(
            parking = parking.sortedBy { distanceMeters(destination, it.point()) }.take(MAX_PER_KIND),
            charging = charging.sortedBy { distanceMeters(destination, it.point()) }.take(MAX_PER_KIND),
        )
    }

    private fun pointOf(element: JSONObject): LatLng? {
        val center = element.optJSONObject("center")
        val lat = if (element.has("lat")) element.optDouble("lat") else center?.optDouble("lat")
        val lon = if (element.has("lon")) element.optDouble("lon") else center?.optDouble("lon")
        if (lat == null || lon == null || lat.isNaN() || lon.isNaN()) return null
        return LatLng(lat, lon)
    }

    private fun parkingPrice(tags: JSONObject): String = when (tags.optString("fee")) {
        "no" -> "Free"
        else -> "Price at entrance"
    }

    private fun chargingPrice(tags: JSONObject): String = when (tags.optString("fee")) {
        "no" -> "Free"
        else -> "Price at provider"
    }

    private fun parkingDetail(tags: JSONObject): String {
        val parts = mutableListOf<String>()
        when (tags.optString("parking")) {
            "multi-storey", "garage" -> parts += "Covered"
            "underground" -> parts += "Underground"
            "street" -> parts += "Street"
            "surface" -> parts += "Open air"
        }
        if (tags.optString("covered") == "yes" && "Covered" !in parts) parts += "Covered"
        tags.optString("capacity").takeIf { it.isNotBlank() }?.let { parts += "$it spaces" }
        tags.optString("opening_hours").takeIf { it.isNotBlank() }?.let { parts += it }
        return parts.ifEmpty { listOf("Parking") }.joinToString(" · ")
    }

    private fun chargingDetail(tags: JSONObject): String {
        val parts = mutableListOf<String>()
        tags.optString("capacity").takeIf { it.isNotBlank() }?.let { parts += "$it stalls" }
        val sockets = tags.keys().asSequence().count { it.startsWith("socket:") }
        if (sockets > 0) parts += "$sockets connector types"
        tags.optString("opening_hours").takeIf { it.isNotBlank() }?.let { parts += it }
        return parts.ifEmpty { listOf("EV charging") }.joinToString(" · ")
    }

    private fun distanceLabel(meters: Double): String =
        if (meters < 1_000) "${meters.roundToInt()} m"
        else String.format(java.util.Locale.US, "%.1f km", meters / 1_000.0)

    private fun CarPlace.point(): LatLng = LatLng(latitude, longitude)

    private fun distanceMeters(a: LatLng, b: LatLng): Double {
        val lat1 = Math.toRadians(a.latitude)
        val lat2 = Math.toRadians(b.latitude)
        val dLat = lat2 - lat1
        val dLon = Math.toRadians(b.longitude - a.longitude)
        val h = sin(dLat / 2) * sin(dLat / 2) + cos(lat1) * cos(lat2) * sin(dLon / 2) * sin(dLon / 2)
        return 2 * 6_371_000.0 * asin(sqrt(h))
    }
}
