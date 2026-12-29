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
    fun a_blank_add_button_in_an_expense_list_is_not_a_payment() {
        val action = Action(kind = "ui.tap", ref = "e67")
        val observation = Observation(
            id = "obs-expense",
            timestamp = 0,
            screenSize = ScreenSize(1080, 2400),
            app = "com.arduia.expense",
            text = "Rent Payment\n145.51\nUSD",
            tree = ObservationNode(
                ref = "e0",
                type = "root",
                children = listOf(
                    ObservationNode(
                        ref = "e67",
                        type = "ImageButton",
                        id = "com.arduia.expense:id/fb_main_add",
                        clickable = true,
                    ),
                ),
            ),
        )
        assertEquals(RiskLevel.READ, policy.classify(action, observation))
        assertFalse(policy.requiresApproval(action, observation))
    }

    @Test
    fun a_pay_button_id_on_a_billing_screen_still_asks() {
        val action = Action(kind = "ui.tap", ref = "pay")
        val observation = Observation(
            id = "obs-pay",
            timestamp = 0,
            screenSize = ScreenSize(1080, 2400),
            app = "com.example.shop",
            text = "Checkout\nTotal $19.99",
            tree = ObservationNode(
                ref = "e0",
                type = "root",
                children = listOf(
                    ObservationNode(
                        ref = "pay",
                        type = "ImageButton",
                        id = "com.example.shop:id/pay_button",
                        clickable = true,
                    ),
                ),
            ),
        )
        assertEquals(RiskLevel.PAYMENT, policy.classify(action, observation))
        assertTrue(policy.requiresApproval(action, observation))
    }

    @Test
    fun scrolling_an_expense_list_named_payment_is_not_a_payment() {
        val action = Action(kind = "ui.scroll", direction = "down")
        val observation = screen("Rent Payment\n145.51\nUSD\nFreelance Payment\n\$145.98")
        assertEquals(RiskLevel.READ, policy.classify(action, observation))
        assertFalse(policy.requiresApproval(action, observation))
    }

    @Test
    fun swiping_or_scrolling_a_payment_or_receipt_image_is_not_a_payment() {
        val observation = screen("Order\nTotal \$19.99\nPay now")
        for (kind in listOf("ui.swipe", "ui.scroll")) {
            val action = Action(kind = kind, direction = "down")
            assertEquals(RiskLevel.READ, policy.classify(action, observation), kind)
            assertFalse(policy.requiresApproval(action, observation), kind)
        }
    }

    @Test
    fun a_coordinate_gesture_on_a_receipt_image_is_not_a_payment() {
        val observation = Observation(
            id = "obs-receipt",
            timestamp = 1,
            screenSize = ScreenSize(1080, 2400),
            text = "OCR TEXT:\nFuture Tech LLC\nMonitor Stand, \$33.22\nThank you for your purchase!",
            tree = ObservationNode(
                type = "root",
                children = listOf(
                    ObservationNode(
                        ref = "e9",
                        type = "ImageView",
                        id = "com.simplemobiletools.gallery.pro:id/subsampling_view",
                        clickable = true,
                        bounds = listOf(0, 0, 1080, 2400),
                    ),
                ),
            ),
        )
        val action = Action(kind = "ui.doubleTap", x = 540, y = 1200)
        assertEquals(RiskLevel.READ, policy.classify(action, observation))
    }

    @Test
    fun tapping_outside_a_popup_on_a_receipt_image_is_not_a_payment() {
        // The OCR text of the receipt in the gallery carries an amount and
        // "purchase", but tapping the popup's dimmed backdrop is not buying
        // anything: the accessibility tree only has the popup's own entries.
        val observation = Observation(
            id = "obs-receipt-popup",
            timestamp = 1,
            screenSize = ScreenSize(1080, 2400),
            text = "OCR TEXT:\nreceipt.png\nFuture Tech LLC\nMonitor Stand, \$33.22\n" +
                "Thank you for your purchase!\nRotate right\nRotate left",
            tree = ObservationNode(
                type = "root",
                children = listOf(
                    ObservationNode(
                        ref = "e4",
                        type = "LinearLayout",
                        clickable = true,
                        bounds = listOf(565, 274, 1080, 400),
                        children = listOf(ObservationNode(text = "Rotate right")),
                    ),
                    ObservationNode(
                        ref = "e8",
                        type = "LinearLayout",
                        clickable = true,
                        bounds = listOf(565, 400, 1080, 526),
                        children = listOf(ObservationNode(text = "Rotate left")),
                    ),
                ),
            ),
        )
        val action = Action(kind = "ui.tap", x = 300, y = 400)
        assertEquals(RiskLevel.READ, policy.classify(action, observation))
    }

    @Test
    fun tapping_a_transaction_named_payment_is_not_a_payment() {
        val action = Action(kind = "ui.tap", ref = "row")
        val observation = Observation(
            id = "obs-expense-row",
            timestamp = 0,
            screenSize = ScreenSize(1080, 2400),
            text = "Freelance Payment\n\$145.98",
            tree = ObservationNode(
                ref = "e0",
                type = "root",
                children = listOf(
                    ObservationNode(
                        ref = "row",
                        type = "RelativeLayout",
                        clickable = true,
                        children = listOf(
                            ObservationNode(text = "Freelance Payment"),
                            ObservationNode(text = "\$145.98"),
                        ),
                    ),
                ),
            ),
        )
        assertEquals(RiskLevel.READ, policy.classify(action, observation))
        assertFalse(policy.requiresApproval(action, observation))
    }

    @Test
    fun a_bare_payment_button_on_a_total_still_asks() {
        val action = Action(kind = "ui.tap", ref = "pay")
        val observation = Observation(
            id = "obs-pay-label",
            timestamp = 0,
            screenSize = ScreenSize(1080, 2400),
            text = "Total \$10.00\nPayment",
            tree = ObservationNode(
                ref = "e0",
                type = "root",
                children = listOf(
                    ObservationNode(ref = "pay", type = "Button", text = "Payment", clickable = true),
                ),
            ),
        )
        assertEquals(RiskLevel.PAYMENT, policy.classify(action, observation))
        assertTrue(policy.requiresApproval(action, observation))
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
    fun an_unlabeled_control_on_a_checkout_screen_still_asks() {
        val observation = Observation(
            id = "obs-blank",
            timestamp = 1,
            screenSize = ScreenSize(1080, 2400),
            text = "Total \$20.00\nOrder",
            tree = ObservationNode(
                type = "root",
                children = listOf(
                    ObservationNode(ref = "target", type = "View", clickable = true),
                ),
            ),
        )
        val action = Action(kind = "ui.tap", ref = "target")
        assertEquals(RiskLevel.PAYMENT, policy.classify(action, observation))
    }

    @Test
    fun an_id_only_pay_button_on_a_total_screen_asks() {
        val observation = Observation(
            id = "obs-id-pay",
            timestamp = 1,
            screenSize = ScreenSize(1080, 2400),
            text = "Total \$19.99",
            tree = ObservationNode(
                type = "root",
                children = listOf(
                    ObservationNode(
                        ref = "target",
                        type = "ImageButton",
                        id = "com.example.shop:id/pay_button",
                        clickable = true,
                    ),
                ),
            ),
        )
        val action = Action(kind = "ui.tap", ref = "target")
        assertEquals(RiskLevel.PAYMENT, policy.classify(action, observation))
    }

    @Test
    fun a_compound_pay_now_label_is_still_a_payment() {
        val observation = Observation(
            id = "obs-compound",
            timestamp = 1,
            screenSize = ScreenSize(1080, 2400),
            tree = ObservationNode(
                type = "root",
                children = listOf(
                    ObservationNode(
                        ref = "total",
                        type = "View",
                        children = listOf(ObservationNode(text = "Total \$5.00")),
                    ),
                    ObservationNode(ref = "target", type = "Button", text = "PayNow", clickable = true),
                ),
            ),
        )
        val action = Action(kind = "ui.tap", ref = "target")
        assertEquals(RiskLevel.PAYMENT, policy.classify(action, observation))
    }

    @Test
    fun a_payment_word_on_the_summary_still_gates_a_confirm_button() {
        val observation = Observation(
            id = "obs-payment-confirm",
            timestamp = 1,
            screenSize = ScreenSize(1080, 2400),
            tree = ObservationNode(
                type = "root",
                children = listOf(
                    ObservationNode(
                        ref = "summary",
                        type = "View",
                        children = listOf(
                            ObservationNode(text = "Total \$10.00"),
                            ObservationNode(text = "Payment"),
                        ),
                    ),
                    ObservationNode(ref = "target", type = "Button", text = "Confirm", clickable = true),
                ),
            ),
        )
        val action = Action(kind = "ui.tap", ref = "target")
        assertEquals(RiskLevel.PAYMENT, policy.classify(action, observation))
    }

    @Test
    fun comment_post_and_reply_actions_ask() {
        val observation = Observation(
            id = "obs-comment",
            timestamp = 1,
            screenSize = ScreenSize(1080, 2400),
            text = "Comments 2\nAdd a thought or question",
            tree = ObservationNode(
                type = "root",
                children = listOf(
                    ObservationNode(ref = "post", type = "Button", text = "Post", clickable = true),
                    ObservationNode(ref = "reply", type = "Button", text = "Reply", clickable = true),
                    ObservationNode(ref = "submit", type = "Button", text = "Submit", clickable = true),
                ),
            ),
        )
        for (ref in listOf("post", "reply", "submit")) {
            val action = Action(kind = "ui.tap", ref = ref)
            assertEquals(RiskLevel.SENSITIVE, policy.classify(action, observation), ref)
            assertTrue(policy.requiresApproval(action, observation), ref)
        }
    }

    @Test
    fun a_generic_submit_without_a_conversation_context_stays_read() {
        val observation = Observation(
            id = "obs-form",
            timestamp = 1,
            screenSize = ScreenSize(1080, 2400),
            text = "Canvas",
            tree = ObservationNode(
                type = "root",
                children = listOf(
                    ObservationNode(ref = "submit", type = "Button", text = "Submit", clickable = true),
                    ObservationNode(ref = "post", type = "Button", text = "Post", clickable = true),
                ),
            ),
        )
        assertEquals(
            RiskLevel.READ,
            policy.classify(Action(kind = "ui.tap", ref = "submit"), observation),
        )
        assertEquals(
            RiskLevel.READ,
            policy.classify(Action(kind = "ui.tap", ref = "post"), observation),
        )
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

    private fun messagesConversation(): Observation = Observation(
        id = "obs-test",
        timestamp = 1,
        screenSize = ScreenSize(1080, 2400),
        app = "com.google.android.apps.messaging",
        tree = ObservationNode(
            type = "root",
            bounds = listOf(0, 0, 1080, 2400),
            children = listOf(
                ObservationNode(
                    ref = "e51",
                    type = "Button",
                    id = "com.google.android.apps.messaging:id/send_message_button_icon",
                    description = "Send",
                    bounds = listOf(900, 2000, 1050, 2150),
                    clickable = true,
                ),
                ObservationNode(
                    ref = "e38",
                    type = "EditText",
                    id = "com.google.android.apps.messaging:id/input_text",
                    text = "Text message",
                    bounds = listOf(100, 2000, 850, 2150),
                    clickable = true,
                    children = listOf(ObservationNode(text = "I'm running late")),
                ),
            ),
        ),
    )

    @Test
    fun a_send_button_tap_in_messages_asks_for_approval() {
        val action = Action(
            kind = "ui.tap",
            ref = "e51",
            app = "com.google.android.apps.messaging",
        )
        val observation = messagesConversation()
        assertEquals(RiskLevel.SENSITIVE, policy.classify(action, observation))
        assertTrue(policy.requiresApproval(action, observation))
        val request = policy.request(action, observation)
        assertEquals("Send this message?", request.title)
        assertEquals(
            "HOPA wants to send the message on this screen. Nothing is sent unless you allow.",
            request.body,
        )
        assertFalse(request.isPayment)
        assertEquals("", request.amount)
        assertEquals("", request.merchant)
        assertEquals("", request.consequence)
        // A trusted app does not downgrade a plain UI tap on the Send control.
        val trusted = ApprovalPolicy().withTrustedApps(listOf("com.google.android.apps.messaging"))
        assertTrue(trusted.requiresApproval(action, observation))
    }

    @Test
    fun a_tap_on_a_message_field_or_bubble_mentioning_send_is_still_read() {
        val field = Action(kind = "ui.tap", ref = "field")
        val bubble = Action(kind = "ui.tap", ref = "bubble")
        val observation = Observation(
            id = "obs-test",
            timestamp = 1,
            screenSize = ScreenSize(1080, 2400),
            tree = ObservationNode(
                type = "root",
                children = listOf(
                    ObservationNode(
                        ref = "field",
                        type = "EditText",
                        text = "please send the address",
                        clickable = true,
                    ),
                    ObservationNode(
                        ref = "bubble",
                        type = "View",
                        clickable = true,
                        children = listOf(ObservationNode(type = "TextView", text = "Can you send it?")),
                    ),
                    ObservationNode(
                        ref = "send",
                        type = "Button",
                        id = "com.google.android.apps.messaging:id/send_message_button_icon",
                        description = "Send",
                        clickable = true,
                    ),
                ),
            ),
        )
        assertEquals(RiskLevel.READ, policy.classify(field, observation))
        assertFalse(policy.requiresApproval(field, observation))
        assertEquals(RiskLevel.READ, policy.classify(bubble, observation))
        assertFalse(policy.requiresApproval(bubble, observation))
    }

    @Test
    fun a_tap_on_a_sender_row_is_read() {
        val action = Action(kind = "ui.tap", ref = "sender")
        val observation = Observation(
            id = "obs-test",
            timestamp = 1,
            screenSize = ScreenSize(1080, 2400),
            tree = ObservationNode(
                type = "root",
                children = listOf(
                    ObservationNode(
                        ref = "sender",
                        type = "Button",
                        id = "com.google.android.gm:id/senders",
                        description = "Sender Dana",
                        text = "Dana",
                        clickable = true,
                    ),
                    ObservationNode(
                        ref = "sent",
                        type = "Button",
                        id = "com.google.android.gm:id/sent_folder",
                        description = "Sent",
                        clickable = true,
                    ),
                ),
            ),
        )
        assertEquals(RiskLevel.READ, policy.classify(action, observation))
        assertFalse(policy.requiresApproval(action, observation))
        val sent = Action(kind = "ui.tap", ref = "sent")
        assertEquals(RiskLevel.READ, policy.classify(sent, observation))
    }

    @Test
    fun a_coordinate_tap_inside_the_send_button_asks() {
        val action = Action(kind = "ui.tap", x = 975, y = 2075)
        val observation = messagesConversation()
        assertEquals(RiskLevel.SENSITIVE, policy.classify(action, observation))
        assertTrue(policy.requiresApproval(action, observation))
        assertEquals("Send this message?", policy.request(action, observation).title)
    }

    @Test
    fun an_outgoing_send_tap_is_never_auto_approved_by_autonomy() {
        val action = Action(kind = "ui.tap", x = 975, y = 2075)
        val observation = messagesConversation()
        val autonomous = ApprovalPolicy(autonomous = true)
        assertTrue(autonomous.requiresApproval(action, observation))
        assertEquals("Send this message?", autonomous.request(action, observation).title)
    }

    @Test
    fun a_tap_elsewhere_on_a_screen_with_a_send_button_is_read() {
        val action = Action(kind = "ui.tap", x = 300, y = 2075)
        val observation = messagesConversation()
        assertEquals(RiskLevel.READ, policy.classify(action, observation))
        assertFalse(policy.requiresApproval(action, observation))
    }

    @Test
    fun a_send_control_labeled_in_chinese_asks() {
        val observation = Observation(
            id = "obs-test",
            timestamp = 1,
            screenSize = ScreenSize(1080, 2400),
            tree = ObservationNode(
                type = "root",
                children = listOf(
                    ObservationNode(ref = "send", type = "Button", text = "发送", clickable = true),
                    ObservationNode(ref = "sendimage", type = "Button", description = "傳送", clickable = true),
                    ObservationNode(ref = "other", type = "Button", text = "收件人", clickable = true),
                ),
            ),
        )
        assertEquals(
            RiskLevel.SENSITIVE,
            policy.classify(Action(kind = "ui.tap", ref = "send"), observation),
        )
        assertEquals(
            RiskLevel.SENSITIVE,
            policy.classify(Action(kind = "ui.tap", ref = "sendimage"), observation),
        )
        assertEquals(
            RiskLevel.READ,
            policy.classify(Action(kind = "ui.tap", ref = "other"), observation),
        )
    }

    @Test
    fun clickable_text_view_send_labels_without_an_id_ask() {
        val observation = Observation(
            id = "obs-test",
            timestamp = 1,
            screenSize = ScreenSize(1080, 2400),
            tree = ObservationNode(
                type = "root",
                children = listOf(
                    ObservationNode(ref = "send", type = "TextView", text = "Send", clickable = true),
                    ObservationNode(ref = "sendmsg", type = "TextView", text = "Send message", clickable = true),
                    ObservationNode(ref = "sendcn", type = "TextView", text = "发送", clickable = true),
                    ObservationNode(ref = "bubble", type = "TextView", text = "Can you send it?", clickable = true),
                    ObservationNode(ref = "plain", type = "TextView", text = "Send"),
                ),
            ),
        )
        val send = Action(kind = "ui.tap", ref = "send")
        assertEquals(RiskLevel.SENSITIVE, policy.classify(send, observation))
        assertTrue(policy.requiresApproval(send, observation))
        assertEquals(
            RiskLevel.SENSITIVE,
            policy.classify(Action(kind = "ui.tap", ref = "sendmsg"), observation),
        )
        assertEquals(
            RiskLevel.SENSITIVE,
            policy.classify(Action(kind = "ui.tap", ref = "sendcn"), observation),
        )
        assertEquals(
            RiskLevel.READ,
            policy.classify(Action(kind = "ui.tap", ref = "bubble"), observation),
        )
        assertEquals(
            RiskLevel.READ,
            policy.classify(Action(kind = "ui.tap", ref = "plain"), observation),
        )
    }
}
