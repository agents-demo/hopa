package com.hopa.backend.groups

import com.hopa.backend.ServerConfig
import com.hopa.backend.gateway.DeviceRegistry
import com.hopa.backend.harness.CrossGroupAttempts
import com.hopa.backend.harness.CrossGroupTarget
import com.hopa.backend.harness.FakeDevice
import com.hopa.backend.harness.PostgresHarness
import com.hopa.backend.harness.newDevice
import com.hopa.backend.harness.newGroup
import com.hopa.backend.harness.seedAccount
import com.hopa.backend.http.RateLimiter
import com.hopa.backend.members.Permissions
import com.hopa.backend.members.PgGroupMembership
import com.hopa.backend.module
import com.hopa.backend.pairing.PgAuth
import com.hopa.backend.pairing.Tokens
import com.hopa.backend.personal.PgPersonalKeyStore
import com.hopa.backend.protocol.Envelope
import com.hopa.backend.store.PgBlobStore
import com.hopa.backend.store.PgBoardStore
import com.hopa.backend.store.PgDevices
import com.hopa.backend.store.PgMemberStore
import com.hopa.backend.store.PgSyncStore
import com.hopa.backend.store.PgTaskStore
import com.hopa.backend.trace.PgTraceStore
import io.ktor.client.plugins.websocket.WebSockets
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpStatusCode
import io.ktor.server.testing.testApplication
import java.sql.Connection
import java.sql.Timestamp
import java.time.Instant
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Gate 1 on the real stack (week 4, §8.1): a thousand requests and frames from
 * an account in two groups try to reach a shared group and a personal space
 * that account does not belong to. Every one is `E_TENANT`, and not one row of
 * the other spaces changes.
 *
 * The caller is one account with two memberships (its personal space and a
 * shared group), so admission cannot be inferred from the token alone. The
 * target is another account's shared group plus that account's personal space,
 * which is where a permissioned member would try first.
 */
class GroupIsolationTest {
    private val db = PostgresHarness.appDatabase()
    private val random = java.security.SecureRandom()
    private val phoneCounter = AtomicInteger(40_000_000)

    private data class Space(
        val groupId: String,
        val memberId: String,
        val deviceId: String,
        val accountId: String?,
        val token: String,
        val label: String,
    )

    private data class Target(
        val space: Space,
        val taskId: String,
        val opId: String,
        val traceId: String,
        val fileId: String,
    ) {
        fun crossGroupTarget() = CrossGroupTarget(
            label = space.label,
            groupId = space.groupId,
            memberId = space.memberId,
            deviceId = space.deviceId,
            taskId = taskId,
            opId = opId,
            traceId = traceId,
            fileId = fileId,
        )
    }

    private fun account(): String {
        val id = UUID.randomUUID().toString()
        db.read { connection ->
            connection.prepareStatement(
                "insert into accounts(id, phone, password_hash, verified_at) values (?::uuid, ?, 'hash', now())",
            ).use {
                it.setString(1, id)
                it.setString(2, "+9725" + phoneCounter.incrementAndGet())
                it.executeUpdate()
            }
        }
        return id
    }

    private fun mint(group: String, device: String): String {
        val token = Tokens.mint()
        db.tenant(group) { connection ->
            connection.prepareStatement(
                "insert into access_tokens(id, device_id, group_id, token_hash, expires_at) " +
                    "values (gen_random_uuid(), ?::uuid, ?::uuid, ?, ?)",
            ).use {
                it.setString(1, device)
                it.setString(2, group)
                it.setBytes(3, Tokens.hash(token))
                it.setTimestamp(4, Timestamp.from(Instant.now().plusSeconds(3_600)))
                it.executeUpdate()
            }
        }
        return token
    }

    /** An account's own personal space (sign-up's shape) with a live token. */
    private fun personal(displayName: String): Space {
        val seeded = seedAccount(db, displayName)
        return Space(
            seeded.groupId,
            seeded.memberId,
            seeded.deviceId,
            seeded.accountId,
            mint(seeded.groupId, seeded.deviceId),
            "$displayName personal",
        )
    }

    /** A shared group whose owner is [accountId], with a live device and token. */
    private fun shared(accountId: String, displayName: String): Space {
        val groupId = newGroup()
        val memberId = UUID.randomUUID().toString()
        val deviceId = newDevice()
        db.tenant(groupId) { connection ->
            connection.prepareStatement(
                "insert into groups(id, name, kind, type, owner_account_id) " +
                    "values (?::uuid, ?, 'shared', 'family', ?::uuid)",
            ).use {
                it.setString(1, groupId)
                it.setString(2, displayName)
                it.setString(3, accountId)
                it.executeUpdate()
            }
            connection.prepareStatement(
                "insert into members(id, group_id, role, display_name, account_id) " +
                    "values (?::uuid, ?::uuid, 'owner', ?, ?::uuid)",
            ).use {
                it.setString(1, memberId)
                it.setString(2, groupId)
                it.setString(3, displayName)
                it.setString(4, accountId)
                it.executeUpdate()
            }
            connection.prepareStatement(
                "insert into member_permissions(group_id, member_id, permission) values (?::uuid, ?::uuid, ?)",
            ).use { statement ->
                for (permission in Permissions.TEMPLATE_CREATOR.sorted()) {
                    statement.setString(1, groupId)
                    statement.setString(2, memberId)
                    statement.setString(3, permission)
                    statement.addBatch()
                }
                statement.executeBatch()
            }
            connection.prepareStatement(
                "insert into devices(id, group_id, member_id, platform, name) " +
                    "values (?::uuid, ?::uuid, ?::uuid, 'android', 'Pixel')",
            ).use {
                it.setString(1, deviceId)
                it.setString(2, groupId)
                it.setString(3, memberId)
                it.executeUpdate()
            }
        }
        return Space(groupId, memberId, deviceId, accountId, mint(groupId, deviceId), displayName)
    }

    /** Board, task, sync, file, trace and key rows a foreign group would hold. */
    private fun seedRows(space: Space): Target {
        val taskId = UUID.randomUUID().toString()
        val opId = UUID.randomUUID().toString()
        val traceId = UUID.randomUUID().toString().replace("-", "")
        val fileId = UUID.randomUUID().toString()
        db.tenant(space.groupId) { connection ->
            connection.prepareStatement("insert into board_heads(group_id, last_seq) values (?::uuid, 1)").use {
                it.setString(1, space.groupId)
                it.executeUpdate()
            }
            connection.prepareStatement(
                "insert into board_ops(group_id, seq, scope, op_id, from_device, member_id, key_epoch, " +
                    "body, body_hash, size) values (?::uuid, 1, 'shared', ?::uuid, ?::uuid, ?::uuid, 0, ?, ?, 32)",
            ).use {
                it.setString(1, space.groupId)
                it.setString(2, opId)
                it.setString(3, space.deviceId)
                it.setString(4, space.memberId)
                it.setBytes(5, randomBytes(32))
                it.setBytes(6, randomBytes(32))
                it.executeUpdate()
            }
            connection.prepareStatement(
                "insert into board_cursors(group_id, device_id, scope, last_seq) " +
                    "values (?::uuid, ?::uuid, 'shared', 1)",
            ).use {
                it.setString(1, space.groupId)
                it.setString(2, space.deviceId)
                it.executeUpdate()
            }
            connection.prepareStatement(
                "insert into scope_key_wraps(group_id, scope, key_epoch, device_id, wrapped_key) " +
                    "values (?::uuid, 'shared', 0, ?::uuid, ?)",
            ).use {
                it.setString(1, space.groupId)
                it.setString(2, space.deviceId)
                it.setBytes(3, randomBytes(60))
                it.executeUpdate()
            }
            connection.prepareStatement(
                "insert into personal_key_wraps(group_id, device_id, wrapped_key) values (?::uuid, ?::uuid, ?)",
            ).use {
                it.setString(1, space.groupId)
                it.setString(2, space.deviceId)
                it.setBytes(3, randomBytes(60))
                it.executeUpdate()
            }
            connection.prepareStatement(
                """
                insert into tasks(id, group_id, member_id, from_device, to_device, message_id,
                                  state, trace_id, body, deadline_at)
                values (?::uuid, ?::uuid, ?::uuid, ?::uuid, ?::uuid, gen_random_uuid(),
                        'queued', ?, ?, now() + interval '10 minutes')
                """.trimIndent(),
            ).use {
                it.setString(1, taskId)
                it.setString(2, space.groupId)
                it.setString(3, space.memberId)
                it.setString(4, space.deviceId)
                it.setString(5, space.deviceId)
                it.setString(6, traceId)
                it.setBytes(7, randomBytes(32))
                it.executeUpdate()
            }
            connection.prepareStatement(
                "insert into task_events(task_id, group_id, member_id, seq, kind, body, at) " +
                    "values (?::uuid, ?::uuid, ?::uuid, 1, 'create', ?, now())",
            ).use {
                it.setString(1, taskId)
                it.setString(2, space.groupId)
                it.setString(3, space.memberId)
                it.setBytes(4, randomBytes(16))
                it.executeUpdate()
            }
            connection.prepareStatement("insert into sync_heads(group_id, last_seq) values (?::uuid, 1)").use {
                it.setString(1, space.groupId)
                it.executeUpdate()
            }
            connection.prepareStatement(
                """
                insert into sync_ops(group_id, seq, op_id, kind, thread_id, from_device, member_id,
                                     body, body_hash, size, client_at)
                values (?::uuid, 1, ?, 'thread.upsert', ?, ?::uuid, ?::uuid, ?, ?, 16, 1)
                """.trimIndent(),
            ).use {
                it.setString(1, space.groupId)
                it.setString(2, "op-${UUID.randomUUID()}")
                it.setString(3, "t-${UUID.randomUUID()}")
                it.setString(4, space.deviceId)
                it.setString(5, space.memberId)
                it.setBytes(6, randomBytes(16))
                it.setBytes(7, randomBytes(32))
                it.executeUpdate()
            }
            connection.prepareStatement(
                "insert into file_blobs(id, group_id, member_id, size_bytes, ciphertext, expires_at) " +
                    "values (?::uuid, ?::uuid, ?::uuid, 16, ?, now() + interval '1 hour')",
            ).use {
                it.setString(1, fileId)
                it.setString(2, space.groupId)
                it.setString(3, space.memberId)
                it.setBytes(4, randomBytes(16))
                it.executeUpdate()
            }
            connection.prepareStatement(
                """
                insert into trace_spans(group_id, trace_id, span_id, operation, device_id,
                                        started_at, duration_ms, status)
                values (?::uuid, ?, ?, 'test', ?::uuid, now(), 1, 'ok')
                """.trimIndent(),
            ).use {
                it.setString(1, space.groupId)
                it.setString(2, traceId)
                it.setString(3, UUID.randomUUID().toString().replace("-", "").take(16))
                it.setString(4, space.deviceId)
                it.executeUpdate()
            }
        }
        return Target(space, taskId, opId, traceId, fileId)
    }

    private fun randomBytes(count: Int): ByteArray = ByteArray(count).also(random::nextBytes)

    private fun config(): ServerConfig {
        val registry = DeviceRegistry()
        val auth = PgAuth(db)
        val traces = PgTraceStore(db)
        return ServerConfig(
            version = "0.1.0",
            auth = auth,
            registry = registry,
            devices = PgDevices(db),
            membership = PgGroupMembership(db),
            groups = PgGroupStore(db),
            members = PgMemberStore(db, registry),
            invites = PgInviteStore(db),
            personalKeys = PgPersonalKeyStore(db),
            boardStore = PgBoardStore(db),
            syncStore = PgSyncStore(db),
            blobStore = PgBlobStore(db),
            tasks = PgTaskStore(db),
            traces = traces,
            traceQuery = traces,
            messageLimit = RateLimiter(1_000_000, 1_000),
        )
    }

    private val tenantTables = listOf(
        "access_tokens",
        "board_cursors",
        "board_heads",
        "board_ops",
        "devices",
        "file_blobs",
        "group_invites",
        "idempotency_keys",
        "member_permissions",
        "members",
        "pairing_sessions",
        "pending_pairings",
        "personal_key_wraps",
        "refresh_tokens",
        "scope_key_wraps",
        "sync_heads",
        "sync_ops",
        "task_events",
        "tasks",
        "trace_spans",
    )

    private fun snapshot(vararg groups: String): String =
        PostgresHarness.adminDatabase().read { connection ->
            buildString {
                for (table in tenantTables) {
                    appendLine("# $table")
                    appendRows(
                        connection,
                        "select row_to_json(t)::text from $table t where group_id in ($placeholders)",
                        groups,
                    )
                }
                appendLine("# groups")
                appendRows(connection, "select row_to_json(t)::text from groups t where id in ($placeholders)", groups)
            }
        }

    private val placeholders = "?::uuid, ?::uuid"

    private fun StringBuilder.appendRows(connection: Connection, sql: String, groups: Array<out String>) {
        connection.prepareStatement(sql).use { statement ->
            statement.setString(1, groups[0])
            statement.setString(2, groups[1])
            statement.executeQuery().use { rows ->
                while (rows.next()) appendLine(rows.getString(1))
            }
        }
    }

    private suspend fun online(
        http: io.ktor.client.HttpClient,
        space: Space,
    ): FakeDevice {
        val device = FakeDevice(space.deviceId, space.token)
        device.connect(http)
        device.send(
            Envelope(
                v = 1,
                id = UUID.randomUUID().toString(),
                type = "device.hello",
                ts = 1,
                from = space.deviceId,
            ),
        )
        device.expect("device.hello.ack")
        return device
    }

    @Test
    fun `a thousand cross-group attempts are refused and reach no row`() = testApplication {
        val alice = personal("Alice")
        val aliceShared = shared(requireNotNull(alice.accountId), "Alice team")
        val bob = personal("Bob")
        val bobShared = shared(requireNotNull(bob.accountId), "Bob team")
        val bobPersonalRows = seedRows(bob)
        val bobSharedRows = seedRows(bobShared)
        val targets = listOf(bobSharedRows, bobPersonalRows)
        val secrets = listOf(
            bob.groupId,
            bob.memberId,
            bob.deviceId,
            bobShared.groupId,
            bobShared.memberId,
            bobShared.deviceId,
            bobPersonalRows.taskId,
            bobPersonalRows.opId,
            bobSharedRows.taskId,
            bobSharedRows.opId,
            bobPersonalRows.traceId,
            bobSharedRows.traceId,
            bobPersonalRows.fileId,
            bobSharedRows.fileId,
        )
        val before = snapshot(bobShared.groupId, bob.groupId)

        application { module(config()) }
        val http = createClient { install(WebSockets) }
        val socket = online(http, alice)
        val attempts = CrossGroupAttempts(http, alice.token, socket, alice.deviceId).all
        val auth = "Bearer ${alice.token}"

        // One account, two groups: both of Alice's memberships are readable, so
        // the token alone is not what grants (or denies) the second space.
        val ownPersonal = http.get("/v1/groups/${alice.groupId}") { header("Authorization", auth) }
        val ownShared = http.get("/v1/groups/${aliceShared.groupId}") { header("Authorization", auth) }
        assertEquals(HttpStatusCode.OK, ownPersonal.status)
        assertEquals(HttpStatusCode.OK, ownShared.status)
        val list = http.get("/v1/groups") { header("Authorization", auth) }.bodyAsText()
        assertTrue(list.contains(alice.groupId) && list.contains(aliceShared.groupId))
        assertFalse(list.contains(bob.groupId) || list.contains(bobShared.groupId))

        var refused = 0
        repeat(1_000) { attempt ->
            // One full route/frame cycle per target, so every operation is tried
            // against both foreign spaces, not just the one its index lands on.
            val target = targets[(attempt / attempts.size) % targets.size].crossGroupTarget()
            val attemptSpec = attempts[attempt % attempts.size]
            val answer = attemptSpec.run(target)
            assertEquals(
                404,
                answer.status,
                "attempt $attempt (${attemptSpec.label}) reached ${target.label}: ${answer.body}",
            )
            assertEquals(
                "E_TENANT",
                answer.code,
                "attempt $attempt (${attemptSpec.label}) on ${target.label}: ${answer.body}",
            )
            secrets.forEach { secret ->
                assertFalse(answer.body.contains(secret), "attempt $attempt leaked $secret: ${answer.body}")
            }
            refused++
        }

        assertEquals(1_000, refused)
        assertEquals(before, snapshot(bobShared.groupId, bob.groupId), "a refused attempt changed a foreign row")
        println(
            "GroupIsolationTest: two-group control OK (personal + shared readable, targets absent); " +
                "$refused/$refused cross-group attempts refused with E_TENANT across " +
                "${attempts.size} routes/frames and ${targets.size} foreign spaces; 0 rows written",
        )
        socket.close()
    }
}
