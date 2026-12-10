package com.hopa.feature.car

import android.util.Log
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/** Fetches parking and charging from the public Overpass API with a small TTL cache. */
internal class OverpassPoiSource(
    private val endpoints: List<String> = DEFAULT_ENDPOINTS,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private var cachedKey: String? = null
    private var cachedAt: Long = 0
    private var cached: OverpassResult? = null

    fun nearby(destination: LatLng, radiusMeters: Int = 800): OverpassResult {
        val key = "${destination.latitude},${destination.longitude},$radiusMeters"
        val now = clock()
        val hit = cached
        if (hit != null && key == cachedKey && now - cachedAt < CACHE_TTL_MILLIS) return hit

        val query = buildQuery(destination, radiusMeters)
        var last: Throwable? = null
        for (endpoint in endpoints) {
            try {
                val result = OverpassParser.parse(post(endpoint, query), destination, now)
                cachedKey = key
                cachedAt = now
                cached = result
                return result
            } catch (error: Throwable) {
                last = error
                Log.w(TAG, "Overpass endpoint failed: $endpoint", error)
            }
        }
        throw last ?: IllegalStateException("No Overpass endpoint configured")
    }

    private fun buildQuery(destination: LatLng, radius: Int): String {
        val around = "$radius,${destination.latitude},${destination.longitude}"
        return """
            [out:json][timeout:20];
            (
              node["amenity"="parking"](around:$around);
              way["amenity"="parking"](around:$around);
              node["amenity"="charging_station"](around:$around);
              way["amenity"="charging_station"](around:$around);
            );
            out center tags;
        """.trimIndent()
    }

    private fun post(endpoint: String, query: String): String {
        val connection = (URL(endpoint).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 20_000
            readTimeout = 30_000
            doOutput = true
            instanceFollowRedirects = true
            useCaches = false
            setRequestProperty("User-Agent", "HOPA-Drive/0.1 (Android Auto)")
            setRequestProperty("Accept", "application/json")
            setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
        }
        val payload = ("data=" + URLEncoder.encode(query, "UTF-8")).toByteArray(Charsets.UTF_8)
        connection.setFixedLengthStreamingMode(payload.size)
        connection.outputStream.use { it.write(payload) }
        val code = connection.responseCode
        if (code != HttpURLConnection.HTTP_OK) {
            connection.disconnect()
            error("Overpass HTTP $code")
        }
        return connection.inputStream.bufferedReader().use { it.readText() }.also {
            connection.disconnect()
        }
    }

    private companion object {
        const val TAG = "HOPAOverpass"
        const val CACHE_TTL_MILLIS = 2L * 60L * 1_000L
        val DEFAULT_ENDPOINTS = listOf(
            "https://overpass-api.de/api/interpreter",
            "https://overpass.kumi.systems/api/interpreter",
        )
    }
}
