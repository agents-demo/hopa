package com.hopa.backend.groups

import com.hopa.backend.ServerConfig
import com.hopa.backend.board.BoardScopes
import com.hopa.backend.board.client.BoardCipher
import com.hopa.backend.crypto.KeyWrap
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
import com.hopa.backend.pairing.X25519Keys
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
import java.sql.Timestamp
import java.time.Instant
import java.util.Base64
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger
import javax.crypto.AEADBadTagException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * ADR-0034 §8 privacy on the real stack: a member holding every permission in
 * group A still reaches neither another member's personal space nor another
 * shared group through any route or frame. Where a route hands back ciphertext,
 * the keys Alice holds cannot open it: the personal key is wrapped with real
 * X25519 + AES-GCM, the group B key is wrapped for group B's device, and both
 * board ops are sealed with AES-GCM under keys Alice never receives.
 *
 * The last check dumps the whole test database and looks for the plaintext
 * marker the sealed bodies were made from. It must not appear: only its
 * ciphertext may be stored.
 */
class PrivacyBoundaryTest {
    private val db = PostgresHarness.appDatabase()
    private val random = java.security.SecureRandom()
    private val phoneCounter = AtomicInteger(50_000_000)
    private val marker = "HOPA-PRIVACY-MARKER-${UUID.randomUUID()}"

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

    /**
     * A shared group whose owner is [owner]'s account, with no device of its own
     * (R51): the owner's device lives in the personal space and the shared
     * membership authorizes it. [owner]'s token and device are reused.
     */
    private fun shared(owner: Space, displayName: String): Space {
        val groupId = newGroup()
        val memberId = UUID.randomUUID().toString()
        db.tenant(groupId) { connection ->
            connection.prepareStatement(
                "insert into groups(id, name, kind, type, owner_account_id) " +
                    "values (?::uuid, ?, 'shared', 'family', ?::uuid)",
            ).use {
                it.setString(1, groupId)
                it.setString(2, displayName)
                it.setString(3, requireNotNull(owner.accountId))
                it.executeUpdate()
            }
            connection.prepareStatement(
                "insert into members(id, group_id, role, display_name, account_id) " +
                    "values (?::uuid, ?::uuid, 'owner', ?, ?::uuid)",
            ).use {
                it.setString(1, memberId)
                it.setString(2, groupId)
                it.setString(3, displayName)
                it.setString(4, requireNotNull(owner.accountId))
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
        }
        return Space(groupId, memberId, owner.deviceId, owner.accountId, owner.token, displayName)
    }

    /** Adds an account-owned member (its device is personal) and the permissions a test names. */
    private fun addMember(
        group: String,
        accountId: String,
        displayName: String,
        permissions: Set<String>,
    ): Pair<String, String> {
        val memberId = UUID.randomUUID().toString()
        db.tenant(group) { connection ->
            connection.prepareStatement(
                "insert into members(id, group_id, role, display_name, account_id) " +
                    "values (?::uuid, ?::uuid, 'member', ?, ?::uuid)",
            ).use {
                it.setString(1, memberId)
                it.setString(2, group)
                it.setString(3, displayName)
                it.setString(4, accountId)
                it.executeUpdate()
            }
            connection.prepareStatement(
                "insert into member_permissions(group_id, member_id, permission) values (?::uuid, ?::uuid, ?)",
            ).use { statement ->
                for (permission in permissions.sorted()) {
                    statement.setString(1, group)
                    statement.setString(2, memberId)
                    statement.setString(3, permission)
                    statement.addBatch()
                }
                statement.executeBatch()
            }
        }
        return memberId to ""
    }

    private fun grantApprover(group: String, holder: String, subject: String) {
        db.tenant(group) { connection ->
            connection.prepareStatement(
                "insert into member_permissions(group_id, member_id, permission, subject_member_id) " +
                    "values (?::uuid, ?::uuid, 'approve.for', ?::uuid)",
            ).use {
                it.setString(1, group)
                it.setString(2, holder)
                it.setString(3, subject)
                it.executeUpdate()
            }
        }
    }

    /** Board, task, sync, file, trace and key rows a foreign space would hold. */
    private fun seedRows(space: Space): Target {
        val taskId = UUID.randomUUID().toString()
        val opId = UUID.randomUUID().toString()
        val traceId = UUID.randomUUID().toString().replace("-", "")
        val fileId = UUID.randomUUID().toString()
        val syncOp = "op-${UUID.randomUUID()}"
        // Each payload is sealed from the same marker: the dump must carry only
        // ciphertext, for a task, a file and a sync op as well as the board op
        // (Important 10).
        val taskBody = BoardCipher.seal(
            KeyWrap.generateContentKey(),
            BoardCipher.Place(space.groupId, "task", taskId, 0),
            "$marker:task".toByteArray(),
        )
        val syncBody = BoardCipher.seal(
            KeyWrap.generateContentKey(),
            BoardCipher.Place(space.groupId, "sync", syncOp, 0),
            "$marker:sync".toByteArray(),
        )
        val fileBody = BoardCipher.seal(
            KeyWrap.generateContentKey(),
            BoardCipher.Place(space.groupId, "file", fileId, 0),
            "$marker:file".toByteArray(),
        )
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
                "insert into tasks(id, group_id, member_id, from_device, to_device, message_id, " +
                    "state, trace_id, body, deadline_at) values (?::uuid, ?::uuid, ?::uuid, ?::uuid, ?::uuid, " +
                    "gen_random_uuid(), 'queued', ?, ?, now() + interval '10 minutes')",
            ).use {
                it.setString(1, taskId)
                it.setString(2, space.groupId)
                it.setString(3, space.memberId)
                it.setString(4, space.deviceId)
                it.setString(5, space.deviceId)
                it.setString(6, traceId)
                it.setBytes(7, taskBody)
                it.executeUpdate()
            }
            connection.prepareStatement("insert into sync_heads(group_id, last_seq) values (?::uuid, 1)").use {
                it.setString(1, space.groupId)
                it.executeUpdate()
            }
            connection.prepareStatement(
                "insert into sync_ops(group_id, seq, op_id, kind, thread_id, from_device, member_id, " +
                    "body, body_hash, size, client_at) values (?::uuid, 1, ?, 'thread.upsert', ?, ?::uuid, " +
                    "?::uuid, ?, ?, 16, 1)",
            ).use {
                it.setString(1, space.groupId)
                it.setString(2, syncOp)
                it.setString(3, "t-${UUID.randomUUID()}")
                it.setString(4, space.deviceId)
                it.setString(5, space.memberId)
                it.setBytes(6, syncBody)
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
                it.setBytes(4, fileBody)
                it.executeUpdate()
            }
            connection.prepareStatement(
                "insert into trace_spans(group_id, trace_id, span_id, operation, device_id, " +
                    "started_at, duration_ms, status) values (?::uuid, ?, ?, 'test', ?::uuid, now(), 1, 'ok')",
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

    /** Writes the real wrap and public key a device would hold. */
    private fun storePersonalWrap(space: Space, publicKey: ByteArray, wrapped: ByteArray) {
        db.tenant(space.groupId) { connection ->
            connection.prepareStatement("update devices set public_key = ?, alg = 'x25519' where id = ?::uuid").use {
                it.setBytes(1, publicKey)
                it.setString(2, space.deviceId)
                it.executeUpdate()
            }
            connection.prepareStatement(
                "insert into personal_key_wraps(group_id, device_id, wrapped_key) values (?::uuid, ?::uuid, ?) " +
                    "on conflict (device_id) do update set group_id = excluded.group_id, " +
                    "wrapped_key = excluded.wrapped_key",
            ).use {
                it.setString(1, space.groupId)
                it.setString(2, space.deviceId)
                it.setBytes(3, wrapped)
                it.executeUpdate()
            }
        }
    }

    private fun config(): ServerConfig {
        val registry = DeviceRegistry()
        val traces = PgTraceStore(db)
        return ServerConfig(
            version = "0.1.0",
            auth = PgAuth(db),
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

    private suspend fun online(http: io.ktor.client.HttpClient, space: Space): FakeDevice {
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

    private fun base64(bytes: ByteArray): String = Base64.getEncoder().encodeToString(bytes)

    @Test
    fun `every route and frame refuses a fully permissioned member, and the dump is plaintext-free`() =
        testApplication {
        val alice = personal("Alice")
        val bob = personal("Bob")
        val carol = personal("Carol")

        val groupA = shared(alice, "A")
        val bobInA = addMember(groupA.groupId, requireNotNull(bob.accountId), "Bob", Permissions.FOUNDER)
        grantApprover(groupA.groupId, groupA.memberId, bobInA.first)
        val groupB = shared(carol, "B")

        val bobPersonalRows = seedRows(bob)
        val groupBRows = seedRows(groupB)

        // Real keys: Bob's personal key wrapped to Bob's device, group B's key
        // wrapped to Carol's device, and one board op sealed in each space.
        val alicePrivate = X25519Keys.generatePrivateKey()
        val alicePublic = X25519Keys.publicKeyBytes(alicePrivate)
        val bobPrivate = X25519Keys.generatePrivateKey()
        val bobPublic = X25519Keys.publicKeyBytes(bobPrivate)
        val carolPrivate = X25519Keys.generatePrivateKey()
        val carolPublic = X25519Keys.publicKeyBytes(carolPrivate)

        val personalKey = KeyWrap.generateContentKey()
        val personalWrap = KeyWrap.wrapForDevice(personalKey, bobPublic, bobPrivate)
        storePersonalWrap(bob, bobPublic, personalWrap)
        storePersonalWrap(
            alice,
            alicePublic,
            KeyWrap.wrapForDevice(KeyWrap.generateContentKey(), alicePublic, alicePrivate),
        )

        val groupBKey = KeyWrap.generateContentKey()
        val groupBWrap = KeyWrap.wrapForDevice(groupBKey, carolPublic, carolPrivate)
        db.tenant(groupB.groupId) { connection ->
            connection.prepareStatement("update devices set public_key = ?, alg = 'x25519' where id = ?::uuid").use {
                it.setBytes(1, carolPublic)
                it.setString(2, groupB.deviceId)
                it.executeUpdate()
            }
            connection.prepareStatement(
                "update scope_key_wraps set wrapped_key = ? where group_id = ?::uuid and device_id = ?::uuid " +
                    "and scope = 'shared' and key_epoch = 0",
            ).use {
                it.setBytes(1, groupBWrap)
                it.setString(2, groupB.groupId)
                it.setString(3, groupB.deviceId)
                it.executeUpdate()
            }
        }

        val aliceGroupKey = KeyWrap.generateContentKey()
        val groupBOp = BoardCipher.seal(
            groupBKey,
            BoardCipher.Place(groupB.groupId, BoardScopes.SHARED, groupBRows.opId, 0),
            "$marker:group-B".toByteArray(),
        )
        val personalOp = BoardCipher.seal(
            personalKey,
            BoardCipher.Place(bob.groupId, BoardScopes.SHARED, bobPersonalRows.opId, 0),
            "$marker:personal".toByteArray(),
        )
        db.tenant(groupB.groupId) { connection ->
            connection.prepareStatement("update board_ops set body = ?, size = ? where op_id = ?::uuid").use {
                it.setBytes(1, groupBOp)
                it.setInt(2, groupBOp.size)
                it.setString(3, groupBRows.opId)
                it.executeUpdate()
            }
        }
        db.tenant(bob.groupId) { connection ->
            connection.prepareStatement("update board_ops set body = ?, size = ? where op_id = ?::uuid").use {
                it.setBytes(1, personalOp)
                it.setInt(2, personalOp.size)
                it.setString(3, bobPersonalRows.opId)
                it.executeUpdate()
            }
        }

        // Crypto assertions on their own: Bob opens his key, Alice does not; Bob
        // opens group B's wrap, Alice does not; Alice's key opens neither op.
        assertArrayEquals(personalKey, KeyWrap.unwrapByDevice(personalWrap, bobPublic, bobPrivate))
        assertThrows(AEADBadTagException::class.java) {
            KeyWrap.unwrapByDevice(personalWrap, bobPublic, alicePrivate)
        }
        assertArrayEquals(groupBKey, KeyWrap.unwrapByDevice(groupBWrap, carolPublic, carolPrivate))
        assertThrows(AEADBadTagException::class.java) {
            KeyWrap.unwrapByDevice(groupBWrap, carolPublic, alicePrivate)
        }
        assertEquals(
            "$marker:group-B",
            String(
                BoardCipher.open(
                    groupBKey,
                    BoardCipher.Place(groupB.groupId, BoardScopes.SHARED, groupBRows.opId, 0),
                    groupBOp,
                ),
            ),
        )
        assertThrows(AEADBadTagException::class.java) {
            BoardCipher.open(
                aliceGroupKey,
                BoardCipher.Place(groupB.groupId, BoardScopes.SHARED, groupBRows.opId, 0),
                groupBOp,
            )
        }
        assertThrows(AEADBadTagException::class.java) {
            BoardCipher.open(
                aliceGroupKey,
                BoardCipher.Place(bob.groupId, BoardScopes.SHARED, bobPersonalRows.opId, 0),
                personalOp,
            )
        }

        application { module(config()) }
        val http = createClient { install(WebSockets) }
        val socket = online(http, alice)
        val attempts = CrossGroupAttempts(http, alice.token, socket, alice.deviceId).all
        val auth = "Bearer ${alice.token}"

        // Alice really is a full member of A: every permission and group A's
        // metadata and member list are readable. The boundary is elsewhere.
        val ownGroup = http.get("/v1/groups/${groupA.groupId}") { header("Authorization", auth) }
        assertEquals(HttpStatusCode.OK, ownGroup.status)
        val ownMembers = http.get("/v1/groups/${groupA.groupId}/members") { header("Authorization", auth) }
        assertEquals(HttpStatusCode.OK, ownMembers.status)
        val ownPermissions = Json.parseToJsonElement(ownGroup.bodyAsText())
            .jsonObject["permissions"]!!.jsonArray.map { it.jsonPrimitive.content }.toSet()
        assertEquals(
            Permissions.ALL,
            ownPermissions,
            "the fixture gives Alice every permission in A",
        )

        // The personal-key read returns Alice's own wrap and never Bob's.
        val ownWrap = http.get("/v1/personal-key-wraps") { header("Authorization", auth) }.bodyAsText()
        assertTrue(ownWrap.contains(alice.deviceId))
        assertFalse(ownWrap.contains(bob.deviceId))

        val targets = listOf(groupBRows, bobPersonalRows).map { it.crossGroupTarget() }
        var refused = 0
        for (target in targets) {
            for (attempt in attempts) {
                val answer = attempt.run(target)
                assertEquals(404, answer.status, "${attempt.label} reached ${target.label}: ${answer.body}")
                assertEquals("E_TENANT", answer.code, "${attempt.label} on ${target.label}: ${answer.body}")
                refused++
            }
        }
        assertTrue(refused >= attempts.size * 2)
        socket.close()

        // Everything is stored now; the dump must show ciphertext only. The
        // marker went through a board op, a task body, a file blob and a sync op.
        val dump = PostgresHarness.dumpDataOnly()
        assertTrue(dump.contains(groupBRows.opId), "the dump covers the sealed board rows")
        assertTrue(dump.contains(bobPersonalRows.opId), "the dump covers the personal board rows")
        assertTrue(dump.contains(groupBRows.taskId), "the dump covers the sealed task body")
        assertTrue(dump.contains(groupBRows.fileId), "the dump covers the sealed file blob")
        assertTrue(dump.contains(bobPersonalRows.taskId), "the dump covers the personal task body")
        assertTrue(dump.contains(bobPersonalRows.fileId), "the dump covers the personal file blob")
        val markerBytes = marker.toByteArray()
        val needles = listOf(
            marker,
            markerBytes.joinToString("") { "%02x".format(it) },
            base64(markerBytes).dropLast(4),
        )
        needles.forEach { needle ->
            assertFalse(dump.contains(needle, ignoreCase = true), "the dump holds the plaintext marker")
        }
        println(
            "PrivacyBoundaryTest: $refused route/frame attempts refused with E_TENANT; " +
                "personal and group-B ciphertext stayed sealed; pg_dump held no marker",
        )
    }
}
