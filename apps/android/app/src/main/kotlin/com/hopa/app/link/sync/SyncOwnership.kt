package com.hopa.app.link.sync

import com.hopa.stores.SettingsRepository
import kotlinx.coroutines.flow.first

/**
 * The one rule that decides who merges chats. A paired gateway with a
 * household key wins: its op log carries every member's writes, while the
 * bridge is one PC's view. Without those credentials the bridge keeps the
 * path it had, and with neither nothing runs.
 */
internal object SyncOwnership {
    suspend fun owner(settings: SettingsRepository): SyncOwner {
        val current = settings.settings.first()
        val identified = current.backendDeviceId.isNotBlank() && current.backendUrl.isNotBlank()
        val backend = identified &&
            settings.backendAccessToken().isNotBlank() &&
            settings.backendContentKey().isNotBlank()
        if (backend) {
            return SyncOwner.BACKEND
        }
        val bridge = current.useBridge &&
            current.bridgeUrl.isNotBlank() &&
            settings.bridgeToken().isNotBlank()
        return if (bridge) SyncOwner.BRIDGE else SyncOwner.NONE
    }
}
