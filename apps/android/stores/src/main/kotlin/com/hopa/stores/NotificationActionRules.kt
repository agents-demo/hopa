package com.hopa.stores

/**
 * Which notification actions a tap may run.
 *
 * Payments and orders stay out: a notification button is not an approval sheet.
 * The check is conservative on purpose; a wrong "pay" is worse than a refusal
 * the person can repeat from the app.
 */
object NotificationActionRules {
    private val MONEY = listOf(
        "pay",
        "buy",
        "purchase",
        "checkout",
        "place order",
        "confirm payment",
        "subscribe",
    )

    fun isPayment(label: String): Boolean {
        val text = label.trim().lowercase()
        if (text.isEmpty()) {
            return false
        }
        return MONEY.any { text.contains(it) }
    }
}
