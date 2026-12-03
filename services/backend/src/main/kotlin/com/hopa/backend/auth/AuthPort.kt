package com.hopa.backend.auth

/**
 * Resolves a bearer token to a device and the group it belongs to.
 *
 * The gateway never reads a group from the wire. Production resolves from
 * Postgres in week 2; tests supply their own implementation.
 */
interface AuthPort {
    fun deviceFor(token: String): DeviceIdentity?

    object DenyAll : AuthPort {
        override fun deviceFor(token: String): DeviceIdentity? = null
    }
}

/**
 * A device and the member it belongs to.
 *
 * [groupId] is the token's default group. A frame or route may name another
 * group, but the caller must be a member of it; [accountId] is the link used
 * for that check. A pairing-created member may have no account, so it is null:
 * such a device may still use its own group.
 */
data class DeviceIdentity(
    val deviceId: String,
    val groupId: String,
    val memberId: String,
    val accountId: String? = null,
)
