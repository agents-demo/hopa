package com.hopa.backend.members

import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient

/**
 * One live device of a member as `GET /v1/groups/{id}/members` lists it. The
 * public key is not secret (ADR-0033 D16): it lets a holder wrap the group key
 * for the device (R48). [name] is present only when the caller holds
 * [Permissions.PRESENCE_SEE].
 */
@Serializable
data class MemberDevice(
    val id: String,
    val memberId: String,
    /** Base64url without padding, or null when the device never claimed one. */
    val publicKey: String? = null,
    val name: String? = null,
)

/**
 * One member as a device of the same group sees them: the display name, the
 * grants (sorted; `approve.for` carries its subject), whether an account stands
 * behind the member, whether a device of theirs holds the current group key, and
 * the member's live devices (id, member id, public key; R48).
 * [online] is filled only when the caller holds [Permissions.PRESENCE_SEE].
 */
@Serializable
data class GroupMember(
    val id: String,
    val displayName: String,
    val hasAccount: Boolean,
    val kind: String,
    val grants: List<MemberGrant>,
    val pendingKey: Boolean,
    val online: Boolean? = null,
    val devices: List<MemberDevice> = emptyList(),
    /**
     * The account behind the member, for the console's personal-group device
     * read. Internal only: it is deliberately absent from the member JSON.
     */
    @Transient val accountId: String? = null,
) {
    /** The permission names, without subjects. */
    val permissions: List<String> get() = grants.map { it.permission }
}
