package com.hopa.backend.members

import com.hopa.backend.gateway.DeviceRegistry
import com.hopa.backend.protocol.GatewayError
import java.util.UUID

/** The group's members and the caller's own shared member id (R48). */
data class GroupRoster(val selfMemberId: String, val members: List<GroupMember>)

/**
 * Members and permissions on top of [MemberStore]. The caller's group and
 * member come from [GroupGrant], which the route resolved from the access token
 * and the group named in the path.
 *
 * A member who loses [Permissions.BOARD_PRIVATE] has their live sockets closed
 * after the commit, so their devices start again from what they may read now;
 * from then on the server gives them no `private` op and no new wrap.
 */
class MemberService(
    private val store: MemberStore,
    private val registry: DeviceRegistry,
) {
    /**
     * The group's members, with each live member's devices and the caller's own
     * shared member id (R48). Presence and device names are present only when
     * the caller holds [Permissions.PRESENCE_SEE].
     */
    fun roster(caller: GroupGrant): GroupRoster {
        val members = store.list(caller.groupId)
        val seesPresence = members
            .firstOrNull { it.id == caller.memberId }
            ?.permissions
            ?.contains(Permissions.PRESENCE_SEE) == true
        val visible = if (seesPresence) {
            members
        } else {
            members.map { member ->
                member.copy(
                    online = null,
                    devices = member.devices.map { it.copy(name = null) },
                )
            }
        }
        return GroupRoster(caller.memberId, visible)
    }

    fun change(caller: GroupGrant, memberId: String, grants: List<MemberGrant>): PermissionOutcome {
        if (!isUuid(memberId)) return refused("E_SCHEMA", "member id must be a UUID")
        for (grant in grants) {
            if (grant.permission !in Permissions.ALL) return refused("E_SCHEMA", "unknown permission")
            if (grant.permission == Permissions.APPROVE_FOR) {
                if (grant.subjectMemberId == null || !isUuid(grant.subjectMemberId)) {
                    return refused("E_SCHEMA", "approve.for needs a subject member id")
                }
            } else if (grant.subjectMemberId != null) {
                return refused("E_SCHEMA", "only approve.for names a subject")
            }
        }
        if (grants.size != grants.toSet().size) return refused("E_SCHEMA", "a permission is listed twice")
        val outcome = store.change(
            caller.groupId,
            PermissionChange(caller.memberId, memberId, grants.toSet()),
        )
        if (outcome is PermissionOutcome.Changed) {
            // After the commit, so a socket is never closed before the rights it
            // would reconnect to are gone.
            outcome.lostPrivate.forEach(registry::disconnect)
            return PermissionOutcome.Changed(outcome.member.copy(online = null), outcome.lostPrivate)
        }
        return outcome
    }

    private fun refused(code: String, message: String) = PermissionOutcome.Refused(GatewayError(code, message))

    private fun isUuid(value: String): Boolean =
        runCatching { UUID.fromString(value).toString() == value.lowercase() }.getOrDefault(false)
}
