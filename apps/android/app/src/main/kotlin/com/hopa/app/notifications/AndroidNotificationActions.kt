package com.hopa.app.notifications

import android.app.PendingIntent
import android.app.RemoteInput
import android.content.Context
import android.content.Intent
import android.os.Bundle
import com.hopa.feature.capabilities.NotificationAction
import com.hopa.feature.capabilities.NotificationActionPort
import com.hopa.feature.capabilities.NotificationActionResult
import com.hopa.stores.NotificationActionRules
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Sends a notification's own action, never a payment.
 *
 * The live [StatusBarNotification] is the only source of a PendingIntent; it is
 * held in memory by the listener and gone after a process death. A reply action
 * carries a RemoteInput, so the text the person types is attached before send.
 */
class AndroidNotificationActions(
    private val context: Context,
) : NotificationActionPort {
    override fun actions(key: String): List<NotificationAction> {
        val sbn = HopaNotificationListener.live(key) ?: return emptyList()
        return sbn.notification.actions.orEmpty()
            .map { action ->
                NotificationAction(
                    label = action.title?.toString().orEmpty(),
                    needsText = !action.remoteInputs.isNullOrEmpty(),
                )
            }
            .filter { it.label.isNotBlank() }
    }

    override suspend fun run(
        key: String,
        index: Int,
        text: String?,
    ): NotificationActionResult = withContext(Dispatchers.IO) {
        val sbn = HopaNotificationListener.live(key)
            ?: return@withContext NotificationActionResult.Failed(
                "That notification is no longer open.",
            )
        val action = sbn.notification.actions?.getOrNull(index)
            ?: return@withContext NotificationActionResult.Failed("That action is gone.")
        val label = action.title?.toString().orEmpty()
        if (NotificationActionRules.isPayment(label)) {
            return@withContext NotificationActionResult.RefusedPayment
        }
        val remote = action.remoteInputs
        if (!remote.isNullOrEmpty()) {
            if (text.isNullOrBlank()) {
                return@withContext NotificationActionResult.NeedsText
            }
            val results = Bundle().apply {
                remote.forEach { putCharSequence(it.resultKey, text) }
            }
            val intent = Intent().apply {
                RemoteInput.addResultsToIntent(remote, this, results)
            }
            return@withContext try {
                action.actionIntent.send(context, 0, intent)
                NotificationActionResult.Done
            } catch (_: PendingIntent.CanceledException) {
                NotificationActionResult.Failed("The app canceled that action; open it to reply.")
            }
        }
        try {
            action.actionIntent.send()
            NotificationActionResult.Done
        } catch (_: PendingIntent.CanceledException) {
            NotificationActionResult.Failed("The app canceled that action; open it to act.")
        }
    }
}
