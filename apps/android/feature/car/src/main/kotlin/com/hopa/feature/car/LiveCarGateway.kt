package com.hopa.feature.car

import android.content.Context
import android.os.Handler
import android.os.Looper
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/**
 * The production feed: the next real calendar event, the real location and real
 * parking/charging from OpenStreetMap. Nothing is invented. OSM has no live
 * occupancy or price feed, so those fields say so instead of guessing.
 */
internal class LiveCarGateway(
    private val context: Context,
    private val calendar: AndroidCalendarSource = AndroidCalendarSource(context),
    private val location: AndroidLocationSource = AndroidLocationSource(context),
    private val geocoder: AndroidGeocoderSource = AndroidGeocoderSource(context),
    private val poi: OverpassPoiSource = OverpassPoiSource(),
    private val clock: () -> Long = System::currentTimeMillis,
) : CarGateway {
    private val executor = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    private val running = AtomicBoolean(false)
    private val callbacks = CopyOnWriteArrayList<() -> Unit>()
    private val counter = AtomicLong(0)

    @Volatile
    private var state: CarSnapshot = CarSnapshot.Loading

    override val snapshot: CarSnapshot get() = state

    override fun refresh(onDone: () -> Unit) {
        callbacks += onDone
        if (!running.compareAndSet(false, true)) return
        executor.execute {
            val next = runCatching { load() }
                .getOrElse { CarSnapshot.Failure("I can't reach live data right now.") }
            state = next
            running.set(false)
            main.post {
                val pending = callbacks.toList()
                callbacks.clear()
                pending.forEach { it() }
            }
        }
    }

    private fun load(): CarSnapshot {
        val missing = CarPermissions.missing(context)
        if (missing.isNotEmpty()) return CarSnapshot.NeedsPermissions(missing)

        val now = clock()
        val event = calendar.nextEvent(now) ?: return CarSnapshot.Ready(
            trip = null,
            parking = emptyList(),
            charging = emptyList(),
            notice = "No upcoming event",
        )

        val placeName = event.location
        val geocoded = placeName?.let { geocoder.resolve(it) }
        val current = if (geocoded == null) location.current() else null
        val destination = geocoded ?: current
            ?: return CarSnapshot.Failure(
                if (placeName.isNullOrBlank()) {
                    "I can't read your location right now."
                } else {
                    "I can't find “$placeName” on the map."
                },
            )

        val trip = trip(event, destination, if (geocoded == null) placeName else null, now)
        val places = runCatching { poi.nearby(destination) }
            .getOrElse {
                return CarSnapshot.Ready(
                    trip = trip,
                    parking = emptyList(),
                    charging = emptyList(),
                    notice = "Live parking is unavailable right now.",
                )
            }
        return CarSnapshot.Ready(
            trip = trip,
            parking = places.parking,
            charging = places.charging,
            notice = when {
                places.parking.isEmpty() && places.charging.isEmpty() -> "No parking or charging found nearby."
                places.parking.isEmpty() -> "No parking found nearby."
                places.charging.isEmpty() -> "No charging found nearby."
                else -> null
            },
        )
    }

    private fun trip(
        event: CalendarEvent,
        destination: LatLng,
        geoQuery: String?,
        now: Long,
    ): CarTrip {
        val minutes = ((event.begin - now) / 60_000L).toInt()
        val eta = when {
            now in event.begin..event.end -> "in progress"
            minutes in 0..60 -> "starts in $minutes min"
            else -> "starts ${formatWhen(event.begin)}"
        }
        return CarTrip(
            title = "${formatTime(event.begin)} · ${event.title}",
            detail = "at ${event.location ?: "your current location"}",
            eta = eta,
            destination = event.location ?: "your current location",
            latitude = destination.latitude,
            longitude = destination.longitude,
            demo = false,
            geoQuery = geoQuery,
        )
    }

    private fun formatTime(time: Long): String =
        SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(time))

    private fun formatWhen(time: Long): String =
        "at " + SimpleDateFormat("EEE HH:mm", Locale.getDefault()).format(Date(time))

    override fun handOff(task: String, place: CarPlace?): CarHandoff {
        require(CarPolicy.canHandOff(task)) { "payment or checkout stays on the phone" }
        return CarHandoff(
            id = "handoff-${counter.incrementAndGet()}",
            task = task,
            place = place,
            createdAt = System.currentTimeMillis(),
        )
    }
}
