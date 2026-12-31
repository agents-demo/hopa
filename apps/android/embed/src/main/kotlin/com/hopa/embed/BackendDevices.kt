package com.hopa.embed

/**
 * One device of the signed-in account as the facade shows it (contract
 * `embed-backend-link.md`). It carries no tokens, keys or wrapped key.
 */
data class DeviceView(
    val deviceId: String,
    val name: String,
    val platform: String,
    val thisDevice: Boolean,
    val hasKey: Boolean,
    val reachable: Boolean,
)

/**
 * Backend events the host listens for. [onDeviceWaiting] fires once per
 * device per app run for a device this phone has not wrapped the key to
 * (rule 6). [onRemoteTask] is the remote-task state stream (T214 wires it).
 */
interface BackendListener {
    fun onDeviceWaiting(device: DeviceView)

    fun onRemoteTask(taskId: String, from: DeviceView, state: String, summary: String?)
}

/** The engine's device approval seam; the Android runtime backs it with [com.hopa.embed.link.DeviceApprovals]. */
internal interface BackendDevices {
    fun devices(callback: (List<DeviceView>) -> Unit)
    fun allow(deviceId: String)
    fun deny(deviceId: String)
    fun setListener(listener: BackendListener?)
}

/** No backend devices are wired: reports none and never wraps or revokes. */
internal class UnavailableBackendDevices : BackendDevices {
    override fun devices(callback: (List<DeviceView>) -> Unit) {
        runCatching { callback(emptyList()) }
    }

    override fun allow(deviceId: String) = Unit

    override fun deny(deviceId: String) = Unit

    override fun setListener(listener: BackendListener?) = Unit
}
