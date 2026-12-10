package com.hopa.wear

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * The last status the phone sent, kept on the watch. A DataItem is delivered
 * whenever the two are connected, even if this app is closed, so the next open
 * shows where the run is instead of "Waiting for the phone".
 */
object WatchCache {
    private const val PREFS = "watch_state"
    private const val KEY = "payload"

    private val _payload = MutableStateFlow<String?>(null)
    val payload: StateFlow<String?> = _payload

    private var loaded = false

    fun load(context: Context): String? {
        if (!loaded) {
            loaded = true
            val stored = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getString(KEY, null)
            if (stored != null) _payload.value = stored
        }
        return _payload.value
    }

    fun store(context: Context, payload: String) {
        if (_payload.value == payload) return
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY, payload)
            .apply()
        _payload.value = payload
    }
}
