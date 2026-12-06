package com.hopa.capabilities.accessibility.overlay

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class ApprovalCardLogicTest {

    @Test
    fun `a payment card cannot allow before the box is checked`() {
        val card = ApprovalCardLogic(isPayment = true)

        assertEquals(false, card.allowEnabled)
    }

    @Test
    fun `a payment card allows after the box is checked`() {
        val card = ApprovalCardLogic(isPayment = true)

        card.setAcknowledged(true)

        assertEquals(true, card.allowEnabled)
    }

    @Test
    fun `a non-payment card allows immediately`() {
        val card = ApprovalCardLogic(isPayment = false)

        assertEquals(true, card.allowEnabled)
    }
}
