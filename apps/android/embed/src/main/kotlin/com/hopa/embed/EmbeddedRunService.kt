package com.hopa.embed

import android.app.Service
import android.content.Intent
import android.os.IBinder

/**
 * Foreground service declared by :embed's manifest (FR-004).
 *
 * Placeholder only: T105 replaces this with the run gate, per-turn event log
 * and turn host that HopaEngine starts. It exists now so the manifest class
 * resolves and the module builds.
 */
class EmbeddedRunService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        stopSelf(startId)
        return START_NOT_STICKY
    }
}
