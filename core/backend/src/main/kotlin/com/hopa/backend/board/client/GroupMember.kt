package com.hopa.backend.board.client

/** One stored permission; [subjectMemberId] is set only for `approve.for`. */
data class MemberGrant(
    val permission: String,
    val subjectMemberId: String? = null,
)

/**
 * One member of this device's group as `GET /v1/groups/{id}/members` lists it
 * (D17): grants, never a role, and whether the member still waits for the group
 * key.
 */
data class GroupMember(
    val id: String,
    val displayName: String,
    val grants: List<MemberGrant>,
    val hasAccount: Boolean,
    val pendingKey: Boolean = false,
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
