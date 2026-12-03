package com.hopa.backend.members

import kotlinx.serialization.Serializable

/**
 * One member as a device of the same group sees them: the display name, the
 * grants (sorted; `approve.for` carries its subject), whether an account stands
 * behind the member, and whether a device of theirs holds the current group key.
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
) {
    /** The permission names, without subjects. */
    val permissions: List<String> get() = grants.map { it.permission }
}
