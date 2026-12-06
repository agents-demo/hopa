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
            val direct = row.directDevices.map { it.asMemberDevice(row.id) }
            val account = row.accountId?.let(::accountDevices).orEmpty().map { it.asMemberDevice(row.id) }
            val devices = (direct + account).distinctBy { it.id }
            // A personal space has no shared group key, so `pendingKey` is not
            // applicable there; only a shared member can wait for one.
            val pending = state.kind == "shared" &&
                (state.currentSharedEpoch == null || devices.none { it.id in state.keyHolders })
            GroupMember(
                id = row.id,
                displayName = row.displayName,
                hasAccount = row.accountId != null,
                kind = row.kind,
                grants = row.grants,
                pendingKey = pending,
                online = registry.onlineMember(row.id, row.accountId),
                devices = devices,
                accountId = row.accountId,
            )
        }
    }

    override fun change(groupId: String, change: PermissionChange): PermissionOutcome {
        // A shared member's devices live in that account's personal group after
        // V12.3. Resolve them before the locked transaction so the private wraps
        // can be deleted by explicit device id: the tenant subquery alone would
        // see no device of an account-owned member (Critical 1).
        val targetDevices = memberDevices(groupId, change.memberId)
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
                lostPrivate = dropPrivateWraps(connection, groupId, targetDevices)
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
        val directDevices: List<DeviceInfo>,
    )

    /** One live device's non-secret fields; the shared member id is applied by [asMemberDevice]. */
    private class DeviceInfo(
        val id: String,
        val publicKey: ByteArray?,
        val name: String?,
    ) {
        fun asMemberDevice(memberId: String): com.hopa.backend.members.MemberDevice =
            com.hopa.backend.members.MemberDevice(
                id = id,
                memberId = memberId,
                publicKey = publicKey?.let {
                    java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(it)
                },
                name = name,
            )
    }

    private class State(
        val kind: String,
        val members: List<MemberRow>,
        val currentSharedEpoch: Int?,
        val keyHolders: Set<String>,
    )

    private fun readState(connection: Connection, groupId: String): State {
        val kind = connection.prepareStatement("select kind from groups where id = ?::uuid").use {
            it.setString(1, groupId)
            it.executeQuery().use { rows -> if (rows.next()) rows.getString(1) else "" }
        }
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
            "select member_id, id, public_key, name from devices where group_id = ?::uuid and revoked_at is null",
        ).use {
            it.setString(1, groupId)
            it.executeQuery().use { rows ->
                buildMap<String, MutableList<DeviceInfo>> {
                    while (rows.next()) {
                        getOrPut(rows.getString(1)) { mutableListOf() }.add(
                            DeviceInfo(
                                id = rows.getString(2),
                                publicKey = rows.getBytes(3),
                                name = rows.getString(4),
                            ),
                        )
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
        return State(kind, members, currentEpoch, holders)
    }

    /**
     * The live devices that can hold a private wrap for [memberId]: the member's
     * own devices in this (shared) group, plus the devices of the account's
     * personal space after V12.3. The latter is read through
     * [Database.account]/[Database.tenant] because the shared tenant cannot see
     * another group's devices. An account-less member keeps its direct devices.
     */
    private fun memberDevices(groupId: String, memberId: String): List<String> {
        val resolved = db.tenant(groupId) { connection ->
            connection.prepareStatement(
                "select account_id::text from members where id = ?::uuid and removed_at is null",
            ).use {
                it.setString(1, memberId)
                it.executeQuery().use { rows -> if (rows.next()) rows.getString(1) else null }
            }
        }
        val direct = db.tenant(groupId) { connection ->
            connection.prepareStatement(
                "select id from devices where member_id = ?::uuid and revoked_at is null",
            ).use {
                it.setString(1, memberId)
                it.executeQuery().use { rows -> buildList { while (rows.next()) add(rows.getString(1)) } }
            }
        }
        val account = resolved?.let(::accountDevices).orEmpty().map { it.id }
        return (direct + account).distinct()
    }

    /**
     * The live devices of the account's personal space (R32). A shared member's
     * devices live in the account's personal group after V12.3, not in the
     * shared tenant this store is reading. The membership rows name the
     * candidate group; only the personal one is used.
     */
    private fun accountDevices(accountId: String): List<DeviceInfo> {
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
            val devices: List<DeviceInfo>? = db.tenant(groupId) { connection ->
                val personal = connection.prepareStatement("select kind from groups where id = ?::uuid").use {
                    it.setString(1, groupId)
                    it.executeQuery().use { rows -> rows.next() && rows.getString(1) == "personal" }
                }
                if (!personal) {
                    null
                } else {
                    connection.prepareStatement(
                        "select id, public_key, name from devices where member_id = ?::uuid and revoked_at is null",
                    ).use {
                        it.setString(1, memberId)
                        it.executeQuery().use { rows ->
                            buildList<DeviceInfo> {
                                while (rows.next()) {
                                    add(DeviceInfo(rows.getString(1), rows.getBytes(2), rows.getString(3)))
                                }
                            }
                        }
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
            """
            select count(distinct p.member_id)
            from member_permissions p
            join members m on m.id = p.member_id and m.group_id = p.group_id
            where p.permission = ? and m.removed_at is null
            """.trimIndent(),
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

    /**
     * Drops the `private` wraps of exactly [deviceIds] in this group and returns
     * the devices that were disconnected. The ids are resolved before the
     * transaction because an account-owned member's devices live in its personal
     * group, which the shared tenant cannot see (Critical 1).
     */
    private fun dropPrivateWraps(connection: Connection, groupId: String, deviceIds: List<String>): List<String> {
        if (deviceIds.isEmpty()) return emptyList()
        connection.prepareStatement(
            """
            delete from scope_key_wraps
            where group_id = ?::uuid and scope = ?
              and device_id = any (?::uuid[])
            """.trimIndent(),
        ).use {
            it.setString(1, groupId)
            it.setString(2, BoardScopes.PRIVATE)
            it.setArray(3, connection.createArrayOf("uuid", deviceIds.toTypedArray()))
            it.executeUpdate()
        }
        return deviceIds.sorted()
    }
}
