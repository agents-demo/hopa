package com.hopa.backend.store

import com.hopa.backend.tasks.E_DEADLINE_BODY
import com.hopa.backend.tasks.E_UNDELIVERABLE_BODY
import com.hopa.backend.tasks.TaskRecord
import com.hopa.backend.tasks.TaskStore
import java.nio.charset.StandardCharsets
import java.sql.Connection
import java.sql.ResultSet
import java.sql.Timestamp
import java.sql.Types
import java.time.Instant
import javax.sql.rowset.serial.SerialBlob
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put

/**
 * The durable task table and its idempotency window. Every statement runs in a
 * group transaction, so the policies decide what this repository can see.
 */
class PgTaskStore(
    private val db: Database,
    private val clock: () -> Long = System::currentTimeMillis,
) : TaskStore {
    override fun remember(groupId: String, messageId: String, task: TaskRecord): Boolean {
        val now = clock()
        return db.tenant(groupId) { connection ->
            val response = buildJsonObject {
                put("taskId", task.id)
                put("state", task.state)
            }.toString()
            val claimed = connection.prepareStatement(
                """
                insert into idempotency_keys(group_id, message_id, response, expires_at)
                values (?::uuid, ?::uuid, ?::jsonb, ?)
                on conflict (group_id, message_id) do update
                  set response = excluded.response, expires_at = excluded.expires_at
                  where idempotency_keys.expires_at <= ?
                """.trimIndent(),
            ).use {
                it.setString(1, groupId)
                it.setString(2, messageId)
                it.setString(3, response)
                it.setTimestamp(4, timestamp(now + IDEMPOTENCY_MS))
                it.setTimestamp(5, timestamp(now))
                it.executeUpdate()
            }
            if (claimed != 1) return@tenant false

            connection.prepareStatement(
                """
                insert into tasks(id, group_id, member_id, from_device, to_device,
                                  message_id, state, trace_id, body, deadline_at,
                                  type, created_at, updated_at)
                values (?::uuid, ?::uuid, ?::uuid, ?::uuid, ?::uuid, ?::uuid,
                        ?, ?, ?, ?, ?, ?, ?)
                """.trimIndent(),
            ).use {
                it.setString(1, task.id)
                it.setString(2, task.groupId)
                it.setString(3, task.memberId)
                // A server-authored task has no originating device; V2 made the
                // column nullable for exactly this row.
                if (task.from == SERVER_FROM) {
                    it.setNull(4, Types.OTHER)
                } else {
                    it.setString(4, task.from)
                }
                it.setString(5, task.to)
                it.setString(6, task.messageId)
                it.setString(7, task.state)
                it.setString(8, task.trace)
                it.setBytes(9, task.body.toString().toByteArray(StandardCharsets.UTF_8))
                it.setTimestamp(10, timestamp(task.deadlineAt))
                it.setString(11, task.type)
                it.setTimestamp(12, timestamp(now))
                it.setTimestamp(13, timestamp(now))
                it.executeUpdate()
            }
            true
        }
    }

    override fun recall(groupId: String, messageId: String): TaskRecord? {
        val taskId = db.tenant(groupId) { connection ->
            connection.prepareStatement(
                "select response->>'taskId' as task_id from idempotency_keys " +
                    "where group_id = ?::uuid and message_id = ?::uuid and expires_at > ?",
            ).use {
                it.setString(1, groupId)
                it.setString(2, messageId)
                it.setTimestamp(3, timestamp(clock()))
                it.executeQuery().use { rows -> if (rows.next()) rows.getString(1) else null }
            }
        } ?: return null

        return find(taskId, groupId)
    }

    override fun find(taskId: String, groupId: String): TaskRecord? =
        db.tenant(groupId) { connection ->
            connection.prepareStatement("$SELECT where id = ?::uuid").use {
                it.setString(1, taskId)
                it.executeQuery().use { rows -> if (rows.next()) map(rows) else null }
            }
        }

    override fun update(task: TaskRecord) {
        db.tenant(task.groupId) { connection ->
            connection.prepareStatement(
                "update tasks set state = ?, updated_at = ? where id = ?::uuid",
            ).use {
                it.setString(1, task.state)
                it.setTimestamp(2, timestamp(clock()))
                it.setString(3, task.id)
                it.executeUpdate()
            }
        }
    }

    override fun pendingFor(deviceId: String, groupId: String, now: Long): List<TaskRecord> =
        db.tenant(groupId) { connection ->
            connection.prepareStatement(
                "$SELECT where to_device = ?::uuid and state in ('queued','delivered','needs_approval') " +
                    "and deadline_at > ? order by created_at",
            ).use {
                it.setString(1, deviceId)
                it.setTimestamp(2, timestamp(now))
                it.executeQuery().use { rows -> buildList { while (rows.next()) add(map(rows)) } }
            }
        }

    override fun markDelivered(taskId: String, groupId: String) {
        db.tenant(groupId) { connection ->
            connection.prepareStatement(
                "update tasks set state = 'delivered', updated_at = ? where id = ?::uuid",
            ).use {
                it.setTimestamp(1, timestamp(clock()))
                it.setString(2, taskId)
                it.executeUpdate()
            }
        }
    }

    override fun event(taskId: String, groupId: String, kind: String, body: JsonObject, at: Long) {
        db.tenant(groupId) { connection ->
            // Serialise per task: two events racing for the same task would both
            // read max(seq) and one would lose on the unique (task_id, seq).
            connection.prepareStatement("select 1 from tasks where id = ?::uuid for update").use {
                it.setString(1, taskId)
                it.executeQuery().use { rows -> rows.next() }
            }
            insertEvent(connection, taskId, groupId, kind, body, at)
        }
    }

    override fun expireDue(groupId: String, now: Long): List<TaskRecord> =
        db.tenant(groupId) { connection ->
            // The row update and its `expired` event land on one connection in
            // one transaction: a reconnect can never see the `failed` row without
            // its event, or the event without the row.
            val closed = connection.prepareStatement(
                """
                update tasks
                set state = 'failed', updated_at = ?
                where group_id = ?::uuid
                  and state in ('queued','delivered','acked','progress','needs_approval')
                  and deadline_at <= ?
                returning id, group_id, member_id, from_device, to_device, message_id,
                          state, trace_id, body, deadline_at, type, created_at
                """.trimIndent(),
            ).use {
                it.setTimestamp(1, timestamp(now))
                it.setString(2, groupId)
                it.setTimestamp(3, timestamp(now))
                it.executeQuery().use { rows -> buildList { while (rows.next()) add(map(rows)) } }
            }
            closed.forEach { task ->
                insertEvent(
                    connection,
                    task.id,
                    groupId,
                    "expired",
                    E_DEADLINE_BODY,
                    now,
                )
            }
            closed
        }

    override fun failUndeliverable(taskId: String, groupId: String, now: Long): TaskRecord? =
        db.tenant(groupId) { connection ->
            // The row update and its `undeliverable` event land on one connection
            // in one transaction, exactly as [expireDue]: a reconnect can never
            // see the `failed` row without its event, or the event without the row.
            val failed = connection.prepareStatement(
                """
                update tasks
                set state = 'failed', updated_at = ?
                where id = ?::uuid
                  and group_id = ?::uuid
                  and state in ('queued','delivered','acked','progress','needs_approval')
                returning id, group_id, member_id, from_device, to_device, message_id,
                          state, trace_id, body, deadline_at, type, created_at
                """.trimIndent(),
            ).use {
                it.setTimestamp(1, timestamp(now))
                it.setString(2, taskId)
                it.setString(3, groupId)
                it.executeQuery().use { rows -> if (rows.next()) map(rows) else null }
            }
            if (failed != null) {
                insertEvent(connection, taskId, groupId, "undeliverable", E_UNDELIVERABLE_BODY, now)
            }
            failed
        }

    override fun deliveryCount(taskId: String, groupId: String): Int =
        db.tenant(groupId) { connection ->
            connection.prepareStatement(
                "select count(*) from task_events where task_id = ?::uuid and kind = 'deliver'",
            ).use {
                it.setString(1, taskId)
                it.executeQuery().use { rows -> rows.next(); rows.getInt(1) }
            }
        }

    override fun eventKinds(taskId: String, groupId: String): List<String> =
        db.tenant(groupId) { connection ->
            connection.prepareStatement(
                "select kind from task_events where task_id = ?::uuid order by seq",
            ).use {
                it.setString(1, taskId)
                it.executeQuery().use { rows ->
                    buildList { while (rows.next()) add(rows.getString(1)) }
                }
            }
        }

    private fun insertEvent(
        connection: Connection,
        taskId: String,
        groupId: String,
        kind: String,
        body: JsonObject,
        at: Long,
    ) {
        connection.prepareStatement(
            """
            insert into task_events(task_id, group_id, seq, kind, body, at)
            values (?::uuid, ?::uuid,
                    (select coalesce(max(seq), 0) + 1 from task_events where task_id = ?::uuid),
                    ?, ?, ?)
            """.trimIndent(),
        ).use {
            it.setString(1, taskId)
            it.setString(2, groupId)
            it.setString(3, taskId)
            it.setString(4, kind)
            it.setBytes(5, body.toString().toByteArray(StandardCharsets.UTF_8))
            it.setTimestamp(6, timestamp(at))
            it.executeUpdate()
        }
    }

    private fun map(rows: ResultSet): TaskRecord = TaskRecord(
        id = rows.getString("id"),
        groupId = rows.getString("group_id"),
        memberId = rows.getString("member_id"),
        // A server-authored row has SQL NULL here; the in-memory model spells
        // that as "server" rather than a nullable field.
        from = rows.getString("from_device") ?: SERVER_FROM,
        to = rows.getString("to_device"),
        messageId = rows.getString("message_id"),
        trace = rows.getString("trace_id"),
        ts = rows.getTimestamp("created_at").toInstant().toEpochMilli(),
        body = Json.parseToJsonElement(
            String(rows.getBytes("body"), StandardCharsets.UTF_8),
        ).jsonObject,
        state = rows.getString("state"),
        deadlineAt = rows.getTimestamp("deadline_at").toInstant().toEpochMilli(),
        type = rows.getString("type"),
    )

    private fun timestamp(millis: Long): Timestamp = Timestamp.from(Instant.ofEpochMilli(millis))

    private companion object {
        const val IDEMPOTENCY_MS = 24L * 60 * 60 * 1000
        const val SERVER_FROM = "server"
        const val SELECT =
            "select id, group_id, member_id, from_device, to_device, message_id, " +
                "state, trace_id, body, deadline_at, type, created_at from tasks"
    }
}
