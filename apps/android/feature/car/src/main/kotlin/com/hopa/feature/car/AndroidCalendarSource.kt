package com.hopa.feature.car

import android.content.Context
import android.provider.CalendarContract

internal class AndroidCalendarSource(private val context: Context) {
    fun nextEvent(now: Long): CalendarEvent? {
        val uri = CalendarContract.Instances.CONTENT_URI.buildUpon()
            .appendPath(now.toString())
            .appendPath((now + WINDOW_MILLIS).toString())
            .build()
        val projection = arrayOf(
            CalendarContract.Instances.TITLE,
            CalendarContract.Instances.BEGIN,
            CalendarContract.Instances.END,
            CalendarContract.Instances.EVENT_LOCATION,
            CalendarContract.Instances.ALL_DAY,
        )
        return runCatching {
            context.contentResolver.query(
                uri,
                projection,
                null,
                null,
                "${CalendarContract.Instances.BEGIN} ASC",
            )?.use { cursor ->
                while (cursor.moveToNext()) {
                    if (cursor.getInt(4) != 0) continue
                    val end = cursor.getLong(2)
                    if (end <= now - MINUTE_MILLIS) continue
                    val title = cursor.getString(0)?.takeIf { it.isNotBlank() } ?: "Calendar event"
                    val location = cursor.getString(3)?.takeIf { it.isNotBlank() }
                    return@use CalendarEvent(title, location, cursor.getLong(1), end)
                }
                null
            }
        }.getOrNull()
    }

    private companion object {
        const val WINDOW_MILLIS = 7L * 24L * 60L * 60L * 1_000L
        const val MINUTE_MILLIS = 60_000L
    }
}
