package com.hopa.wear

import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import com.google.android.gms.wearable.DataEvent
import com.google.android.gms.wearable.DataEventBuffer
import com.google.android.gms.wearable.MessageEvent
import com.google.android.gms.wearable.WearableListenerService
import androidx.wear.tiles.TileService
import android.content.ComponentName
import androidx.wear.watchface.complications.datasource.ComplicationDataSourceUpdateRequester

/**
 * Keeps the watch's copy of the run state, screen on or off. A DataItem lands
 * here even when the app is closed, which is what makes the next open instant
 * and the "done" buzz possible while the wrist is down.
 */
class WatchStateService : WearableListenerService() {
    override fun onMessageReceived(event: MessageEvent) {
        if (event.path != WearWire.STATUS_PATH) return
        handle(String(event.data), fromData = false)
    }

    override fun onDataChanged(events: DataEventBuffer) {
        events.forEach { event ->
            val item = event.dataItem
            if (event.type != DataEvent.TYPE_CHANGED || item.uri.path != WearWire.STATE_PATH) {
                return@forEach
            }
            val raw = item.data?.let { String(it) } ?: return@forEach
            handle(raw, fromData = true)
        }
    }

    private fun handle(raw: String, fromData: Boolean) {
        val previous = WatchCache.load(this)?.let(WearWire::parse)
        val next = WearWire.parse(raw)
        WatchCache.store(this, raw)
        // One tap on the wrist when the phone needs a decision, or when a run
        // ends while the person is not looking.
        val finished = previous?.state == WearWire.WORKING && next.state == WearWire.IDLE
        if (next.state == WearWire.NEEDS || (finished && !fromData)) {
            buzz()
        }
        // The tile is a snapshot; ask the system to redraw it.
        runCatching {
            TileService.getUpdater(this).requestUpdate(HopaTileService::class.java)
        }
        // Same for the watch face slot.
        runCatching {
            ComplicationDataSourceUpdateRequester.create(
                this,
                ComponentName(this, HopaComplication::class.java),
            ).requestUpdateAll()
        }
    }

    private fun buzz() {
        runCatching {
            val effect = VibrationEffect.createOneShot(140, VibrationEffect.DEFAULT_AMPLITUDE)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                getSystemService(VibratorManager::class.java)?.defaultVibrator?.vibrate(effect)
            } else {
                @Suppress("DEPRECATION")
                getSystemService(Vibrator::class.java)?.vibrate(effect)
            }
        }
    }
}
