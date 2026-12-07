package com.hopa.app.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.google.android.gms.wearable.Wearable
import com.hopa.app.HopaApplication
import com.hopa.app.MainActivity
import com.hopa.app.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * A bounded run in the foreground: one ongoing notification, a Stop action and
 * a 120 s cap enforced by the caller.
 */
class RunService : Service() {
    private val watchdog = Handler(Looper.getMainLooper())
    private val life = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var idleWatch: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            (application as HopaApplication).container.runGate.cancel()
            stopSelf()
            return START_NOT_STICKY
        }
        val watchdogMillis = intent?.getLongExtra(EXTRA_WATCHDOG_MILLIS, WATCHDOG_MS) ?: WATCHDOG_MS
        val stopText = intent?.getStringExtra(EXTRA_STOP_TEXT) ?: DEFAULT_STOP_TEXT
        ensureChannel(this)
        startedAt = System.currentTimeMillis()
        lastText = stopText
        val notification: Notification = ongoing(this, stopText, startedAt)

        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_SHORT_SERVICE
        } else {
            0
        }
        ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, type)
        gate.foregrounded()
        publish(this, working = true, line = "Starting…")
        // A shortService that is still running after three minutes is a system
        // error ("did not stop within a timeout"). The overlay run is capped at
        // 170 s and this watchdog at 175 s; this is the belt-and-braces stop for
        // a turn that leaked its finally.
        watchdog.removeCallbacksAndMessages(null)
        watchdog.postDelayed({ stopSelf() }, watchdogMillis)
        // The run may end before this start is delivered. The caller withholds
        // its stop in that case, so the service itself has to leave once the
        // gate is free: an immediate check would only see the race.
        idleWatch?.cancel()
        idleWatch = life.launch {
            (application as HopaApplication).container.runGate.state.first { !it.busy }
            stopSelf()
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        // A destroyed service has no start left to honour; never let a stale
        // promise block the next stop call.
        gate.foregrounded()
        idleWatch?.cancel()
        life.cancel()
        watchdog.removeCallbacksAndMessages(null)
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        startedAt = 0L
        publish(this, working = false, line = "")
        super.onDestroy()
    }

    companion object {
        private const val CHANNEL = "hopa_runs"
        private const val NOTIFICATION_ID = 1001
        private const val ACTION_STOP = "com.hopa.app.STOP_RUN"
        private const val EXTRA_WATCHDOG_MILLIS = "com.hopa.app.EXTRA_WATCHDOG_MILLIS"
        private const val EXTRA_STOP_TEXT = "com.hopa.app.EXTRA_STOP_TEXT"
        /** Short of the three-minute shortService limit, longer than the run cap. */
        private const val WATCHDOG_MS = 150_000L
        private const val DEFAULT_STOP_TEXT = "The run stops on its own after two minutes."
        private const val STATUS_PATH = "/hopa/status"

        private val gate = ForegroundStartGate()

        /**
         * Tells a paired watch where the run is. No watch, no Play services or a
         * dead node: silence, never a crash.
         */
        private fun publish(context: Context, working: Boolean, line: String) {
            // `working|<startedAt>|<line>` so the watch can run its own timer
            // between messages instead of one send per second.
            val since = if (working) startedAt else 0L
            val payload = "${if (working) "working" else "idle"}|$since|$line"
            lastPayload = payload
            runCatching {
                val messages = Wearable.getMessageClient(context)
                Wearable.getNodeClient(context).connectedNodes.addOnSuccessListener { nodes ->
                    nodes.forEach { node ->
                        runCatching {
                            messages.sendMessage(node.id, STATUS_PATH, payload.toByteArray())
                        }
                    }
                }
            }
        }

        /**
         * What the watch should show right now. A watch that opens the app
         * misses every earlier message, so it asks once on start.
         */
        fun statusPayload(): String = lastPayload

        /** The last status sent, replayed to a watch that just connected. */
        private var lastPayload = "idle|0|"

        /** When the current run started, for the live timer in the card. */
        private var startedAt = 0L

        /** The last line shown, so a repeated stage does not repost the card. */
        private var lastText = ""

        /** The ongoing card: quiet, with Open and Stop, counting up. */
        private fun ongoing(context: Context, text: String, since: Long): Notification {
            ensureChannel(context)
            val open = PendingIntent.getActivity(
                context,
                0,
                Intent(context, MainActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
                PendingIntent.FLAG_IMMUTABLE,
            )
            val stop = PendingIntent.getService(
                context,
                1,
                Intent(context, RunService::class.java).setAction(ACTION_STOP),
                PendingIntent.FLAG_IMMUTABLE,
            )
            return NotificationCompat.Builder(context, CHANNEL)
                .setSmallIcon(android.R.drawable.stat_notify_sync)
                .setContentTitle("HOPA is working")
                .setContentText(text)
                .setStyle(NotificationCompat.BigTextStyle().bigText(text))
                .setContentIntent(open)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setShowWhen(true)
                .setWhen(since)
                .setUsesChronometer(true)
                // Wear mirrors a progress card with its actions; the category
                // is what makes the watch show a live card instead of a chip.
                .setCategory(NotificationCompat.CATEGORY_PROGRESS)
                .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
                .addAction(0, "Open", open)
                .addAction(0, "Stop", stop)
                .build()
        }

        private fun ensureChannel(context: Context) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
                return
            }
            val manager = context.getSystemService(NotificationManager::class.java)
            if (manager.getNotificationChannel(CHANNEL) != null) {
                return
            }
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL, "Runs", NotificationManager.IMPORTANCE_LOW).apply {
                    description = "Shown while HOPA is working on a task."
                    setShowBadge(false)
                },
            )
        }

        /** The run moved on to another stage: refresh the same card, keep the
         * timer. A no-op when no run is on screen, so callers never have to
         * check.
         */
        fun update(context: Context, text: String) {
            val clean = text.trim()
            if (clean.isEmpty() || clean == lastText || startedAt == 0L) {
                return
            }
            lastText = clean
            val manager = context.getSystemService(NotificationManager::class.java) ?: return
            runCatching { manager.notify(NOTIFICATION_ID, ongoing(context, clean, startedAt)) }
            publish(context, working = true, line = clean)
        }

        /**
         * Starts the run service and records the outstanding foreground
         * promise. A caller that stops immediately must use [stop], which
         * withholds the stop until the service has foregrounded.
         */
        fun start(
            context: Context,
            watchdogMillis: Long = WATCHDOG_MS,
            stopText: String = DEFAULT_STOP_TEXT,
        ) {
            gate.requested()
            ContextCompat.startForegroundService(
                context,
                Intent(context, RunService::class.java)
                    .putExtra(EXTRA_WATCHDOG_MILLIS, watchdogMillis)
                    .putExtra(EXTRA_STOP_TEXT, stopText),
            )
        }

        /**
         * Stops the run service once its start has foregrounded. When the run
         * ended before the service was created, the service's own idle check
         * stops it instead of a stop here killing the process.
         */
        fun stop(context: Context) {
            if (!gate.mayStop()) return
            runCatching { context.stopService(Intent(context, RunService::class.java)) }
        }
    }
}
