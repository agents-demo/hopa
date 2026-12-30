package com.hopa.embed

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.drawable.Icon
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import com.hopa.capabilities.accessibility.overlay.OverlayTexts
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

/**
 * Foreground shortService that keeps an embedded turn alive while the caller's
 * Activity or WebView is paused (FR-004). The turn host owns the queue, the
 * shared gate and the event log; this service owns the foreground lifetime,
 * its bounded timer, and Stop/watchdog cancellation for chat, overlay and
 * delivered remote runs.
 */
class EmbeddedRunService : Service() {
    private val mainHandler = Handler(Looper.getMainLooper())
    private var foregroundBudget: RunForegroundBudget? = null

    private val idleListener: () -> Unit = {
        mainHandler.post {
            val host = activeHost
            if (host == null || !host.isBusy) stopSelf()
        }
    }

    private val watchdog = Runnable {
        activeHost?.stopAll()
    }

    private var idleRegistered = false
    private var foregrounded = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val host = activeHost
        if (intent?.action == ACTION_STOP) {
            if (host == null) {
                stopSelf(startId)
            } else {
                host.stopAll()
                if (!host.isBusy) stopSelf(startId)
            }
            return START_NOT_STICKY
        }
        if (host == null) {
            stopSelf(startId)
            return START_NOT_STICKY
        }
        val watchdogMillis = intent?.getLongExtra(EXTRA_WATCHDOG_MILLIS, WATCHDOG_MS) ?: WATCHDOG_MS
        val budget = foregroundBudget ?: RunForegroundBudget(watchdogMillis).also {
            foregroundBudget = it
        }
        val now = SystemClock.elapsedRealtime()
        if (budget.begin(now)) {
            ensureChannel(this)
            val notification = ongoing(this)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                startForeground(
                    NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_SHORT_SERVICE,
                )
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
            foregrounded = true
            val remaining = budget.remainingMillis(now) ?: watchdogMillis
            mainHandler.removeCallbacks(watchdog)
            mainHandler.postDelayed(watchdog, remaining)
        }
        if (!idleRegistered) {
            host.addIdleListener(idleListener)
            idleRegistered = true
        }
        if (!host.isBusy) stopSelf(startId)
        return START_NOT_STICKY
    }

    override fun onTimeout(startId: Int) {
        onForegroundTimeout()
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        onForegroundTimeout()
    }

    private fun onForegroundTimeout() {
        activeHost?.stopAll()
        stopSelf()
    }

    override fun onDestroy() {
        mainHandler.removeCallbacks(watchdog)
        if (idleRegistered) {
            activeHost?.removeIdleListener(idleListener)
            idleRegistered = false
        }
        activeHost?.stopAll()
        if (foregrounded) {
            stopForeground(STOP_FOREGROUND_REMOVE)
            foregrounded = false
        }
        super.onDestroy()
    }

    companion object {
        private const val CHANNEL = "hopa_embed_runs"
        private const val NOTIFICATION_ID = 2001
        private const val ACTION_STOP = "com.hopa.embed.STOP_RUN"
        private const val EXTRA_WATCHDOG_MILLIS = "com.hopa.embed.EXTRA_WATCHDOG_MILLIS"
        private const val WATCHDOG_MS = 150_000L

        /** One process scope for turns and approval collection. */
        internal val turnScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

        @Volatile
        internal var activeHost: EmbeddedTurnHost? = null

        internal fun start(context: Context, watchdogMillis: Long = WATCHDOG_MS) {
            val app = context.applicationContext ?: context
            runCatching {
                app.startForegroundService(
                    Intent(app, EmbeddedRunService::class.java)
                        .putExtra(EXTRA_WATCHDOG_MILLIS, watchdogMillis),
                )
            }
        }

        /**
         * Stops only when nothing holds the gate; while an overlay or chat run is
         * active the service's idle listener stops it once the gate frees.
         */
        internal fun stop(context: Context) {
            val host = activeHost
            if (host != null && host.isBusy) return
            val app = context.applicationContext ?: context
            runCatching { app.stopService(Intent(app, EmbeddedRunService::class.java)) }
        }

        private fun ensureChannel(context: Context) {
            val manager = context.getSystemService(NotificationManager::class.java) ?: return
            if (manager.getNotificationChannel(CHANNEL) != null) return
            val texts = OverlayTexts.from(context)
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL, texts.serviceChannelName, NotificationManager.IMPORTANCE_LOW).apply {
                    description = texts.serviceChannelDescription
                    setShowBadge(false)
                },
            )
        }

        private fun ongoing(context: Context): Notification {
            val texts = OverlayTexts.from(context)
            val stop = PendingIntent.getService(
                context,
                1,
                Intent(context, EmbeddedRunService::class.java).setAction(ACTION_STOP),
                PendingIntent.FLAG_IMMUTABLE,
            )
            val stopAction = Notification.Action.Builder(
                Icon.createWithResource(context, android.R.drawable.ic_media_pause),
                texts.serviceStop,
                stop,
            ).build()
            return Notification.Builder(context, CHANNEL)
                .setSmallIcon(android.R.drawable.stat_notify_sync)
                .setContentTitle(texts.serviceTitle)
                .setContentText(texts.serviceText)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .addAction(stopAction)
                .build()
        }
    }
}
