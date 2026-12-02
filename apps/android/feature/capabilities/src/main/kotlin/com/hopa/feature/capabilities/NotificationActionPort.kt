package com.hopa.feature.capabilities

/** One action a notification offers; [needsText] means a reply field must open first. */
data class NotificationAction(
    val label: String,
    val needsText: Boolean = false,
)

sealed interface NotificationActionResult {
    data object Done : NotificationActionResult
    data object RefusedPayment : NotificationActionResult
    data object NeedsText : NotificationActionResult
    data class Failed(val message: String) : NotificationActionResult
}

/** Runs a notification's own action without ever touching a payment. */
interface NotificationActionPort {
    /** Live actions for this notification key; empty when it is no longer open. */
    fun actions(key: String): List<NotificationAction>

    /** Sends the action; [text] is required when the action carries a RemoteInput. */
    suspend fun run(key: String, index: Int, text: String?): NotificationActionResult
}
