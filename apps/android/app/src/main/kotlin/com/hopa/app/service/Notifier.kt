package com.hopa.app.service

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.hopa.app.MainActivity

/** The small "can I show a notification" helper used by Settings. */
object Notifier {
    private const val CHANNEL = "hopa_test"
    private const val ID = 2001
    private const val ANSWER_CHANNEL = "hopa_answers"
    private const val ANSWER_QUIET_CHANNEL = "hopa_answers_quiet"
    private const val ANSWER_ID = 2002
    private const val WAKE_CHANNEL = "hopa_backend"
    private const val WAKE_ID = 2003
    private const val APPROVAL_CHANNEL = "hopa_approvals"
    private const val APPROVAL_ID = 2004
    private const val FILE_CHANNEL = "hopa_files"
    private const val FILE_ID = 2005

    fun permissionGranted(context: Context): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED

    /** Quiet answers get their own channel: importance is fixed at creation. */
    private fun answerChannel(quiet: Boolean): String =
        if (quiet) ANSWER_QUIET_CHANNEL else ANSWER_CHANNEL

    /** "Your answer is ready", with the answer itself as the text. */
    fun postAnswer(context: Context, text: String): Boolean {
        if (!permissionGranted(context) || text.isBlank()) {
            return false
        }
        val manager = context.getSystemService(NotificationManager::class.java)
        // A workout keeps the answer but drops the buzz: the person is busy,
        // not unreachable, and the card is still in the shade afterwards.
        val quiet = WatchVitals.training()
        val channel = answerChannel(quiet)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            if (manager.getNotificationChannel(channel) == null) {
                manager.createNotificationChannel(
                    NotificationChannel(
                        channel,
                        if (quiet) "Answers (quiet)" else "Answers",
                        if (quiet) {
                            NotificationManager.IMPORTANCE_LOW
                        } else {
                            NotificationManager.IMPORTANCE_DEFAULT
                        },
                    ).apply { description = "Shown when a run finishes in another app" },
                )
            }
        }
        val notification = NotificationCompat.Builder(context, channel)
            .setSmallIcon(android.R.drawable.stat_notify_chat)
            .setContentTitle("HOPA has an answer")
            .setContentText(text.replace('\n', ' ').take(120))
            .setStyle(
                NotificationCompat.BigTextStyle().bigText(text.take(600)),
            )
            .setAutoCancel(true)
            .setContentIntent(
                android.app.PendingIntent.getActivity(
                    context,
                    3,
                    android.content.Intent(context, MainActivity::class.java)
                        .addFlags(android.content.Intent.FLAG_ACTIVITY_SINGLE_TOP),
                    android.app.PendingIntent.FLAG_IMMUTABLE,
                ),
            )
            .build()
        manager.notify(ANSWER_ID, notification)
        return true
    }

    /** A wake arrived and HOPA is not on screen: say only that it is checking. */
    fun postWake(context: Context): Boolean {
        if (!permissionGranted(context)) {
            return false
        }
        val manager = context.getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            if (manager.getNotificationChannel(WAKE_CHANNEL) == null) {
                manager.createNotificationChannel(
                    NotificationChannel(
                        WAKE_CHANNEL,
                        "Tasks",
                        NotificationManager.IMPORTANCE_DEFAULT,
                    ).apply { description = "Shown when a task arrives while HOPA is closed" },
                )
            }
        }
        val notification = NotificationCompat.Builder(context, WAKE_CHANNEL)
            .setSmallIcon(android.R.drawable.stat_notify_sync)
            .setContentTitle("HOPA is checking for a task")
            .setContentText("A task arrived for this phone.")
            .setAutoCancel(true)
            .setContentIntent(
                android.app.PendingIntent.getActivity(
                    context,
                    4,
                    android.content.Intent(context, MainActivity::class.java)
                        .addFlags(android.content.Intent.FLAG_ACTIVITY_SINGLE_TOP),
                    android.app.PendingIntent.FLAG_IMMUTABLE,
                ),
            )
            .build()
        manager.notify(WAKE_ID, notification)
        return true
    }

    /** A run waits on an approval but HOPA is not on screen. */
    fun postApproval(context: Context): Boolean {
        if (!permissionGranted(context)) {
            return false
        }
        val manager = context.getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            if (manager.getNotificationChannel(APPROVAL_CHANNEL) == null) {
                manager.createNotificationChannel(
                    NotificationChannel(
                        APPROVAL_CHANNEL,
                        "Approvals",
                        NotificationManager.IMPORTANCE_HIGH,
                    ).apply { description = "Shown when a task waits for your OK" },
                )
            }
        }
        val open = android.app.PendingIntent.getActivity(
            context,
            5,
            android.content.Intent(context, MainActivity::class.java)
                .addFlags(android.content.Intent.FLAG_ACTIVITY_SINGLE_TOP),
            android.app.PendingIntent.FLAG_IMMUTABLE,
        )
        val notification = NotificationCompat.Builder(context, APPROVAL_CHANNEL)
            .setSmallIcon(android.R.drawable.stat_notify_sync)
            .setContentTitle("HOPA needs your OK")
            .setContentText("A task is waiting for you to approve a step.")
            .setContentIntent(open)
            .setAutoCancel(true)
            // Shown on a paired watch too; approving stays on the phone.
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .addAction(0, "Open", open)
            .build()
        manager.notify(APPROVAL_ID, notification)
        // The watch shows the same sentence and one way out: open the phone.
        WatchStatus.publish(
            context,
            WatchStatus.payload(
                state = WatchStatus.NEEDS,
                line = "HOPA needs your OK",
                detail = "A task is waiting for you to approve a step.",
            ),
        )
        return true
    }

    /** A file arrived but no app accepts the share sheet: say only that it is saved. */
    fun postReceivedFile(context: Context): Boolean {
        if (!permissionGranted(context)) {
            return false
        }
        val manager = context.getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            if (manager.getNotificationChannel(FILE_CHANNEL) == null) {
                manager.createNotificationChannel(
                    NotificationChannel(
                        FILE_CHANNEL,
                        "Files",
                        NotificationManager.IMPORTANCE_DEFAULT,
                    ).apply { description = "Shown when a received file is saved" },
                )
            }
        }
        val notification = NotificationCompat.Builder(context, FILE_CHANNEL)
            .setSmallIcon(android.R.drawable.stat_notify_sync)
            .setContentTitle("HOPA received a file")
            .setContentText("The file is saved on this phone.")
            .setAutoCancel(true)
            .setContentIntent(
                android.app.PendingIntent.getActivity(
                    context,
                    6,
                    android.content.Intent(context, MainActivity::class.java)
                        .addFlags(android.content.Intent.FLAG_ACTIVITY_SINGLE_TOP),
                    android.app.PendingIntent.FLAG_IMMUTABLE,
                ),
            )
            .build()
        manager.notify(FILE_ID, notification)
        return true
    }

    fun postTest(context: Context): Boolean {
        if (!permissionGranted(context)) {
            return false
        }
        val manager = context.getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            if (manager.getNotificationChannel(CHANNEL) == null) {
                manager.createNotificationChannel(
                    NotificationChannel(
                        CHANNEL,
                        "Tests",
                        NotificationManager.IMPORTANCE_DEFAULT,
                    ),
                )
            }
        }
        val notification = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_notify_chat)
            .setContentTitle("HOPA test notification")
            .setContentText("Notifications work. This one is not a run.")
            .setAutoCancel(true)
            .setContentIntent(
                android.app.PendingIntent.getActivity(
                    context,
                    2,
                    android.content.Intent(context, MainActivity::class.java),
                    android.app.PendingIntent.FLAG_IMMUTABLE,
                ),
            )
            .build()
        manager.notify(ID, notification)
        return true
    }
}
