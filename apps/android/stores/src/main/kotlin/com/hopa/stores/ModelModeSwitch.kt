package com.hopa.stores

import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Keeps Hopa usable when the phone has no network at all.
 *
 * The configured cloud/LAN model cannot be called without communication, so
 * Steps falls back to `graph` only when neither Wi-Fi nor mobile data is
 * available: the deterministic anchors and hand-written graphs keep working
 * (including the System anchor that turns Wi-Fi back on). The model-capable
 * mode that was active is saved in
 * [com.hopa.stores.AppSettings.stepSourceBeforeOffline] and restored as soon as
 * any internet-capable network returns, or when the active provider is an
 * on-device model that needs no network at all. A manual Steps choice clears
 * the saved mode, so the person's explicit selection is never overwritten
 * later.
 */
class ModelModeSwitch(
    private val settings: SettingsRepository,
    /** False for providers that answer locally and do not need a network. */
    private val needsNetwork: (AppSettings) -> Boolean = { !it.provider.trim().equals(ON_DEVICE, ignoreCase = true) },
    private val online: () -> Boolean,
) {
    private val lock = Mutex()

    /** Apply the current connectivity state to the stored Steps mode. */
    suspend fun reconcile() = lock.withLock {
        val connected = runCatching { online() }.getOrDefault(true)
        val current = settings.settings.first()
        if (next(current, connected) == current) return@withLock
        settings.update { latest ->
            next(latest, connected)
        }
    }

    private fun next(current: AppSettings, connected: Boolean): AppSettings {
        val offline = !connected && needsNetwork(current)
        return if (offline) {
            when {
                current.stepSource == GRAPH -> current
                current.stepSourceBeforeOffline.isNotBlank() ->
                    current.copy(stepSource = GRAPH)
                else -> current.copy(
                    stepSource = GRAPH,
                    stepSourceBeforeOffline = current.stepSource,
                )
            }
        } else if (current.stepSourceBeforeOffline.isNotBlank()) {
            current.copy(
                stepSource = current.stepSourceBeforeOffline,
                stepSourceBeforeOffline = "",
            )
        } else {
            current
        }
    }

    private companion object {
        const val GRAPH = "graph"
        const val ON_DEVICE = "on-device"
    }
}
