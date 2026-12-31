package com.hopa.embed.link

import com.hopa.backend.crypto.KeyWrap
import com.hopa.backend.crypto.KeyWrapClient
import com.hopa.backend.devices.DeviceListClient
import com.hopa.backend.devices.DeviceListException
import com.hopa.backend.devices.GroupDevice
import com.hopa.embed.BackendDevices
import com.hopa.embed.BackendListener
import com.hopa.embed.DeviceView
import com.hopa.embed.remoteSenderFallbackView
import com.hopa.stores.SettingsRepository
import java.util.Base64
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Device approval for the embedded backend link (003 T211, contract rules 2-7,
 * owner decision D6).
 *
 * `GET /v1/devices` carries no wrap state, so the phone keeps the local record
 * of devices it wrapped the personal key to, keyed by account (the account's
 * personal group id) and device id. A device is waiting when the list includes
 * it, it is not revoked, it is not this phone, and it is not in that record.
 * Only an explicit [allow] posts a wrap; sign-in, app start and gateway
 * device-change checks only read the list.
 *
 * The waiting check runs on construction (app start), after sign-in, when the
 * gateway reports a device change (`device.hello.ack` / `presence`, observed
 * through [com.hopa.embed.link.session.BackendSession.onDevicesChanged]) and
 * when a listener is first set. Checks are serialized and remember the devices
 * already announced in this app run, so overlapping checks never duplicate an
 * event; a new process has an empty set and announces a still-unwrapped device
 * again on its app-start check.
 *
 * `reachable` comes from the gateway's live presence roster (`Live.peers`), not
 * from a guess: a device is reachable only while the gateway reports it online.
 * `hasKey` comes strictly from this phone's wrapped record. `devices()` and the
 * network actions run on the injected dispatcher (not Android's main thread);
 * failures map to an empty device list or a no-op and never surface a token,
 * key or raw response body.
 */
internal class DeviceApprovals(
    private val settings: SettingsRepository,
    private val wrapped: WrappedDeviceRecord,
    private val onlinePeers: () -> Set<String> = { emptySet() },
    private val deviceListFactory: (String) -> DeviceListClient = { DeviceListClient() },
    private val keyWrapFactory: (String) -> KeyWrapClient = { KeyWrapClient(it) },
    dispatcher: CoroutineDispatcher = Dispatchers.IO,
    checkOnStart: Boolean = true,
    initialListener: BackendListener? = null,
) : BackendDevices {
    private val scope = CoroutineScope(SupervisorJob() + dispatcher)
    private val checkGate = Mutex()
    private val stateLock = Any()
    private val notified = mutableSetOf<String>()
    private val denied = mutableSetOf<String>()

    @Volatile
    private var knownDevices: List<GroupDevice> = emptyList()

    @Volatile
    private var listener: BackendListener? = initialListener

    init {
        if (checkOnStart) triggerCheck()
    }

    override fun devices(callback: (List<DeviceView>) -> Unit) {
        scope.launch {
            val result = try {
                listViews()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                emptyList()
            }
            runCatching { callback(result) }
        }
    }

    override fun allow(deviceId: String) {
        scope.launch {
            try {
                allowNow(deviceId)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                // A failed allow leaves the local record untouched; the device stays waiting.
            }
        }
    }

    override fun deny(deviceId: String) {
        scope.launch {
            try {
                denyNow(deviceId)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                // A failed deny leaves the local record untouched.
            }
        }
    }

    override fun setListener(listener: BackendListener?) {
        this.listener = listener
        if (listener != null) triggerCheck()
    }

    /** The listener installed through [setListener], shared with the remote-task event stream. */
    fun listenerOrNull(): BackendListener? = listener

    /**
     * Resolves a remote task sender's [DeviceView] from the device list when it
     * is known or reachable, falling back to safe id-derived fields otherwise.
     * Carries no tokens, keys or wrapped key material.
     */
    internal suspend fun senderView(senderId: String): DeviceView {
        val id = senderId.trim()
        val snapshot = snapshot()
        val online = runCatching { onlinePeers() }.getOrDefault(emptySet())
        val wrappedSet = snapshot
            ?.let { runCatching { wrapped.list(it.accountKey) }.getOrDefault(emptySet()) }
            .orEmpty()
        val device = knownDevices.firstOrNull { it.id == id }
            ?: if (snapshot != null && id.isNotBlank()) lookupSender(snapshot, id) else null
        val fallback = remoteSenderFallbackView(id)
        return DeviceView(
            deviceId = id,
            name = device?.name?.trim()?.takeIf { it.isNotBlank() } ?: fallback.name,
            platform = device?.platform?.trim()?.takeIf { it.isNotBlank() } ?: fallback.platform,
            thisDevice = false,
            hasKey = snapshot != null && id in wrappedSet,
            reachable = id in online,
        )
    }

    private suspend fun lookupSender(snapshot: Snapshot, id: String): GroupDevice? = try {
        val devices = deviceListFactory(snapshot.gatewayUrl).list(snapshot.gatewayUrl, snapshot.accessToken)
        knownDevices = devices
        devices.firstOrNull { it.id == id }
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        null
    }

    /** A sign-in succeeded: look for devices this phone has not wrapped yet. */
    fun onSignedIn() {
        knownDevices = emptyList()
        triggerCheck()
    }

    /** The gateway reported a roster change (hello ack or presence). */
    fun onGatewayDevicesChanged() = triggerCheck()

    /** Runs one waiting check, serialized with every other check. */
    internal suspend fun checkWaiting() {
        checkGate.withLock {
            try {
                performCheck()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                // A failed check stays quiet; the next trigger retries.
            }
        }
    }

    private fun triggerCheck() {
        scope.launch { checkWaiting() }
    }

    private suspend fun performCheck() {
        val activeListener = listener ?: return
        val snapshot = snapshot() ?: return
        val devices = try {
            deviceListFactory(snapshot.gatewayUrl).list(snapshot.gatewayUrl, snapshot.accessToken)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            return
        }
        knownDevices = devices
        val wrappedSet = wrapped.list(snapshot.accountKey)
        val deniedNow = synchronized(stateLock) { denied.toSet() }
        val online = runCatching { onlinePeers() }.getOrDefault(emptySet())
        for (device in devices) {
            if (!isWaiting(device, snapshot.deviceId, wrappedSet, deniedNow)) continue
            val first = synchronized(stateLock) { notified.add(device.id) }
            if (!first) continue
            val view = device.toView(snapshot.deviceId, wrappedSet, online)
            runCatching { activeListener.onDeviceWaiting(view) }
        }
    }

    private suspend fun listViews(): List<DeviceView> {
        val snapshot = snapshot() ?: return emptyList()
        val devices = deviceListFactory(snapshot.gatewayUrl).list(snapshot.gatewayUrl, snapshot.accessToken)
        knownDevices = devices
        val wrappedSet = wrapped.list(snapshot.accountKey)
        val deniedNow = synchronized(stateLock) { denied.toSet() }
        val online = runCatching { onlinePeers() }.getOrDefault(emptySet())
        return devices
            .filter { it.revokedAt == null && it.id !in deniedNow }
            .map { it.toView(snapshot.deviceId, wrappedSet, online) }
    }

    /**
     * Rule 2: called only after the person tapped Allow on a screen naming the
     * device. Always posts the wrap (the backend upserts 200/201), then records
     * the device for this account. The phone never allows a device by itself.
     */
    private suspend fun allowNow(deviceId: String) {
        val target = deviceId.trim()
        if (target.isEmpty()) return
        val snapshot = snapshot() ?: return
        val contentKey = BackendContentKey.of(settings) ?: return
        val privateKey = decodePrivateKey() ?: return
        val devices = deviceListFactory(snapshot.gatewayUrl).list(snapshot.gatewayUrl, snapshot.accessToken)
        val device = devices.firstOrNull { it.id == target && it.revokedAt == null } ?: return
        val peerPublicKey = decodePeerPublicKey(device.publicKey) ?: return
        val wrappedKey = KeyWrap.wrapForDevice(contentKey, peerPublicKey, privateKey)
        keyWrapFactory(snapshot.gatewayUrl).store(snapshot.accessToken, target, wrappedKey)
        wrapped.add(snapshot.accountKey, target)
        synchronized(stateLock) { denied.remove(target) }
    }

    /**
     * Revokes the device on the backend. A 204 or 404 `E_TENANT` removes the
     * device from the local wrapped record and excludes it from this run's
     * waiting/devices views; other refusals and network errors change nothing.
     */
    private suspend fun denyNow(deviceId: String) {
        val target = deviceId.trim()
        if (target.isEmpty()) return
        val snapshot = snapshot() ?: return
        val gone = try {
            deviceListFactory(snapshot.gatewayUrl).revoke(snapshot.gatewayUrl, snapshot.accessToken, target)
            true
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: DeviceListException) {
            error.status == 404 && error.code == "E_TENANT"
        } catch (_: Exception) {
            false
        }
        if (!gone) return
        synchronized(stateLock) { denied.add(target) }
        runCatching { wrapped.remove(snapshot.accountKey, target) }
    }

    private fun isWaiting(
        device: GroupDevice,
        currentDeviceId: String,
        wrappedSet: Set<String>,
        deniedNow: Set<String>,
    ): Boolean = device.revokedAt == null &&
        device.id.isNotBlank() &&
        device.id != currentDeviceId &&
        device.id !in wrappedSet &&
        device.id !in deniedNow

    private fun GroupDevice.toView(
        currentDeviceId: String,
        wrappedSet: Set<String>,
        online: Set<String>,
    ): DeviceView = DeviceView(
        deviceId = id,
        name = name,
        platform = platform,
        thisDevice = current || id == currentDeviceId,
        hasKey = id in wrappedSet,
        reachable = id in online,
    )

    private suspend fun snapshot(): Snapshot? {
        val current = settings.settings.first()
        val gatewayUrl = current.backendUrl.trim()
        val deviceId = current.backendDeviceId.trim()
        if (gatewayUrl.isBlank() || deviceId.isBlank()) return null
        val accessToken = settings.backendAccessToken()
        if (accessToken.isBlank()) return null
        return Snapshot(
            gatewayUrl = gatewayUrl,
            deviceId = deviceId,
            accountKey = current.backendGroupId,
            accessToken = accessToken,
        )
    }

    private suspend fun decodePrivateKey(): ByteArray? {
        val encoded = settings.backendPrivateKey()
        if (encoded.isBlank()) return null
        return runCatching { Base64.getDecoder().decode(encoded) }
            .getOrNull()
            ?.takeIf { it.isNotEmpty() }
    }

    private fun decodePeerPublicKey(encoded: String?): ByteArray? {
        val text = encoded?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val bytes = runCatching { Base64.getUrlDecoder().decode(text) }.getOrNull()
            ?: runCatching { Base64.getDecoder().decode(text) }.getOrNull()
            ?: return null
        return bytes.takeIf { it.size == X25519_BYTES }
    }

    private data class Snapshot(
        val gatewayUrl: String,
        val deviceId: String,
        val accountKey: String,
        val accessToken: String,
    )

    private companion object {
        const val X25519_BYTES = 32
    }
}
