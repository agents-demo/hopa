package com.hopa.backend.store

import com.hopa.backend.board.BoardScopes
import com.hopa.backend.gateway.DeviceRegistry
import com.hopa.backend.members.GroupMember
import com.hopa.backend.members.MemberGrant
import com.hopa.backend.members.MemberStore
import com.hopa.backend.members.PermissionChange
import com.hopa.backend.members.PermissionOutcome
import com.hopa.backend.members.PermissionRules
import com.hopa.backend.members.PermissionSnapshot
import com.hopa.backend.members.Permissions
import com.hopa.backend.protocol.GatewayError
import java.sql.Connection

/**
 * Members and their permissions in Postgres (V7, V12.5). Every statement runs in
 * a group transaction, so the policies decide what this store can see: a member
 * of another group reads as absent.
 *
 * A change takes the group's member lock, then the `private` wrap lock that
 * [PgBoardStore.writeWrap] takes. So two managers cannot both step down, and a
 * wrap for a member losing [Permissions.BOARD_PRIVATE] is either written before
 * the drop (and dropped with it) or refused after it.
 */
class PgMemberStore(
    private val db: Database,
    private val registry: DeviceRegistry = DeviceRegistry(),
) : MemberStore {
    override fun list(groupId: String): List<GroupMember> {
        val state = db.tenant(groupId) { connection -> readState(connection, groupId) }
        return state.members.map { row ->
            val devices = (row.directDevices + row.accountId?.let(::accountDevices).orEmpty()).distinct()
            val pending = state.currentSharedEpoch == null || devices.none { it in state.keyHolders }
            GroupMember(
                id = row.id,
                displayName = row.displayName,
                hasAccount = row.accountId != null,
                kind = row.kind,
                grants = row.grants,
                pendingKey = pending,
                online = registry.onlineMember(row.id, row.accountId),
                accountId = row.accountId,
            )
        }
    }

    override fun change(groupId: String, change: PermissionChange): PermissionOutcome {
        var lostPrivate: List<String> = emptyList()
        val refused = db.tenant(groupId) { connection ->
            AdvisoryLocks.members(connection, groupId)
            AdvisoryLocks.scopeKeyWraps(connection, groupId, BoardScopes.PRIVATE)
            val target = permissionsOf(connection, change.memberId)
            val snapshot = PermissionSnapshot(
                caller = permissionsOf(connection, change.callerMemberId).orEmpty(),
                target = target,
                managers = managers(connection),
            )
            PermissionRules.decide(change, snapshot)?.let { return@tenant it }
            for (subject in change.grants.mapNotNull { it.subjectMemberId }.toSet()) {
                if (!isLiveMember(connection, subject)) {
                    return@tenant GatewayError(
                        "E_TENANT",
                        "an approve.for subject must be a member of this group",
                    )
                }
            }
            replace(connection, groupId, change.memberId, change.grants)
            if (Permissions.BOARD_PRIVATE in target!! && Permissions.BOARD_PRIVATE !in change.grants.map { it.permission }) {
                lostPrivate = dropPrivateWraps(connection, groupId, change.memberId)
            }
            null
        }
        if (refused != null) return PermissionOutcome.Refused(refused)
        val member = list(groupId).firstOrNull { it.id == change.memberId }
            ?: return PermissionOutcome.Refused(
                GatewayError("E_TENANT", "no such member in this group"),
            )
        return PermissionOutcome.Changed(member, lostPrivate)
    }

    private class MemberRow(
        val id: String,
        val displayName: String,
        val accountId: String?,
        val kind: String,
        val grants: List<MemberGrant>,
        val directDevices: List<String>,
    )

    private class State(
        val members: List<MemberRow>,
        val currentSharedEpoch: Int?,
        val keyHolders: Set<String>,
    )

    private fun readState(connection: Connection, groupId: String): State {
        val grants = connection.prepareStatement(
            """
            select member_id, permission, subject_member_id
            from member_permissions
            where group_id = ?::uuid
            order by member_id, permission, subject_member_id
            """.trimIndent(),
        ).use {
            it.setString(1, groupId)
            it.executeQuery().use { rows ->
                buildMap<String, MutableList<MemberGrant>> {
                    while (rows.next()) {
                        getOrPut(rows.getString(1)) { mutableListOf() }
                            .add(MemberGrant(rows.getString(2), rows.getString(3)))
                    }
                }
            }
        }
        val devices = connection.prepareStatement(
            "select member_id, id from devices where group_id = ?::uuid and revoked_at is null",
        ).use {
            it.setString(1, groupId)
            it.executeQuery().use { rows ->
                buildMap<String, MutableList<String>> {
                    while (rows.next()) {
                        getOrPut(rows.getString(1)) { mutableListOf() }.add(rows.getString(2))
                    }
                }
            }
        }
        val members = connection.prepareStatement(
            """
            select id, display_name, account_id, kind
            from members
            where group_id = ?::uuid and removed_at is null
            order by display_name, id
            """.trimIndent(),
        ).use {
            it.setString(1, groupId)
            it.executeQuery().use { rows ->
                buildList {
                    while (rows.next()) {
                        val id = rows.getString(1)
                        add(
                            MemberRow(
                                id = id,
                                displayName = rows.getString(2),
                                accountId = rows.getString(3),
                                kind = rows.getString(4),
                                grants = grants[id].orEmpty(),
                                directDevices = devices[id].orEmpty(),
                            ),
                        )
                    }
                }
            }
        }
        val currentEpoch = connection.prepareStatement(
            "select max(key_epoch) from scope_key_wraps where group_id = ?::uuid and scope = 'shared'",
        ).use {
            it.setString(1, groupId)
            it.executeQuery().use { rows ->
                rows.next()
                rows.getInt(1).takeUnless { rows.wasNull() }
            }
        }
        val holders = if (currentEpoch == null) {
            emptySet()
        } else {
            connection.prepareStatement(
                """
                select device_id from scope_key_wraps
                where group_id = ?::uuid and scope = 'shared' and key_epoch = ?
                """.trimIndent(),
            ).use {
                it.setString(1, groupId)
                it.setInt(2, currentEpoch)
                it.executeQuery().use { rows -> buildSet { while (rows.next()) add(rows.getString(1)) } }
            }
        }
        return State(members, currentEpoch, holders)
    }

    /**
     * The live devices of the account's personal space (R32). A shared member's
     * devices live in the account's personal group after V12.3, not in the
     * shared tenant this store is reading. The membership rows name the
     * candidate group; only the personal one is used.
     */
    private fun accountDevices(accountId: String): List<String> {
        val candidates = db.account(accountId) { connection ->
            connection.prepareStatement(
                "select group_id, id from members where account_id = ?::uuid and removed_at is null",
            ).use {
                it.setString(1, accountId)
                it.executeQuery().use { rows ->
                    buildList { while (rows.next()) add(rows.getString(1) to rows.getString(2)) }
                }
            }
        }
        for ((groupId, memberId) in candidates) {
            val devices: List<String>? = db.tenant(groupId) { connection ->
                val personal = connection.prepareStatement("select kind from groups where id = ?::uuid").use {
                    it.setString(1, groupId)
                    it.executeQuery().use { rows -> rows.next() && rows.getString(1) == "personal" }
                }
                if (!personal) {
                    null
                } else {
                    connection.prepareStatement(
                        "select id from devices where member_id = ?::uuid and revoked_at is null",
                    ).use {
                        it.setString(1, memberId)
                        it.executeQuery().use { rows -> buildList<String> { while (rows.next()) add(rows.getString(1)) } }
                    }
                }
            }
            if (devices != null) return devices
        }
        return emptyList()
    }

    /** The member's permission names; null when the member is not in this group. */
    private fun permissionsOf(connection: Connection, memberId: String): Set<String>? =
        connection.prepareStatement(
            """
            select p.permission
            from members m left join member_permissions p on p.member_id = m.id
            where m.id = ?::uuid and m.removed_at is null
            """.trimIndent(),
        ).use {
            it.setString(1, memberId)
            it.executeQuery().use { rows ->
                var found = false
                val permissions = buildSet {
                    while (rows.next()) {
                        found = true
                        rows.getString(1)?.let(::add)
                    }
                }
                permissions.takeIf { found }
            }
        }

    private fun isLiveMember(connection: Connection, memberId: String): Boolean =
        connection.prepareStatement(
            "select 1 from members where id = ?::uuid and removed_at is null",
        ).use {
            it.setString(1, memberId)
            it.executeQuery().use { rows -> rows.next() }
        }

    private fun managers(connection: Connection): Int =
        connection.prepareStatement(
            "select count(distinct member_id) from member_permissions where permission = ?",
        ).use {
            it.setString(1, Permissions.GROUP_MANAGE)
            it.executeQuery().use { rows ->
                rows.next()
                rows.getInt(1)
            }
        }

    private fun replace(
        connection: Connection,
        groupId: String,
        memberId: String,
        grants: Set<MemberGrant>,
    ) {
        connection.prepareStatement("delete from member_permissions where member_id = ?::uuid").use {
            it.setString(1, memberId)
            it.executeUpdate()
        }
        connection.prepareStatement(
            "insert into member_permissions(group_id, member_id, permission, subject_member_id) " +
                "values (?::uuid, ?::uuid, ?, ?::uuid)",
        ).use { statement ->
            for (grant in grants.sortedWith(compareBy({ it.permission }, { it.subjectMemberId ?: "" }))) {
                statement.setString(1, groupId)
                statement.setString(2, memberId)
                statement.setString(3, grant.permission)
                statement.setString(4, grant.subjectMemberId)
                statement.addBatch()
            }
            statement.executeBatch()
        }
    }

    /** Drops the `private` wraps of all the member's devices; returns those devices. */
    private fun dropPrivateWraps(connection: Connection, groupId: String, memberId: String): List<String> {
        connection.prepareStatement(
            """
            delete from scope_key_wraps
            where group_id = ?::uuid and scope = ?
              and device_id in (select id from devices where member_id = ?::uuid)
            """.trimIndent(),
        ).use {
            it.setString(1, groupId)
            it.setString(2, BoardScopes.PRIVATE)
            it.setString(3, memberId)
            it.executeUpdate()
        }
        return connection.prepareStatement("select id from devices where member_id = ?::uuid order by id").use {
            it.setString(1, memberId)
            it.executeQuery().use { rows -> buildList { while (rows.next()) add(rows.getString(1)) } }
        }
    }
}
