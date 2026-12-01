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
        ensureChannel()
        val open = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE,
        )
        val stop = PendingIntent.getService(
            this,
            1,
            Intent(this, RunService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE,
        )
        val notification: Notification = NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_notify_sync)
            .setContentTitle("HOPA is working")
            .setContentText("The run stops on its own after two minutes.")
            .setContentIntent(open)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .addAction(0, "Stop", stop)
            .build()

        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_SHORT_SERVICE
        } else {
            0
        }
        ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, type)
        gate.foregrounded()
        // A shortService that is still running after three minutes is a system
        // error ("did not stop within a timeout"). The run is capped at 120 s;
        // this is the belt-and-braces stop for a turn that leaked its finally.
        watchdog.removeCallbacksAndMessages(null)
        watchdog.postDelayed({ stopSelf() }, WATCHDOG_MS)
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
            NotificationChannel(CHANNEL, "Runs", NotificationManager.IMPORTANCE_LOW).apply {
                description = "Shown while HOPA is working on a task."
                setShowBadge(false)
            },
        )
    }

    companion object {
        private const val CHANNEL = "hopa_runs"
        private const val NOTIFICATION_ID = 1001
        private const val ACTION_STOP = "com.hopa.app.STOP_RUN"
        /** Short of the three-minute shortService limit, longer than the run cap. */
        private const val WATCHDOG_MS = 150_000L

        private val gate = ForegroundStartGate()

        /**
         * Starts the run service and records the outstanding foreground
         * promise. A caller that stops immediately must use [stop], which
         * withholds the stop until the service has foregrounded.
         */
        fun start(context: Context) {
            gate.requested()
            ContextCompat.startForegroundService(context, Intent(context, RunService::class.java))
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
