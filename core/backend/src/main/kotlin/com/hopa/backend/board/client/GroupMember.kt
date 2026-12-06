package com.hopa.backend.board.client

/** One stored permission; [subjectMemberId] is set only for `approve.for`. */
data class MemberGrant(
    val permission: String,
    val subjectMemberId: String? = null,
)

/** One live device of a member in the roster (`GET /v1/groups/{id}/members`, R48). */
data class MemberDevice(
    val id: String,
    val memberId: String,
    /** Base64url X25519 public key; null when the device never claimed one. */
    val publicKey: String? = null,
    /** Present only when the caller holds `presence.see`. */
    val name: String? = null,
)

/**
 * One member of this device's group as `GET /v1/groups/{id}/members` lists it
 * (D17): grants, never a role, whether the member still waits for the group key,
 * and the member's live devices.
 */
data class GroupMember(
    val id: String,
    val displayName: String,
    val grants: List<MemberGrant>,
    val hasAccount: Boolean,
    val pendingKey: Boolean = false,
    val devices: List<MemberDevice> = emptyList(),
) {
    /** The permission names, without subjects. */
    val permissions: List<String> get() = grants.map { it.permission }

    val holdsPrivate: Boolean get() = grants.any { it.permission == BOARD_PRIVATE }

    /** A convenience constructor for tests and callers that hold only permission names. */
    constructor(id: String, displayName: String, permissions: List<String>, hasAccount: Boolean) : this(
        id = id,
        displayName = displayName,
        grants = permissions.map { MemberGrant(it) },
        hasAccount = hasAccount,
    )

    companion object {
        /** Read and write the private scope and hold its key. */
        const val BOARD_PRIVATE = "board.private"
    }
}

/** The group's members and this device's shared member id (R48). */
data class GroupRoster(
    val selfMemberId: String,
    val members: List<GroupMember>,
)
