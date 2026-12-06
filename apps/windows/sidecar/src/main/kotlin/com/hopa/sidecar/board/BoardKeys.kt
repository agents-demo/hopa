package com.hopa.sidecar.board

import com.hopa.backend.board.client.BoardLink
import com.hopa.backend.board.client.GroupDevice
import com.hopa.backend.board.client.GroupMember
import com.hopa.backend.board.client.KeyFingerprint
import com.hopa.backend.board.client.ScopeKeyAnswer
import com.hopa.backend.board.client.ScopeKeys
import com.hopa.backend.board.client.Unwrapped
import com.hopa.backend.board.client.VerifiedDevice
import com.hopa.backend.crypto.KeyWrap
import com.hopa.backend.pairing.X25519Keys
import java.util.Base64
import kotlinx.coroutines.CancellationException

/** Where a private-scope key goes to be kept (WD3: the host's Credential Manager). Never logged. */
fun interface KeyVault {
    fun put(scope: String, epoch: Int, key: ByteArray)
}

/** A wrapper key the PC was offered but has not verified: the person compares [fingerprint] (D16). */
data class PeerToVerify(
    val deviceId: String?,
    val fingerprint: String,
)

/** The private key's state on this PC, for the key screen (`board.keys`). No key material. */
data class KeyStatus(
    /** `not_holder`, `waiting_secrets`, `held`, `verify_wrapper`, `waiting_wrap`, `unavailable`. */
    val state: String,
    val epoch: Int?,
    /** This PC's own fingerprint, to show on its screen while the other side compares. */
    val ownFingerprint: String,
    val toVerify: List<PeerToVerify>,
    /** Devices of `board.private` holders this PC may not wrap for yet (their key is not verified). */
    val unverifiedTargets: List<String>,
    /** An earlier epoch whose private ops no device can read any more, when the server says so. */
    val lostEpoch: Int?,
)

/**
 * The board keys on this PC: the group key for `shared` (epoch 0, from admission) and the
 * private-scope key per epoch (ADR-0033 §3).
 *
 * The private key arrives in memory only: from the host at start ([load], `secret.loaded`) or as a
 * wrap from the server, opened only when the wrapper's key is one this PC verified (D16); a new key
 * goes to [vault] (`secret.put`). The PC wraps the key only for devices whose keys it verified.
 * Nothing here logs a key, a wrap or a fingerprint.
 */
class BoardKeys(
    val groupKey: ByteArray,
    private val ownDeviceId: String,
    private val ownPrivateKey: ByteArray,
    private val trust: BoardTrust,
    private val vault: KeyVault,
    private val log: (String) -> Unit = {},
) {
    private val privateKeys = sortedMapOf<Int, ByteArray>()
    private val ownPublicKey: ByteArray = X25519Keys.publicKeyBytes(ownPrivateKey)
    private var toVerify: List<PeerToVerify> = emptyList()
    private var offered: Map<String, ByteArray> = emptyMap()
    private var unverifiedTargets: List<String> = emptyList()
    private var lostEpoch: Int? = null
    private var waitingWrap = false
    private var unavailable = false
    private val wrapped = mutableSetOf<Pair<String, Int>>()
    private val wrappedShared = mutableSetOf<String>()

    /** Set once the host said which private keys it keeps (possibly none). */
    @Volatile
    var loaded: Boolean = false
        private set

    val ownFingerprint: String get() = KeyFingerprint.of(ownPublicKey)

    @Synchronized
    fun load(keys: Map<Int, ByteArray>) {
        keys.forEach { (epoch, key) -> if (key.size == KEY_BYTES) privateKeys[epoch] = key.copyOf() }
        loaded = true
    }

    @Synchronized
    fun privateKey(epoch: Int): ByteArray? = privateKeys[epoch]

    /** The newest private epoch this PC holds and its key. */
    @Synchronized
    fun currentPrivate(): Pair<Int, ByteArray>? =
        if (privateKeys.isEmpty()) null else privateKeys.lastKey().let { it to privateKeys.getValue(it) }

    @Synchronized
    fun holdsPrivate(): Boolean = privateKeys.isNotEmpty()

    @Synchronized
    fun status(holder: Boolean): KeyStatus = KeyStatus(
        state = when {
            !holder -> "not_holder"
            !loaded -> "waiting_secrets"
            unavailable -> "unavailable"
            toVerify.isNotEmpty() -> "verify_wrapper"
            privateKeys.isNotEmpty() -> "held"
            else -> "waiting_wrap"
        },
        epoch = privateKeys.takeIf { it.isNotEmpty() }?.lastKey(),
        ownFingerprint = ownFingerprint,
        toVerify = toVerify,
        unverifiedTargets = unverifiedTargets,
        lostEpoch = lostEpoch,
    )

    /** The verified keys: this PC's own, and the trust file's. */
    private fun verified(): List<VerifiedDevice> =
        listOf(VerifiedDevice(ownDeviceId, ownPublicKey)) + trust.all().map { VerifiedDevice(it.deviceId.orEmpty(), it.publicKey) }

    /**
     * Asks the server for this device's wrap of the current private key and opens it when the
     * wrapper is verified; bootstraps the first epoch when the group has none. Returns true when
     * this PC newly holds a key. Call only for a member holding `board.private`, after [load].
     */
    suspend fun acquire(link: BoardLink): Boolean {
        check(loaded) { "private keys not loaded yet" }
        val answer = try {
            link.scopeKey(PRIVATE, link.groupId)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failed: Exception) {
            log("board keys: scope key request failed (${failed.javaClass.simpleName})")
            return false
        }
        return when (answer) {
            is ScopeKeyAnswer.Held -> opened(answer)
            is ScopeKeyAnswer.Missing -> missing(link, answer)
            is ScopeKeyAnswer.Refused -> {
                synchronized(this) { unavailable = true }
                log("board keys: scope key refused (${answer.status} ${answer.code})")
                false
            }
        }
    }

    private fun opened(answer: ScopeKeyAnswer.Held): Boolean {
        if (privateKey(answer.keyEpoch) != null) return false
        val wrapper = answer.wrapperPublicKey ?: ownPublicKey
        return when (val result = ScopeKeys(ownPrivateKey, verified()).unwrap(answer.wrappedKey, wrapper)) {
            is Unwrapped.Key -> {
                keep(answer.keyEpoch, result.key)
                synchronized(this) {
                    toVerify = emptyList()
                    offered = emptyMap()
                    waitingWrap = false
                    unavailable = false
                }
                log("board keys: private key epoch ${answer.keyEpoch} received from a verified device")
                true
            }
            is Unwrapped.Unverified -> {
                synchronized(this) {
                    toVerify = listOf(PeerToVerify(answer.wrapperDeviceId, result.fingerprint))
                    offered = mapOf(result.fingerprint to wrapper)
                }
                log("board keys: a wrap from an unverified device waits for a fingerprint comparison")
                false
            }
        }
    }

    private suspend fun missing(link: BoardLink, answer: ScopeKeyAnswer.Missing): Boolean {
        synchronized(this) { lostEpoch = answer.lostEpoch }
        val epoch = answer.bootstrapEpoch
        if (epoch == null) {
            synchronized(this) { waitingWrap = true }
            log("board keys: no wrap for this PC yet at epoch ${answer.currentEpoch}; a holder's device must wrap it")
            return false
        }
        // No key in the group: this PC creates the first one, wrapped for itself.
        val scopeKeys = ScopeKeys(ownPrivateKey, verified())
        val key = scopeKeys.newKey()
        val wrap = scopeKeys.wrapFor(ownDeviceId, key) ?: return false
        val put = try {
            link.putScopeKey(PRIVATE, ownDeviceId, wrap, epoch, group = link.groupId)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failed: Exception) {
            log("board keys: bootstrap failed (${failed.javaClass.simpleName})")
            return false
        }
        if (put.status !in OK_STATUSES) {
            // Another device bootstrapped first (409): its wrap reaches this PC like any other.
            log("board keys: bootstrap at epoch $epoch refused (${put.status})")
            return false
        }
        keep(epoch, key)
        log("board keys: bootstrapped the private key at epoch $epoch")
        return true
    }

    private fun keep(epoch: Int, key: ByteArray) {
        synchronized(this) { privateKeys[epoch] = key.copyOf() }
        vault.put(PRIVATE, epoch, key)
    }

    /**
     * The person compared [fingerprint] for [deviceId] on both screens: trust that key. Only a key
     * this PC was actually offered can be trusted this way. Returns false for an unknown fingerprint.
     */
    @Synchronized
    fun verify(deviceId: String?, fingerprint: String): Boolean {
        val key = offered[fingerprint.trim().lowercase()] ?: offered[fingerprint] ?: return false
        trust.add(TrustedKey.of(deviceId?.takeIf { it.isNotBlank() }, key, TrustedKey.COMPARED))
        toVerify = toVerify.filterNot { it.fingerprint == fingerprint }
        return true
    }

    /**
     * Wraps the current private key for the devices of members holding `board.private` (D17) whose
     * keys this PC verified; lists the others as unverified (D16). Each target once per epoch.
     */
    suspend fun wrapForTargets(link: BoardLink, members: List<GroupMember>, devices: List<GroupDevice>): Int {
        val (epoch, key) = currentPrivate() ?: return 0
        val scopeKeys = ScopeKeys(ownPrivateKey, verified().filter { it.deviceId.isNotEmpty() })
        val targets = scopeKeys.targets(members, devices)
        synchronized(this) { unverifiedTargets = targets.unverified }
        var count = 0
        for (target in targets.wrap) {
            if (target.deviceId == ownDeviceId || (target.deviceId to epoch) in wrapped) continue
            val wrap = scopeKeys.wrapFor(target.deviceId, key) ?: continue
            val answer = try {
                link.putScopeKey(PRIVATE, target.deviceId, wrap, epoch, group = link.groupId)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failed: Exception) {
                log("board keys: wrap for a device failed (${failed.javaClass.simpleName})")
                continue
            }
            if (answer.status in OK_STATUSES || answer.status == CONFLICT) {
                synchronized(this) { wrapped += target.deviceId to epoch }
                count += 1
            }
        }
        return count
    }

    /**
     * Wraps the shared group key for every live device of the group whose public
     * key this PC knows, once per device (R48). The shared scope needs no
     * fingerprint comparison: every member's device may hand the group key out
     * (R23). The server keeps the current epoch; epoch 0 is the family group key.
     */
    suspend fun wrapSharedForTargets(link: BoardLink, devices: List<GroupDevice>): Int {
        var count = 0
        for (target in devices) {
            if (target.id == ownDeviceId || target.revoked || target.publicKey == null) continue
            if (target.id in wrappedShared) continue
            val publicKey = try {
                Base64.getUrlDecoder().decode(target.publicKey)
            } catch (_: IllegalArgumentException) {
                continue
            }
            if (publicKey.size != KEY_BYTES) continue
            val wrap = KeyWrap.wrapForDevice(groupKey, publicKey, ownPrivateKey)
            val answer = try {
                link.putScopeKey(SHARED, target.id, wrap, SHARED_EPOCH, group = link.groupId)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failed: Exception) {
                log("board keys: shared wrap for a device failed (${failed.javaClass.simpleName})")
                continue
            }
            if (answer.status in OK_STATUSES || answer.status == CONFLICT) {
                synchronized(this) { wrappedShared += target.id }
                count += 1
            }
        }
        return count
    }

    companion object {
        const val PRIVATE = "private"
        const val SHARED = "shared"
        private const val SHARED_EPOCH = 0
        private const val KEY_BYTES = 32
        private const val CONFLICT = 409
        private val OK_STATUSES = setOf(200, 201, 204)
    }
}
