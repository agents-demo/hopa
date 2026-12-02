package com.hopa.catalog.routing

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class AppRouterTaskTest {

    @Test
    fun a_task_word_can_find_an_app_without_its_name() {
        val uber = RouteTarget(
            name = "uber",
            display = "Uber",
            kind = "app",
            bundle = "com.ubercab",
            actions = listOf("book a taxi"),
        )
        val metro = RouteTarget(
            name = "metro",
            display = "Metro",
            kind = "app",
            bundle = "com.example.metro",
        )
        val match = AppRouter.route("get me a taxi home", listOf(uber, metro))
        assertEquals("Uber", match.target?.display)
        assertEquals("taxi", match.term)
    }

    @Test
    fun a_hotel_word_reaches_a_booking_app() {
        val booking = RouteTarget(
            name = "booking",
            display = "Booking",
            kind = "app",
            bundle = "com.booking",
            actions = listOf("book a hotel"),
        )
        val maps = RouteTarget(
            name = "maps",
            display = "Maps",
            kind = "app",
            bundle = "com.google.android.apps.maps",
        )
        val match = AppRouter.route("find a hotel for two nights", listOf(booking, maps))
        assertEquals("Booking", match.target?.display)
    }

    @Test
    fun an_unrelated_goal_still_has_no_target() {
        val uber = RouteTarget(
            name = "uber",
            display = "Uber",
            kind = "app",
            bundle = "com.ubercab",
            actions = listOf("book a taxi"),
        )
        assertNull(AppRouter.route("what is the weather", listOf(uber)).target)
    }
}
