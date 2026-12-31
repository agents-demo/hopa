package com.hopa.linkhost

import com.hopa.backend.devices.DeviceListClient
import com.hopa.backend.devices.DeviceListException
import kotlinx.coroutines.CancellationException

sealed interface DeviceListOutcome {
    data class Devices(val devices: List<DeviceEntry>) : DeviceListOutcome

    data class Failed(val code: String) : DeviceListOutcome
}

/** `devices.list`: the group's live devices, presence from the gateway roster. */
class DeviceService(
    private val state: RuntimeState,
    private val sessionManager: SessionManager,
    private val clientFactory: () -> DeviceListClient = { DeviceListClient() },
) {
    suspend fun list(): DeviceListOutcome {
        val snapshot = state.snapshot()
        val session = snapshot.session ?: return DeviceListOutcome.Failed(ErrorCodes.AUTH)
        val existingToken = session.accessToken
        var token: String = if (existingToken != null) {
            existingToken
        } else {
            when (val outcome = sessionManager.refreshTokens()) {
                is RefreshOutcome.Refreshed -> outcome.credentials.accessToken
                RefreshOutcome.Refused, RefreshOutcome.NotSignedIn -> return DeviceListOutcome.Failed(ErrorCodes.AUTH)
                RefreshOutcome.Unavailable -> return DeviceListOutcome.Failed(ErrorCodes.LINK_DOWN)
            }
        }
        val client = clientFactory()
        var refreshed = false
        while (true) {
            try {
                val devices = client.list(sessionManager.gatewayUrl(), token)
                val current = state.snapshot()
                val own = current.session?.deviceId
                val entries = devices
                    .filter { it.revokedAt == null }
                    .map { device ->
                        DeviceEntry(
                            deviceId = device.id,
                            name = device.name,
                            platform = device.platform,
                            reachable = current.connected &&
                                (device.id == own || device.id in current.peers),
                            hasKey = if (device.id == own) current.keyHeld else device.platform == "android",
                        )
                    }
                return DeviceListOutcome.Devices(entries)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: DeviceListException) {
                if (failure.code == "E_AUTH" && !refreshed) {
                    refreshed = true
                    val outcome = sessionManager.refreshTokens()
                    if (outcome is RefreshOutcome.Refreshed) {
                        token = outcome.credentials.accessToken
                        continue
                    }
                    return DeviceListOutcome.Failed(ErrorCodes.AUTH)
                }
                val code = when (failure.code) {
                    "E_AUTH" -> ErrorCodes.AUTH
                    "E_SCHEMA" -> ErrorCodes.SCHEMA
                    else -> ErrorCodes.LINK_DOWN
                }
                return DeviceListOutcome.Failed(code)
            } catch (_: Exception) {
                return DeviceListOutcome.Failed(ErrorCodes.LINK_DOWN)
            }
        }
    }
}
