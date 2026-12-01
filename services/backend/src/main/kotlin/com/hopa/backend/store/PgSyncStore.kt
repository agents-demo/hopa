package com.hopa.backend.store

import com.hopa.backend.sync.NewSyncOp
import com.hopa.backend.sync.SyncAck
import com.hopa.backend.sync.SyncConflict
import com.hopa.backend.sync.SyncOp
import com.hopa.backend.sync.SyncService
import com.hopa.backend.sync.SyncStore
import com.hopa.backend.sync.bodyHash
import java.sql.Connection
import java.sql.SQLException
import java.sql.Timestamp
import java.time.Instant

/**
 * The sync op log in Postgres (V10). Every statement runs in a household
 * transaction, so the policies decide what this repository can see.
 *
 * An append first locks `sync_heads`, inserting the row at 0 when it is missing.
 * The lock serializes appends of one household, so the op-id check that follows
 * sees every op committed before it and seqs are handed out one at a time. A
 * duplicated op id writes nothing and burns no seq; another kind, thread or turn
 * under the same op id, or a turn already in its thread, is a [SyncConflict].
 *
 * `op_id` is the idempotency key and the ciphertext is intentionally
 * non-deterministic: a client reseals its whole history with a fresh IV on every
 * pass, so a retry is never byte-identical. A duplicate is therefore decided by
 * what the op names (`kind`, `thread_id`, `turn_id`), never by `body_hash`;
 * the hash stays as an integrity and diagnostic column.
 */
class PgSyncStore(
    private val db: Database,
    private val clock: () -> Long = System::currentTimeMillis,
) : SyncStore {
    override fun append(householdId: String, memberId: String, deviceId: String, op: NewSyncOp): SyncAck =
        appendBatch(householdId, memberId, deviceId, listOf(op)).single()

    override fun appendBatch(
        householdId: String,
        memberId: String,
        deviceId: String,
        ops: List<NewSyncOp>,
    ): List<SyncAck> {
        checkBatch(ops)
        if (ops.isEmpty()) return emptyList()
        return try {
            db.tenant(householdId) { connection ->
                appendAll(connection, householdId, memberId, deviceId, ops)
            }
        } catch (problem: SQLException) {
            if (problem.sqlState == UNIQUE_VIOLATION) {
                throw SyncConflict("the turn is already stored in its thread")
            }
            throw problem
        }
    }

    override fun opsAfter(householdId: String, memberId: String, after: Long, limit: Int): List<SyncOp> =
        db.tenant(householdId) { connection ->
            connection.prepareStatement(
                """
                select seq, op_id, kind, thread_id, turn_id, from_device, member_id, body, client_at, created_at
                from sync_ops
                where household_id = ?::uuid and member_id = ?::uuid and seq > ?
                order by seq
                limit ?
                """.trimIndent(),
            ).use {
                it.setString(1, householdId)
                it.setString(2, memberId)
                it.setLong(3, after)
                it.setInt(4, limit)
                it.executeQuery().use { rows ->
                    buildList {
                        while (rows.next()) {
                            add(
                                SyncOp(
                                    seq = rows.getLong(1),
                                    opId = rows.getString(2),
                                    kind = rows.getString(3),
                                    threadId = rows.getString(4),
                                    turnId = rows.getString(5),
                                    fromDevice = rows.getString(6),
                                    memberId = rows.getString(7),
                                    body = rows.getBytes(8),
                                    clientAt = rows.getLong(9),
                                    createdAt = rows.getTimestamp(10).time,
                                ),
                            )
                        }
                    }
                }
            }
        }

    override fun head(householdId: String): Long = db.tenant(householdId) { connection ->
        connection.prepareStatement(
            "select last_seq from sync_heads where household_id = ?::uuid",
        ).use {
            it.setString(1, householdId)
            it.executeQuery().use { rows -> if (rows.next()) rows.getLong(1) else 0L }
        }
    }

    private fun appendAll(
        connection: Connection,
        householdId: String,
        memberId: String,
        deviceId: String,
        ops: List<NewSyncOp>,
    ): List<SyncAck> {
        var head = lockedHead(connection, householdId)
        val createdAt = timestamp(clock())
        val acks = ops.map { op ->
            val existing = findByOpId(connection, householdId, op.opId)
            if (existing != null) {
                if (existing.namesAnotherOp(op)) {
                    throw SyncConflict("the op id is already stored with another kind, thread or turn")
                }
                SyncAck(op.opId, existing.seq, duplicate = true)
            } else {
                head += 1
                insert(connection, householdId, head, memberId, deviceId, op, createdAt)
                SyncAck(op.opId, head, duplicate = false)
            }
        }
        if (acks.any { !it.duplicate }) {
            connection.prepareStatement(
                "update sync_heads set last_seq = ? where household_id = ?::uuid",
            ).use {
                it.setLong(1, head)
                it.setString(2, householdId)
                it.executeUpdate()
            }
        }
        return acks
    }

    /**
     * The household's last seq, with its row locked until commit. A missing row
     * is inserted at 0; `do nothing` on a concurrent first append makes the
     * second one wait for the winner, so both then see the same row.
     */
    private fun lockedHead(connection: Connection, householdId: String): Long {
        headForUpdate(connection, householdId)?.let { return it }
        connection.prepareStatement(
            "insert into sync_heads(household_id, last_seq) values (?::uuid, 0) on conflict (household_id) do nothing",
        ).use {
            it.setString(1, householdId)
            it.executeUpdate()
        }
        return headForUpdate(connection, householdId) ?: 0L
    }

    private fun headForUpdate(connection: Connection, householdId: String): Long? =
        connection.prepareStatement(
            "select last_seq from sync_heads where household_id = ?::uuid for update",
        ).use {
            it.setString(1, householdId)
            it.executeQuery().use { rows -> if (rows.next()) rows.getLong(1) else null }
        }

    private class Existing(
        val seq: Long,
        val kind: String,
        val threadId: String,
        val turnId: String?,
    ) {
        /** The op id was reused for something that is not the op stored under it. */
        fun namesAnotherOp(op: NewSyncOp): Boolean =
            kind != op.kind || threadId != op.threadId || turnId != op.turnId
    }

    private fun findByOpId(connection: Connection, householdId: String, opId: String): Existing? =
        connection.prepareStatement(
            "select seq, kind, thread_id, turn_id from sync_ops where household_id = ?::uuid and op_id = ?",
        ).use {
            it.setString(1, householdId)
            it.setString(2, opId)
            it.executeQuery().use { rows ->
                if (rows.next()) Existing(rows.getLong(1), rows.getString(2), rows.getString(3), rows.getString(4)) else null
            }
        }

    private fun insert(
        connection: Connection,
        householdId: String,
        seq: Long,
        memberId: String,
        deviceId: String,
        op: NewSyncOp,
        createdAt: Timestamp,
    ) {
        connection.prepareStatement(
            """
            insert into sync_ops(household_id, seq, op_id, kind, thread_id, turn_id, from_device, member_id,
                                 body, body_hash, size, client_at, created_at)
            values (?::uuid, ?, ?, ?, ?, ?, ?::uuid, ?::uuid, ?, ?, ?, ?, ?)
            """.trimIndent(),
        ).use {
            it.setString(1, householdId)
            it.setLong(2, seq)
            it.setString(3, op.opId)
            it.setString(4, op.kind)
            it.setString(5, op.threadId)
            it.setString(6, op.turnId)
            it.setString(7, deviceId)
            it.setString(8, memberId)
            it.setBytes(9, op.body)
            it.setBytes(10, bodyHash(op.body))
            it.setInt(11, op.body.size)
            it.setLong(12, op.clientAt)
            it.setTimestamp(13, createdAt)
            it.executeUpdate()
        }
    }

    private fun checkBatch(ops: List<NewSyncOp>) {
        require(ops.size <= SyncService.MAX_OPS_PER_PUSH) {
            "a push carries at most ${SyncService.MAX_OPS_PER_PUSH} ops"
        }
        for (op in ops) {
            require(op.body.size >= SyncService.MIN_OP_BYTES) {
                "ciphertext is shorter than IV and tag"
            }
            require(op.body.size <= SyncService.MAX_OP_BYTES) {
                "ciphertext is larger than ${SyncService.MAX_OP_BYTES} bytes"
            }
        }
    }

    private fun timestamp(millis: Long): Timestamp = Timestamp.from(Instant.ofEpochMilli(millis))

    private companion object {
        /** `unique_violation`: the op log's op-id or turn index refused the row. */
        const val UNIQUE_VIOLATION = "23505"
    }
}
