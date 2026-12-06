package com.hopa.feature.car

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.pm.PackageManager

/**
 * A phone handoff for anything the car must not finish itself.
 *
 * The car posts a local notification that opens HOPA on the phone. The car
 * screen only says that the task was handed off; it never posts a payment,
 * enters a card or claims a booking was completed.
 */
class CarHandoffCenter(private val context: Context) {
    fun send(handoff: CarHandoff): Boolean {
        if (!CarPolicy.canHandOff(handoff.task)) {
            return false
        }
        if (context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            return false
        }
        val launch = context.packageManager.getLaunchIntentForPackage(context.packageName)
            ?: return false
        launch.putExtra(EXTRA_HANDOFF, handoff.id)
        launch.putExtra(EXTRA_TASK, handoff.task)
        if (handoff.place != null) {
            launch.putExtra(EXTRA_PLACE, handoff.place.id)
        }
        val pending = PendingIntent.getActivity(
            context,
            handoff.id.hashCode(),
            launch,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val manager = context.getSystemService(NotificationManager::class.java) ?: return false
        manager.createNotificationChannel(
            NotificationChannel(
                CHANNEL,
                "HOPA Drive handoff",
                NotificationManager.IMPORTANCE_DEFAULT,
            ),
        )
        val notification = Notification.Builder(context, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_menu_mylocation)
            .setContentTitle("Finish in HOPA")
            .setContentText(handoff.task.take(80))
            .setContentIntent(pending)
            .setAutoCancel(true)
            .build()
        manager.notify(handoff.id.hashCode(), notification)
        return true
    }

    private companion object {
        const val CHANNEL = "hopa_drive_handoff"
        const val EXTRA_HANDOFF = "hopa.car.handoff"
        const val EXTRA_TASK = "hopa.car.task"
        const val EXTRA_PLACE = "hopa.car.place"
    }
}
