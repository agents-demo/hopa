package com.hopa.stores

import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class NotificationActionRulesTest {
    @Test
    fun `safe actions are allowed`() {
        assertFalse(NotificationActionRules.isPayment("Reply"))
        assertFalse(NotificationActionRules.isPayment("Mark as read"))
        assertFalse(NotificationActionRules.isPayment("Snooze"))
        assertFalse(NotificationActionRules.isPayment("Confirm delivery"))
    }

    @Test
    fun `money actions are refused`() {
        assertTrue(NotificationActionRules.isPayment("Pay now"))
        assertTrue(NotificationActionRules.isPayment("Buy"))
        assertTrue(NotificationActionRules.isPayment("Place order"))
        assertTrue(NotificationActionRules.isPayment("Confirm payment"))
        assertTrue(NotificationActionRules.isPayment("Checkout"))
    }
}
