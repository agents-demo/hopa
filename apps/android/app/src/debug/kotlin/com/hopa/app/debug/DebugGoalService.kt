package com.hopa.app.debug

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.hopa.app.HopaApplication
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * Keeps one evaluation goal in the foreground while HOPA's turn runs.
 *
 * A broadcast receiver's goAsync() window is about 60 seconds before Android
 * kills the background process as an ANR; a multi-step model turn can take
 * minutes. This debug-only service owns the work and a quiet notification, so
 * resetting or switching apps does not take the run down halfway.
 */
class DebugGoalService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val incoming = intent
        if (incoming == null) {
            stopSelf()
            return START_NOT_STICKY
        }
        ensureChannel()
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
        } else {
            0
        }
        ServiceCompat.startForeground(this, NOTIFICATION_ID, ongoing(), type)
        val app = applicationContext as HopaApplication
        val goal = DebugGoal()
        val requestId = startId
        scope.launch {
            try {
                if (incoming.action == DebugGoal.ACTION_CONFIGURE) {
                    goal.configureFromService(app, incoming)
                } else {
                    goal.runFromService(app, incoming)
                }
            } finally {
                ServiceCompat.stopForeground(this@DebugGoalService, ServiceCompat.STOP_FOREGROUND_REMOVE)
                stopSelf(requestId)
            }
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    private fun ensureChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
            return
        }
        val manager = getSystemService(NotificationManager::class.java)
        if (manager.getNotificationChannel(CHANNEL) != null) {
            return
        }
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL, "Evaluation runs", NotificationManager.IMPORTANCE_LOW).apply {
                description = "Shown while a benchmark goal is running."
                setShowBadge(false)
            },
        )
    }

    private fun ongoing(): Notification =
        Notification.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_notify_sync)
            .setContentTitle("HOPA evaluation")
            .setContentText("A benchmark goal is running.")
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setCategory(Notification.CATEGORY_PROGRESS)
            .build()

    companion object {
        private const val CHANNEL = "hopa_eval"
        private const val NOTIFICATION_ID = 1017

        fun start(context: Context, received: Intent) {
            val service = Intent(context, DebugGoalService::class.java).apply {
                action = received.action
                if (received.extras != null) {
                    putExtras(received.extras!!)
                }
            }
            ContextCompat.startForegroundService(context, service)
        }
    }
}
