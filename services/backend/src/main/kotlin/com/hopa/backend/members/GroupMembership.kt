package com.hopa.backend.members

import com.hopa.backend.auth.DeviceIdentity
import com.hopa.backend.protocol.GatewayError
import com.hopa.backend.store.Database

/** A live member row: the account's place in one group. */
data class MemberRow(
    val id: String,
    val groupId: String,
    val accountId: String?,
    val displayName: String,
)

/**
 * The membership read, deliberately separate from [com.hopa.backend.store.Database.tenant].
 *
 * Every group-scoped request asks this before it names a tenant: the answer is
 * the only thing that lets the request set `hopa.group_id`. A tombstoned row
 * (`removed_at`) is not a member, so a device that left a group is refused
 * exactly like a stranger.
 */
interface GroupMembership {
    fun memberOf(accountId: String, groupId: String): MemberRow?

    object Empty : GroupMembership {
        override fun memberOf(accountId: String, groupId: String): MemberRow? = null
    }
}

/**
 * Postgres membership through the account policy (V12.1). The query runs with
 * `hopa.account_id` only, so row-level security can return the account's own
 * rows across every group it belongs to and nothing else.
 */
class PgGroupMembership(private val db: Database) : GroupMembership {
    override fun memberOf(accountId: String, groupId: String): MemberRow? =
        db.account(accountId) { connection ->
            connection.prepareStatement(
                "select id, group_id, account_id, display_name from members " +
                    "where account_id = ?::uuid and group_id = ?::uuid and removed_at is null",
            ).use {
                it.setString(1, accountId)
                it.setString(2, groupId)
                it.executeQuery().use { rows ->
                    if (!rows.next()) {
                        null
                    } else {
                        MemberRow(
                            id = rows.getString(1),
                            groupId = rows.getString(2),
                            accountId = rows.getString(3),
                            displayName = rows.getString(4),
                        )
                    }
                }
            }
        }
}

/** The group and member a request may act as. */
data class GroupGrant(
    val groupId: String,
    val memberId: String,
    val accountId: String?,
)

sealed interface GroupResolution {
    data class Allowed(val grant: GroupGrant) : GroupResolution

    data class Refused(val error: GatewayError) : GroupResolution
}

/**
 * Resolves the group a request names.
 *
 * A frame without `groupId` keeps the token's default group. The device's own
 * group is always allowed, even when its member row has no account (a pairing
 * founder). Any other group needs a live member row for the caller's account.
 * An unknown group and a foreign one are refused with the same `E_TENANT`, so
 * the answer is not an existence oracle.
 */
class GroupAccess(private val membership: GroupMembership) {
    fun resolve(identity: DeviceIdentity, requestedGroupId: String?): GroupResolution {
        val groupId = requestedGroupId ?: identity.groupId
        if (groupId == identity.groupId) {
            return GroupResolution.Allowed(
                GroupGrant(groupId, identity.memberId, identity.accountId),
            )
        }
        val accountId = identity.accountId ?: return refused()
        val member = membership.memberOf(accountId, groupId) ?: return refused()
        return GroupResolution.Allowed(GroupGrant(groupId, member.id, member.accountId))
    }

    private fun refused(): GroupResolution.Refused =
        GroupResolution.Refused(GatewayError("E_TENANT", "not a member of this group"))
}
