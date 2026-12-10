package com.hopa.feature.car

/**
 * The car is a glanceable remote, not an agent. Anything that needs a payment,
 * card entry, checkout or an irreversible purchase stays on the phone.
 */
object CarPolicy {
    private val phoneOnly = listOf(
        "pay",
        "payment",
        "card",
        "checkout",
        "buy",
        "purchase",
        "order",
        "subscribe",
    )

    fun canHandOff(task: String): Boolean {
        val lower = task.lowercase()
        return phoneOnly.none { lower.contains(it) } && task.isNotBlank()
    }

    fun isExpired(handoff: CarHandoff, now: Long, ttlMillis: Long = TTL_MILLIS): Boolean =
        now - handoff.createdAt > ttlMillis

    const val TTL_MILLIS = 10L * 60L * 1_000L
}
