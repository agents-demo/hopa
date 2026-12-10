package com.hopa.decision.anchor

import com.hopa.contracts.wire.ObservationNode
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * The scalar values a finished screen carries (ADR-0037): the maps ETA at
 * the transit terminals, read from the shipped `collect_value` spec.
 */
class CollectValuesTest {
    private val maps = AnchorCatalog.load(listOf("maps")).single()
    private val spec = maps.collectValue!!

    private fun nodes(vararg flat: ObservationNode) = ScreenMatcher.flatten(
        ObservationNode(ref = "root", type = "root", children = flat.toList()),
    )

    @Test
    fun `the shipped maps app declares a collect_value for the transit terminals`() {
        assertEquals(setOf("s10", "s49", "s66"), spec.states)
        assertTrue("eta" in spec.fields)
        assertTrue("departure" in spec.fields)
        // each slot may carry several selectors: the first that resolves wins,
        // the others cover other interface generations of the app
        assertTrue(spec.fields.getValue("eta").size >= 2)
    }

    @Test
    fun `the eta summary and the departure are collected`() {
        val flat = nodes(
            ObservationNode(
                id = "com.google.android.apps.maps:id/trip_card_primary_detail",
                text = "1 hr 11 min",
                bounds = listOf(0, 0, 100, 50),
            ),
            ObservationNode(
                id = "com.google.android.apps.maps:id/trip_card_trip_summary",
                text = "3:43 PM \u2013 5:51 PM",
                bounds = listOf(0, 60, 200, 110),
            ),
        )

        val values = ScreenMatcher.collectValues(spec, flat, emptyMap())

        assertEquals("1 hr 11 min", values["eta"])
        assertEquals("3:43 PM \u2013 5:51 PM", values["departure"])
    }

    @Test
    fun `a slot falls back to its next selector when the first misses`() {
        // the old-UI trip list carries the ETA as the first trip row's
        // "Duration ..." description, not as the new trip card id
        val flat = nodes(
            ObservationNode(
                id = "com.google.android.apps.maps:id/consistent_trip_card_eta_summary",
                text = "2:31 PM \u2013 4:28 PM",
                bounds = listOf(0, 60, 200, 110),
            ),
            ObservationNode(
                description = "Duration 1 hr 57 min",
                bounds = listOf(0, 0, 100, 50),
            ),
        )

        val values = ScreenMatcher.collectValues(spec, flat, emptyMap())

        assertEquals("Duration 1 hr 57 min", values["eta"])
        assertEquals("2:31 PM \u2013 4:28 PM", values["departure"])
    }

    @Test
    fun `a missing or blank slot is absent, never guessed`() {
        val flat = nodes(
            ObservationNode(text = "Directions", bounds = listOf(0, 0, 100, 50)),
            ObservationNode(
                id = "com.google.android.apps.maps:id/trip_card_primary_detail",
                text = "   ",
                bounds = listOf(0, 60, 100, 110),
            ),
        )

        assertEquals(emptyMap<String, String>(), ScreenMatcher.collectValues(spec, flat, emptyMap()))
    }
}
