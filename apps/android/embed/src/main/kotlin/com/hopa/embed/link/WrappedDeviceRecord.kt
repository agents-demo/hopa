package com.hopa.embed.link

/**
 * D6's local record of devices this phone wrapped the personal key to,
 * keyed by account and device id. The Android runtime backs it with `:data`
 * (DataStore); JVM tests use [InMemoryWrappedDeviceRecord].
 */
internal interface WrappedDeviceRecord {
    suspend fun list(account: String): Set<String>
    suspend fun add(account: String, deviceId: String)
    suspend fun remove(account: String, deviceId: String)
    suspend fun clear()
}

/** A process-lifetime stand-in for the DataStore-backed record. */
internal class InMemoryWrappedDeviceRecord : WrappedDeviceRecord {
    private val lock = Any()
    private val entries = mutableSetOf<Pair<String, String>>()

    override suspend fun list(account: String): Set<String> = synchronized(lock) {
        entries.filter { it.first == account }.mapTo(linkedSetOf()) { it.second }
    }

    override suspend fun add(account: String, deviceId: String) {
        if (account.isBlank() || deviceId.isBlank()) return
        synchronized(lock) { entries.add(account to deviceId) }
    }

    override suspend fun remove(account: String, deviceId: String) {
        synchronized(lock) { entries.remove(account to deviceId) }
    }

    override suspend fun clear() {
        synchronized(lock) { entries.clear() }
    }
}
