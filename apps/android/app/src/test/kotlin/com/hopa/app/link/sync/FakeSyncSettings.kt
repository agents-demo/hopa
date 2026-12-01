package com.hopa.app.link.sync

import com.hopa.stores.AppSettings
import com.hopa.stores.SettingsRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Settings in memory. Unlike the session fixture it keeps the bridge token too,
 * because the ownership rule reads both sides.
 */
internal class FakeSyncSettings(
    url: String = "wss://hopa.test/v1/gateway",
    device: String = "",
    access: String = "",
    contentKey: String = "",
) : SettingsRepository {
    private val state = MutableStateFlow(
        AppSettings(backendUrl = url, backendDeviceId = device),
    )

    override val settings: StateFlow<AppSettings> = state
    val current: AppSettings get() = state.value

    private var accessToken = access
    private var refreshToken = ""
    private var privateKey = ""
    private var content = contentKey
    private var bridge = ""
    private var bridgeRefreshToken = ""
    private var model = ""

    /**
     * Runs right after the access token is read, so a test can model a pairing
     * claim landing between the reads one pass makes.
     */
    var afterTokenRead: (suspend () -> Unit)? = null

    fun withBridge(): FakeSyncSettings = apply {
        state.value = state.value.copy(useBridge = true, bridgeUrl = "http://pc.test:8123")
        bridge = "bridge-token"
    }

    override suspend fun update(transform: (AppSettings) -> AppSettings) {
        state.value = transform(state.value)
    }

    override suspend fun modelKey(): String = model
    override suspend fun hasModelKey(): Boolean = model.isNotBlank()
    override suspend fun setModelKey(value: String) {
        model = value
    }

    override suspend fun bridgeToken(): String = bridge
    override suspend fun setBridgeToken(value: String) {
        bridge = value
    }

    override suspend fun bridgeRefresh(): String = bridgeRefreshToken
    override suspend fun setBridgeRefresh(value: String) {
        bridgeRefreshToken = value
    }

    override suspend fun backendAccessToken(): String {
        val value = accessToken
        afterTokenRead?.invoke()
        return value
    }
    override suspend fun setBackendAccessToken(value: String) {
        accessToken = value
    }

    override suspend fun backendRefreshToken(): String = refreshToken
    override suspend fun setBackendRefreshToken(value: String) {
        refreshToken = value
    }

    override suspend fun backendPrivateKey(): String = privateKey
    override suspend fun setBackendPrivateKey(value: String) {
        privateKey = value
    }

    override suspend fun backendContentKey(): String = content
    override suspend fun setBackendContentKey(value: String) {
        content = value
    }

    override suspend fun clearBackend() {
        accessToken = ""
        refreshToken = ""
        privateKey = ""
        content = ""
        state.value = state.value.copy(
            backendDeviceId = "",
            backendSyncSeq = 0,
            backendSyncHouseholdId = "",
            backendSyncDeviceId = "",
            backendSyncedTitles = "",
            backendSyncedTitlesHouseholdId = "",
            backendCredentialEpoch = 0,
        )
    }
}
