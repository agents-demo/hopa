package com.hopa.feature.car

/** The smallest useful calendar event. */
data class CalendarEvent(
    val title: String,
    val location: String?,
    val begin: Long,
    val end: Long,
)
