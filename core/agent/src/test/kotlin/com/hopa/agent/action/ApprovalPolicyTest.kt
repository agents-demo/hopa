package com.hopa.agent.action

import com.hopa.catalog.data.ApprovalPolicyData
import com.hopa.contracts.approval.RiskLevel
import com.hopa.contracts.wire.Action
import com.hopa.contracts.wire.Observation
import com.hopa.contracts.wire.ObservationNode
import com.hopa.contracts.wire.ScreenSize
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ApprovalPolicyTest {
    private val policy = ApprovalPolicy()

    private fun screen(text: String): Observation = Observation(
        id = "obs-test",
        timestamp = 1,
        screenSize = ScreenSize(1080, 2400),
        text = text,
        tree = ObservationNode(type = "root"),
    )

    @Test
    fun payment_kind_always_asks() {
        val action = Action(kind = "payment.checkout")
        assertEquals(RiskLevel.PAYMENT, policy.classify(action))
        assertTrue(policy.requiresApproval(action))
    }

    @Test
    fun a_tap_on_a_payment_screen_asks() {
        val action = Action(kind = "ui.tap", ref = "e2")
        val observation = screen("Checkout\nTotal Â¥19.99\nPay now")
        assertEquals(RiskLevel.PAYMENT, policy.classify(action, observation))
        assertTrue(policy.requiresApproval(action, observation))
    }

    @Test
    fun a_tap_on_another_row_of_a_screen_with_an_amount_elsewhere_does_not_ask() {
        // An inbox where one email mentions a $300 bill: a tap on the Compose
        // button is not a payment, even though the whole screen has the amount.
        val action = Action(kind = "ui.tap", ref = "compose")
        val observation = Observation(
            id = "obs-test",
            timestamp = 1,
            screenSize = ScreenSize(1080, 2400),
            tree = ObservationNode(
                type = "root",
                children = listOf(
                    ObservationNode(ref = "compose", type = "Button", text = "Compose", clickable = true),
                    ObservationNode(
                        ref = "mail1",
                        type = "View",
                        clickable = true,
                        children = listOf(
                            ObservationNode(text = "Your bill"),
                            ObservationNode(text = "Pay \$300 now"),
                        ),
                    ),
                ),
            ),
        )
        assertEquals(RiskLevel.READ, policy.classify(action, observation))
        assertFalse(policy.requiresApproval(action, observation))
    }

    @Test
    fun a_tap_on_the_paying_row_still_asks() {
        val action = Action(kind = "ui.tap", ref = "pay")
        val observation = Observation(
            id = "obs-test",
            timestamp = 1,
            screenSize = ScreenSize(1080, 2400),
            tree = ObservationNode(
                type = "root",
                children = listOf(
                    ObservationNode(
                        ref = "mail1",
                        type = "View",
                        clickable = true,
                        children = listOf(
                            ObservationNode(text = "Your bill"),
                            ObservationNode(ref = "pay", type = "Button", text = "Pay \$300 now"),
                        ),
                    ),
                ),
            ),
        )
        assertEquals(RiskLevel.PAYMENT, policy.classify(action, observation))
        assertTrue(policy.requiresApproval(action, observation))
    }

    @Test
    fun a_tap_on_a_text_row_inside_the_paying_row_asks() {
        // The ref may sit on a non-clickable text node inside the row: the
        // nearest clickable ancestor still carries the amount.
        val action = Action(kind = "ui.tap", ref = "bill")
        val observation = Observation(
            id = "obs-test",
            timestamp = 1,
            screenSize = ScreenSize(1080, 2400),
            tree = ObservationNode(
                type = "root",
                children = listOf(
                    ObservationNode(
                        ref = "mail1",
                        type = "View",
                        clickable = true,
                        children = listOf(
                            ObservationNode(ref = "bill", text = "Your bill"),
                            ObservationNode(text = "Pay \$300 now"),
                        ),
                    ),
                ),
            ),
        )
        assertEquals(RiskLevel.PAYMENT, policy.classify(action, observation))
    }

    @Test
    fun typing_on_a_payment_screen_still_asks_wherever_the_amount_is() {
        // Typing keeps the whole-screen check: a card field on a checkout page
        // must stay gated even when the amount and the pay button sit in other
        // rows.
        val action = Action(kind = "ui.type", ref = "card", text = "4242")
        val observation = Observation(
            id = "obs-test",
            timestamp = 1,
            screenSize = ScreenSize(1080, 2400),
            tree = ObservationNode(
                type = "root",
                children = listOf(
                    ObservationNode(ref = "card", type = "EditText", text = "Card number"),
                    ObservationNode(
                        ref = "total",
                        type = "View",
                        clickable = true,
                        children = listOf(ObservationNode(text = "Total \$300")),
                    ),
                    ObservationNode(ref = "pay", type = "Button", text = "Pay now"),
                ),
            ),
        )
        assertEquals(RiskLevel.PAYMENT, policy.classify(action, observation))
    }

    @Test
    fun a_tap_without_a_ref_keeps_the_whole_screen_check() {
        val action = Action(kind = "ui.tap", x = 500, y = 500)
        val observation = screen("Checkout\nTotal \$19.99\nPay now")
        assertEquals(RiskLevel.PAYMENT, policy.classify(action, observation))
    }

    @Test
    fun a_read_action_on_a_payment_screen_does_not_ask() {
        val action = Action(kind = "web.navigate", url = "https://example.com")
        val observation = screen("Checkout\nTotal Â¥19.99\nPay now")
        assertEquals(RiskLevel.READ, policy.classify(action, observation))
        assertFalse(policy.requiresApproval(action, observation))
    }

    @Test
    fun a_generic_confirm_button_on_a_checkout_screen_asks() {
        // The amount and the payment words sit in a sibling summary card, not
        // inside the submit button's subtree: the tap is still a payment.
        val action = Action(kind = "ui.tap", ref = "confirm")
        val observation = Observation(
            id = "obs-test",
            timestamp = 1,
            screenSize = ScreenSize(1080, 2400),
            tree = ObservationNode(
                type = "root",
                children = listOf(
                    ObservationNode(
                        ref = "summary",
                        type = "View",
                        children = listOf(
                            ObservationNode(text = "Order total"),
                            ObservationNode(text = "\$249.00"),
                        ),
                    ),
                    ObservationNode(ref = "confirm", type = "Button", text = "Confirm", clickable = true),
                ),
            ),
        )
        assertEquals(RiskLevel.PAYMENT, policy.classify(action, observation))
        assertTrue(policy.requiresApproval(action, observation))
    }

    @Test
    fun a_complete_booking_button_on_a_checkout_screen_asks() {
        // "Complete booking" is not one of the exact payment action phrases;
        // the amount and the word "order" elsewhere still gate the tap.
        val action = Action(kind = "ui.tap", ref = "book")
        val observation = Observation(
            id = "obs-test",
            timestamp = 1,
            screenSize = ScreenSize(1080, 2400),
            tree = ObservationNode(
                type = "root",
                children = listOf(
                    ObservationNode(
                        ref = "summary",
                        type = "View",
                        children = listOf(
                            ObservationNode(text = "Your order"),
                            ObservationNode(text = "Total \$199.00"),
                        ),
                    ),
                    ObservationNode(ref = "book", type = "Button", text = "Complete booking", clickable = true),
                ),
            ),
        )
        assertEquals(RiskLevel.PAYMENT, policy.classify(action, observation))
        assertTrue(policy.requiresApproval(action, observation))
    }

    @Test
    fun sensitive_and_unknown_actions_ask() {
        assertTrue(policy.requiresApproval(Action(kind = "system.delete")))
        assertTrue(policy.requiresApproval(Action(kind = "custom.unknown")))
    }

    @Test
    fun a_trusted_app_skips_the_message_prompt() {
        val policy = ApprovalPolicy().withTrustedApps(listOf("com.example.chat"))
        val action = Action(kind = "system.sendMessage", app = "com.example.chat")
        assertEquals(RiskLevel.READ, policy.classify(action))
        assertFalse(policy.requiresApproval(action))
    }

    @Test
    fun trust_covers_typed_calls_but_payments_still_ask() {
        val policy = ApprovalPolicy().withTrustedApps(listOf("com.example.maps"))
        // The app card says "typed calls" are covered by this switch.
        assertFalse(
            policy.requiresApproval(
                Action(kind = "app.function", app = "com.example.maps"),
            ),
        )
        assertFalse(
            policy.requiresApproval(Action(kind = "ui.stop", app = "com.example.maps")),
        )
        // A payment in a trusted app still asks.
        assertTrue(
            policy.requiresApproval(
                Action(kind = "payment.pay", app = "com.example.maps"),
            ),
        )
        // Uncatalogued sensitive device actions are not app-scoped.
        assertTrue(
            policy.requiresApproval(
                Action(kind = "system.uninstall", app = "com.example.maps"),
            ),
        )
    }

    @Test
    fun payment_like_links_ask_but_chat_links_do_not() {
        assertTrue(
            policy.requiresApproval(
                Action(kind = "system.openLink", url = "bit://pay?amount=50"),
            ),
        )
        assertTrue(
            policy.requiresApproval(
                Action(kind = "system.openLink", url = "sms:+972501234567"),
            ),
        )
        assertTrue(
            policy.requiresApproval(
                Action(kind = "system.openLink", url = "market://details?id=com.example"),
            ),
        )
        assertFalse(
            policy.requiresApproval(
                Action(kind = "system.openLink", url = "https://wa.me/972501234567"),
            ),
        )
        assertFalse(
            policy.requiresApproval(
                Action(kind = "system.openLink", url = "https://www.google.com/maps/dir/?api=1"),
            ),
        )
    }

    @Test
    fun extracts_amount_and_merchant() {
        val context = policy.extractPaymentContext(
            screen("Merchant: Blue Cafe\nAmount \$4.50"),
        )
        assertEquals("\$4.50", context.amount)
        assertEquals("Blue Cafe", context.merchant)
    }

    @Test
    fun non_payment_approval_has_no_payment_consequence() {
        val request = policy.request(
            Action(kind = "system.openLink", url = "sms:+972501234567"),
            screen("Messages"),
        )
        assertFalse(request.isPayment)
        assertEquals("Allow this action?", request.title)
        assertEquals("HOPA wants to system openLink on this phone.", request.body)
        assertEquals("", request.amount)
        assertEquals("", request.merchant)
        assertEquals("", request.consequence)
    }

    @Test
    fun payment_approval_keeps_payment_details() {
        val request = policy.request(
            Action(kind = "payment.checkout", ref = "e1"),
            screen("Checkout\nTotal \$25\nPay now"),
        )
        assertTrue(request.isPayment)
        assertEquals("Confirm payment", request.title)
        assertEquals(ApprovalPolicyData.PAYMENT_CONSEQUENCE, request.consequence)
    }
}
