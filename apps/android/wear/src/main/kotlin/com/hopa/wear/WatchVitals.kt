package com.hopa.wear

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.Dispatchers

/**
 * One heart-rate reading, taken right after a dictation. No background
 * monitoring: the watch only reads the sensor when the person just asked
 * something, and a missing sensor or permission is simply no context.
 */
object WatchVitals {
    suspend fun heartRate(context: Context, timeoutMillis: Long = 6_000L): Int? =
        withContext(Dispatchers.Default) {
            val manager = context.getSystemService(SensorManager::class.java) ?: return@withContext null
            val sensor = manager.getDefaultSensor(Sensor.TYPE_HEART_RATE) ?: return@withContext null
            var bpm = 0
            val listener = object : SensorEventListener {
                override fun onSensorChanged(event: SensorEvent) {
                    if (bpm == 0 && event.values.isNotEmpty()) {
                        bpm = event.values[0].toInt()
                    }
                }

                override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
            }
            val registered = runCatching {
                manager.registerListener(listener, sensor, SensorManager.SENSOR_DELAY_NORMAL)
            }.getOrDefault(false)
            if (!registered) return@withContext null
            try {
                withTimeoutOrNull(timeoutMillis) {
                    while (bpm == 0) delay(200)
                }
            } finally {
                runCatching { manager.unregisterListener(listener) }
            }
            bpm.takeIf { it in 30..220 }
        }
}
