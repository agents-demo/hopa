package com.hopa.backend.groups

import com.hopa.backend.protocol.GatewayError
import com.hopa.backend.store.AdvisoryLocks
import com.hopa.backend.store.Database
import com.hopa.backend.store.TRIGGER_REFUSAL
import java.sql.SQLException
import java.sql.Timestamp
import java.time.Instant
import java.util.UUID

/**
 * Invites in Postgres. Creation and listing run in the group tenant; the
 * presented-hash lookup runs in [Database.invite], before a group is known.
 * Acceptance re-reads the row under the tenant and consumes it with one guarded
 * UPDATE, so two devices presenting the same secret cannot both create a member.
 */
class PgInviteStore(private val db: Database) : InviteStore {
    override fun insert(
        groupId: String,
        createdByMemberId: String,
        kind: String,
        secretHash: ByteArray,
        expiresAt: Long,
    ): InviteView? =
        db.tenant(groupId) { connection ->
            connection.prepareStatement(
                """
                insert into group_invites(group_id, kind, secret_hash, created_by_member_id, expires_at)
                values (?::uuid, ?, ?, ?::uuid, ?)
                returning id, kind, created_by_member_id, expires_at, accepted_at, accepted_by_account_id
                """.trimIndent(),
            ).use {
                it.setString(1, groupId)
                it.setString(2, kind)
                it.setBytes(3, secretHash)
                it.setString(4, createdByMemberId)
                it.setTimestamp(5, Timestamp.from(Instant.ofEpochMilli(expiresAt)))
                it.executeQuery().use { rows ->
                    if (!rows.next()) {
                        null
                    } else {
                        InviteView(
                            id = rows.getString(1),
                            kind = rows.getString(2),
                            createdBy = rows.getString(3),
                            expiresAt = rows.getTimestamp(4).toInstant().toString(),
                            acceptedAt = rows.getTimestamp(5)?.toInstant()?.toString(),
                            acceptedBy = rows.getString(6),
                        )
                    }
                }
            }
        }

    override fun list(groupId: String): List<InviteView> =
        db.tenant(groupId) { connection ->
            connection.prepareStatement(
                """
                select id, kind, created_by_member_id, expires_at, accepted_at, accepted_by_account_id
                from group_invites
                where group_id = ?::uuid
                order by created_at, id
                """.trimIndent(),
            ).use {
                it.setString(1, groupId)
                it.executeQuery().use { rows ->
                    buildList {
                        while (rows.next()) {
                            add(
                                InviteView(
                                    id = rows.getString(1),
                                    kind = rows.getString(2),
                                    createdBy = rows.getString(3),
                                    expiresAt = rows.getTimestamp(4).toInstant().toString(),
                                    acceptedAt = rows.getTimestamp(5)?.toInstant()?.toString(),
                                    acceptedBy = rows.getString(6),
                                ),
                            )
                        }
                    }
                }
            }
        }

    override fun find(secretHashHex: String): InviteRecord? =
        db.invite(secretHashHex) { connection ->
            connection.prepareStatement(
                """
                select id, group_id, kind, created_by_member_id, expires_at, accepted_at
                from group_invites
                where secret_hash = decode(?, 'hex')
                """.trimIndent(),
            ).use {
                it.setString(1, secretHashHex)
                it.executeQuery().use { rows ->
                    if (!rows.next()) {
                        null
                    } else {
                        InviteRecord(
                            id = rows.getString(1),
                            groupId = rows.getString(2),
                            kind = rows.getString(3),
                            createdByMemberId = rows.getString(4),
                            expiresAt = rows.getTimestamp(5).toInstant().toEpochMilli(),
                            acceptedAt = rows.getTimestamp(6)?.toInstant()?.toEpochMilli(),
                        )
                    }
                }
            }
        }

    override fun accept(
        record: InviteRecord,
        accountId: String,
        displayName: String?,
        grants: Set<String>,
    ): AcceptInviteOutcome {
        // The personal-space name is read before the tenant transaction so the
        // trigger's account-scoped count never shares this connection.
        val name = displayName ?: personalDisplayName(db, accountId)
        return try {
            db.tenant(record.groupId) { connection ->
                // The account lock comes first so a concurrent group creation
                // and this join cannot both find room for the twentieth group.
                AdvisoryLocks.accountGroups(connection, accountId)
                AdvisoryLocks.members(connection, record.groupId)
                if (isLiveMember(connection, record.groupId, accountId)) {
                    return@tenant AcceptInviteOutcome.Refused(
                        GatewayError("E_CONFLICT", "the account is already a member of this group"),
                    )
                }
                val consumed = connection.prepareStatement(
                    """
                    update group_invites
                    set accepted_at = now(), accepted_by_account_id = ?::uuid
                    where id = ?::uuid and accepted_at is null and expires_at > now()
                    """.trimIndent(),
                ).use {
                    it.setString(1, accountId)
                    it.setString(2, record.id)
                    it.executeUpdate()
                }
                if (consumed != 1) {
                    return@tenant AcceptInviteOutcome.Refused(
                        GatewayError("E_CONFLICT", "invite is no longer available"),
                    )
                }

                val memberId = UUID.randomUUID().toString()
                connection.prepareStatement(
                    "insert into members(id, group_id, role, display_name, account_id, kind) " +
                        "values (?::uuid, ?::uuid, 'member', ?, ?::uuid, 'person')",
                ).use {
                    it.setString(1, memberId)
                    it.setString(2, record.groupId)
                    it.setString(3, name)
                    it.setString(4, accountId)
                    it.executeUpdate()
                }
                connection.prepareStatement(
                    "insert into member_permissions(group_id, member_id, permission) " +
                        "values (?::uuid, ?::uuid, ?)",
                ).use { statement ->
                    for (permission in grants.sorted()) {
                        statement.setString(1, record.groupId)
                        statement.setString(2, memberId)
                        statement.setString(3, permission)
                        statement.addBatch()
                    }
                    statement.executeBatch()
                }
                AcceptInviteOutcome.Accepted(memberId)
            }
        } catch (problem: SQLException) {
            if (problem.sqlState == TRIGGER_REFUSAL) {
                AcceptInviteOutcome.Refused(
                    GatewayError("E_CONFLICT", "the group cannot accept this member"),
                )
            } else {
                throw problem
            }
        }
    }

    private fun isLiveMember(connection: java.sql.Connection, groupId: String, accountId: String): Boolean =
        connection.prepareStatement(
            "select 1 from members where group_id = ?::uuid and account_id = ?::uuid and removed_at is null",
        ).use {
            it.setString(1, groupId)
            it.setString(2, accountId)
            it.executeQuery().use { rows -> rows.next() }
        }
}
