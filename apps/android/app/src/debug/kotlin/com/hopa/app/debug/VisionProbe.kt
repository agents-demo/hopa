package com.hopa.app.debug

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import com.hopa.capabilities.accessibility.tree.AccessibilityDevice
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * Debug-only probe: runs the real vision capture in HOPA's own process, where
 * the accessibility service lives. The result goes to logcat as
 * `vision=<bytes|null> blocked=<true|false>`; the 8.2.1 device check reads it.
 */
class VisionProbe : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val device = AccessibilityDevice(context, ocrEnabled = { true })
                // The turn observes first, then asks for a frame, so the probe
                // follows the same order.
                val observation = device.observe()
                val frame = device.screenshotForVision()
                val blocked = observation.text.contains("screen capture blocked")
                Log.i(TAG, "vision=${frame?.size ?: "null"} blocked=$blocked")
            } catch (error: Exception) {
                Log.i(TAG, "vision=error blocked=false error=${error.message}")
            } finally {
                pending.finish()
            }
        }
    }

    private companion object {
        const val TAG = "HopaVisionProbe"
    }
}
