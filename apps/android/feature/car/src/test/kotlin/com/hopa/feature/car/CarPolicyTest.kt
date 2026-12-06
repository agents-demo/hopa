package com.hopa.feature.car

import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class CarPolicyTest {
    @Test
    fun `reserving a parking spot can be handed to the phone`() {
        assertTrue(CarPolicy.canHandOff("Reserve Khan Parking"))
        assertTrue(CarPolicy.canHandOff("Draft a message that I am late"))
    }

    @Test
    fun `payments and checkout stay on the phone`() {
        assertFalse(CarPolicy.canHandOff("Pay for parking"))
        assertFalse(CarPolicy.canHandOff("Enter card details"))
        assertFalse(CarPolicy.canHandOff("Checkout"))
        assertFalse(CarPolicy.canHandOff(""))
    }

    @Test
    fun `a stale handoff expires`() {
        val handoff = CarHandoff(
            id = "h1",
            task = "Reserve Khan Parking",
            place = null,
            createdAt = 1_000,
        )
        assertFalse(CarPolicy.isExpired(handoff, now = 1_001))
        assertTrue(CarPolicy.isExpired(handoff, now = 1_000 + CarPolicy.TTL_MILLIS + 1))
    }
}
