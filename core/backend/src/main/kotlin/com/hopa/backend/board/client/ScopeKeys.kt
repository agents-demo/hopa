package com.hopa.backend.board.client

import com.hopa.backend.crypto.KeyWrap

/**
 * The private-scope key on one device (ADR-0033 §3, D3, D16). It is wrapped with ADR-0026's [KeyWrap] under
 * the HKDF label [INFO], so a scope-key wrap can never be unwrapped as a group key or the other
 * way round. A device wraps the key only for a public key it verified itself, and accepts a wrap only
 * from one: the server never chooses whose key is trusted.
 */
class ScopeKeys(
    private val ownPrivateKey: ByteArray,
    verified: Collection<VerifiedDevice>,
) {
    private val verified = verified.toList()

    /** A fresh private-scope key, for the bootstrap of the first epoch. */
    fun newKey(): ByteArray = KeyWrap.generateContentKey()

    /** The wrap of [key] for [deviceId], or null when this device never verified that device's key. */
    fun wrapFor(deviceId: String, key: ByteArray): ByteArray? {
        val target = verified.firstOrNull { it.deviceId == deviceId } ?: return null
        return KeyWrap.wrapForDevice(key, target.publicKey, ownPrivateKey, INFO)
    }

    /**
     * Which devices should get the key now (D16, D17): every device, other than this one and not
     * revoked, of a member who holds `board.private` in [members], split by whether this device
     * verified its key. The server says who holds the permission and whose each device is; this
     * device still decides whose key it trusts.
     */
    fun targets(members: List<GroupMember>, devices: List<GroupDevice>): WrapTargets {
        val holders = members.filter { it.holdsPrivate && it.hasAccount }.map { it.id }.toSet()
        val wanted = devices.filter { it.memberId in holders && !it.revoked && !it.current }
        val (known, unknown) = wanted.partition { device -> verified.any { it.deviceId == device.id } }
        return WrapTargets(
            wrap = known.map { device -> verified.first { it.deviceId == device.id } },
            unverified = unknown.map { it.id },
        )
    }

    /** Opens a wrap this device received; refuses one from an unverified wrapper (D16). */
    fun unwrap(wrapped: ByteArray, wrapperPublicKey: ByteArray): Unwrapped {
        if (verified.none { it.publicKey.contentEquals(wrapperPublicKey) }) {
            return Unwrapped.Unverified(wrapperPublicKey, KeyFingerprint.of(wrapperPublicKey))
        }
        return Unwrapped.Key(KeyWrap.unwrapByDevice(wrapped, wrapperPublicKey, ownPrivateKey, INFO))
    }

    /**
     * Opens a `shared` group-key wrap without a verified wrapper: the V12.2
     * migration copies old household wraps without recording who wrapped them,
     * and every member's device may hand the group key out. Each candidate key
     * and label is tried; AES-GCM authenticates, so a wrong one fails cleanly.
     *
     * The old household and pairing wraps use [KeyWrap]'s content-key label;
     * a `shared` wrap written through the scope-key route uses [INFO]. Trying
     * both keeps a family board readable across the migration.
     */
    fun tryUnwrapShared(wrapped: ByteArray, candidates: Collection<ByteArray>): ByteArray? {
        for (candidate in candidates) {
            runCatching { KeyWrap.unwrapByDevice(wrapped, candidate, ownPrivateKey) }
                .getOrNull()
                ?.let { return it }
        }
        for (candidate in candidates) {
            runCatching { KeyWrap.unwrapByDevice(wrapped, candidate, ownPrivateKey, INFO) }
                .getOrNull()
                ?.let { return it }
        }
        return null
    }

    companion object {
        val INFO: ByteArray = "hopa.scope.key.wrap.v1".toByteArray(Charsets.UTF_8)
    }
}
