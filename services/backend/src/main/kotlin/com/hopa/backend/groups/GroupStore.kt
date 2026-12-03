package com.hopa.backend.groups

import com.hopa.backend.auth.DeviceIdentity
import com.hopa.backend.store.Database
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

/** The group catalogue the caller may read. */
interface GroupStore {
    /** Every group the caller belongs to, by name then id. */
    fun list(caller: DeviceIdentity): List<GroupView>

    /** One group and [memberId]'s permissions in it; null when it is not visible. */
    fun read(groupId: String, memberId: String): GroupView?

    object Empty : GroupStore {
        override fun list(caller: DeviceIdentity): List<GroupView> = emptyList()

        override fun read(groupId: String, memberId: String): GroupView? = null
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
                       (select count(*) from members m where m.group_id = g.id),
                       coalesce((
                           select string_agg(p.permission, ',' order by p.permission)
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

    private fun split(joined: String): List<String> =
        if (joined.isEmpty()) emptyList() else joined.split(',')
}
