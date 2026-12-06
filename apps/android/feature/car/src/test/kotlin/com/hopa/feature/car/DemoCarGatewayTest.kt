package com.hopa.feature.car

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class DemoCarGatewayTest {
    private val gateway = DemoCarGateway()

    @Test
    fun `the trip has a destination and an eta`() {
        val trip = gateway.trip()

        assertEquals("Azrieli Center", trip.destination)
        assertTrue(trip.eta.isNotBlank())
        assertTrue(trip.latitude != 0.0)
    }

    @Test
    fun `parking and charging are separate lists`() {
        assertEquals(3, gateway.places(PlaceKind.PARKING).size)
        assertEquals(2, gateway.places(PlaceKind.CHARGING).size)
        assertTrue(gateway.places(PlaceKind.CHARGING).all { it.kind == PlaceKind.CHARGING })
    }

    @Test
    fun `a handoff carries the place and a fresh id`() {
        val place = gateway.places(PlaceKind.PARKING).first()
        val one = gateway.handOff("Reserve ${place.title}", place)
        val two = gateway.handOff("Remember ${place.title}", place)

        assertEquals(place, one.place)
        assertNotNull(one.createdAt)
        assertTrue(one.id != two.id)
    }

    @Test
    fun `a payment handoff is refused`() {
        var refused = false
        try {
            gateway.handOff("Pay for parking")
        } catch (_: IllegalArgumentException) {
            refused = true
        }

        assertTrue(refused)
    }
}
