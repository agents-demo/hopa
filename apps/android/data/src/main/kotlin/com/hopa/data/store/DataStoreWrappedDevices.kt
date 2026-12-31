package com.hopa.data.store

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val Context.wrappedDevicesDataStore by preferencesDataStore(name = "hopa_wrapped_devices")

/**
 * D6's local record: the devices this phone wrapped the personal key to,
 * keyed by account (the account's personal group id) and device id.
 *
 * Entries are stored as one `account:device` string in a string set so a
 * single DataStore file covers every account, and sign-out can drop the whole
 * set without knowing the account keys. Device ids are UUIDs and never contain
 * the separator.
 */
class DataStoreWrappedDevices(
    private val context: Context,
) {
    suspend fun list(account: String): Set<String> {
        val prefix = "$account:"
        return context.wrappedDevicesDataStore.data
            .map { prefs -> prefs[WRAPPED] ?: emptySet() }
            .first()
            .filter { it.startsWith(prefix) }
            .mapTo(linkedSetOf()) { it.removePrefix(prefix) }
            .filterTo(linkedSetOf()) { it.isNotBlank() }
    }

    suspend fun add(account: String, deviceId: String) {
        if (account.isBlank() || deviceId.isBlank()) return
        context.wrappedDevicesDataStore.edit { prefs ->
            val current = prefs[WRAPPED] ?: emptySet()
            prefs[WRAPPED] = current + entry(account, deviceId)
        }
    }

    suspend fun remove(account: String, deviceId: String) {
        context.wrappedDevicesDataStore.edit { prefs ->
            val current = prefs[WRAPPED] ?: return@edit
            prefs[WRAPPED] = current - entry(account, deviceId)
        }
    }

    suspend fun clear() {
        context.wrappedDevicesDataStore.edit { prefs -> prefs.remove(WRAPPED) }
    }

    private fun entry(account: String, deviceId: String): String = "$account:$deviceId"

    private companion object {
        val WRAPPED = stringSetPreferencesKey("wrapped_devices")
    }
}
