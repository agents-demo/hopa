package com.hopa.backend.groups

import com.hopa.backend.auth.DeviceIdentity
import com.hopa.backend.protocol.GatewayError
import com.hopa.backend.store.AdvisoryLocks
import com.hopa.backend.store.Database
import com.hopa.backend.store.TRIGGER_REFUSAL
import java.sql.SQLException
import java.util.UUID
import kotlinx.serialization.Serializable

/**
 * One group as the caller sees it. [permissions] is the caller's own list in
 * this group, deliberately plain strings: the catalogue grows without a
 * response shape change.
 */
@Serializable
data class GroupView(
    val id: String,
    val kind: String,
    val type: String? = null,
    val name: String,
    val memberCount: Int,
    val permissions: List<String>,
)

/** A create request after the template has been applied. */
class GroupCreate(
    val name: String,
    val type: String,
    val wrappedKey: ByteArray,
    val creatorPermissions: Set<String>,
)

sealed interface GroupCreateOutcome {
    data class Created(val group: GroupView) : GroupCreateOutcome

    data class Refused(val error: GatewayError) : GroupCreateOutcome
}

/** The group catalogue the caller may read, and shared-group creation. */
interface GroupStore {
    /** Every group the caller belongs to, by name then id. */
    fun list(caller: DeviceIdentity): List<GroupView>

    /** One group and [memberId]'s permissions in it; null when it is not visible. */
    fun read(groupId: String, memberId: String): GroupView?

    /**
     * Creates a shared group, its creator member, the template grants and the
     * creator device's epoch-0 `shared` key wrap in one transaction.
     */
    fun create(caller: DeviceIdentity, request: GroupCreate): GroupCreateOutcome

    object Empty : GroupStore {
        override fun list(caller: DeviceIdentity): List<GroupView> = emptyList()

        override fun read(groupId: String, memberId: String): GroupView? = null

        override fun create(caller: DeviceIdentity, request: GroupCreate): GroupCreateOutcome =
            GroupCreateOutcome.Refused(GatewayError("E_UNSUPPORTED", "group creation is not configured"))
    }
}

/**
 * Groups in Postgres.
 *
 * The list starts from the caller's member rows under the account policy
 * (V12.1), because `groups` itself still requires `hopa.group_id`. Each group
 * is then read in its own tenant transaction, where the group row, its member
 * count and the caller's permissions are all visible. A device whose member row
 * has no account lists only the group its token names.
 */
class PgGroupStore(private val db: Database) : GroupStore {
    override fun list(caller: DeviceIdentity): List<GroupView> {
        val memberships = caller.accountId?.let { accountId ->
            db.account(accountId) { connection ->
                connection.prepareStatement(
                    "select group_id, id from members " +
                        "where account_id = ?::uuid and removed_at is null",
                ).use {
                    it.setString(1, accountId)
                    it.executeQuery().use { rows ->
                        buildList {
                            while (rows.next()) {
                                add(rows.getString(1) to rows.getString(2))
                            }
                        }
                    }
                }
            }
        } ?: listOf(caller.groupId to caller.memberId)

        return memberships
            .mapNotNull { (groupId, memberId) -> read(groupId, memberId) }
            .sortedWith(compareBy({ it.name }, { it.id }))
    }

    override fun read(groupId: String, memberId: String): GroupView? =
        db.tenant(groupId) { connection ->
            connection.prepareStatement(
                """
                select g.id, g.kind, g.type, g.name,
                       (select count(*) from members m where m.group_id = g.id and m.removed_at is null),
                       coalesce((
                           select string_agg(distinct p.permission, ',' order by p.permission)
                           from member_permissions p
                           where p.group_id = g.id and p.member_id = ?::uuid
                       ), '')
                from groups g
                where g.id = ?::uuid
                """.trimIndent(),
            ).use {
                it.setString(1, memberId)
                it.setString(2, groupId)
                it.executeQuery().use { rows ->
                    if (!rows.next()) {
                        null
                    } else {
                        GroupView(
                            id = rows.getString(1),
                            kind = rows.getString(2),
                            type = rows.getString(3),
                            name = rows.getString(4),
                            memberCount = rows.getInt(5),
                            permissions = split(rows.getString(6)),
                        )
                    }
                }
            }
        }

    override fun create(caller: DeviceIdentity, request: GroupCreate): GroupCreateOutcome {
        val accountId = caller.accountId
            ?: return GroupCreateOutcome.Refused(
                GatewayError("E_TENANT", "creating a group needs an account"),
            )
        val groupId = UUID.randomUUID().toString()
        val memberId = UUID.randomUUID().toString()
        val displayName = personalDisplayName(db, accountId)

        try {
            db.tenant(groupId) { connection ->
                // Serialize the account's shared-group count with an invite
                // acceptance before the trigger reads it.
                AdvisoryLocks.accountGroups(connection, accountId)
                connection.prepareStatement(
                    "insert into groups(id, name, kind, type, owner_account_id) " +
                        "values (?::uuid, ?, 'shared', ?, ?::uuid)",
                ).use {
                    it.setString(1, groupId)
                    it.setString(2, request.name)
                    it.setString(3, request.type)
                    it.setString(4, accountId)
                    it.executeUpdate()
                }
                connection.prepareStatement(
                    "insert into members(id, group_id, role, display_name, account_id, kind) " +
                        "values (?::uuid, ?::uuid, 'owner', ?, ?::uuid, 'person')",
                ).use {
                    it.setString(1, memberId)
                    it.setString(2, groupId)
                    it.setString(3, displayName)
                    it.setString(4, accountId)
                    it.executeUpdate()
                }
                connection.prepareStatement(
                    "insert into member_permissions(group_id, member_id, permission) " +
                        "values (?::uuid, ?::uuid, ?)",
                ).use { statement ->
                    for (permission in request.creatorPermissions.sorted()) {
                        statement.setString(1, groupId)
                        statement.setString(2, memberId)
                        statement.setString(3, permission)
                        statement.addBatch()
                    }
                    statement.executeBatch()
                }
                connection.prepareStatement(
                    "insert into scope_key_wraps(group_id, scope, key_epoch, device_id, wrapped_key, " +
                        "wrapper_device_id, wrapped_at) " +
                        "values (?::uuid, 'shared', 0, ?::uuid, ?, ?::uuid, now())",
                ).use {
                    it.setString(1, groupId)
                    it.setString(2, caller.deviceId)
                    it.setBytes(3, request.wrappedKey)
                    it.setString(4, caller.deviceId)
                    it.executeUpdate()
                }
            }
        } catch (problem: SQLException) {
            if (problem.sqlState == TRIGGER_REFUSAL) {
                return GroupCreateOutcome.Refused(
                    GatewayError("E_CONFLICT", "the account has reached its shared-group limit"),
                )
            }
            throw problem
        }

        val group = read(groupId, memberId)
            ?: return GroupCreateOutcome.Refused(GatewayError("E_CONFLICT", "group was not created"))
        return GroupCreateOutcome.Created(group)
    }

    private fun split(joined: String): List<String> =
        if (joined.isEmpty()) emptyList() else joined.split(',')
}

/** The account's personal-space display name; "Member" when it cannot be read. Never the phone. */
internal fun personalDisplayName(db: Database, accountId: String): String {
    val candidates = db.account(accountId) { connection ->
        connection.prepareStatement(
            "select group_id, display_name from members " +
                "where account_id = ?::uuid and removed_at is null order by created_at, id",
        ).use {
            it.setString(1, accountId)
            it.executeQuery().use { rows ->
                buildList { while (rows.next()) add(rows.getString(1) to rows.getString(2)) }
            }
        }
    }
    for ((groupId, name) in candidates) {
        val personal = db.tenant(groupId) { connection ->
            connection.prepareStatement("select kind from groups where id = ?::uuid").use {
                it.setString(1, groupId)
                it.executeQuery().use { rows -> rows.next() && rows.getString(1) == "personal" }
            }
        }
        if (personal) return name
    }
    return "Member"
}
