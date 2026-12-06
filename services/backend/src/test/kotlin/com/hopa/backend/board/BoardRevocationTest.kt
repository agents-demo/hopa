package com.hopa.backend.board

import com.hopa.backend.ServerConfig
import com.hopa.backend.auth.DeviceIdentity
import com.hopa.backend.board.BoardFrames.online
import com.hopa.backend.board.BoardFrames.op
import com.hopa.backend.board.BoardGroups.MEMBER
import com.hopa.backend.board.BoardGroups.MANAGER
import com.hopa.backend.board.BoardGroups.HOLDER
import com.hopa.backend.gateway.DeviceRegistry
import com.hopa.backend.harness.MapAuth
import com.hopa.backend.harness.PostgresHarness
import com.hopa.backend.harness.bodyString
import com.hopa.backend.harness.newGroup
import com.hopa.backend.harness.seedAccount
import com.hopa.backend.members.GroupGrant
import com.hopa.backend.members.MemberGrant
import com.hopa.backend.members.MemberService
import com.hopa.backend.members.PermissionOutcome
import com.hopa.backend.members.Permissions
import com.hopa.backend.members.PgGroupMembership
import com.hopa.backend.module
import com.hopa.backend.store.PgBoardStore
import com.hopa.backend.store.PgDevices
import com.hopa.backend.store.PgMemberStore
import com.hopa.backend.board.BoardResult
import io.ktor.client.plugins.websocket.WebSockets
import io.ktor.client.request.delete
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.put
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.server.testing.testApplication
import java.util.UUID
import kotlinx.coroutines.channels.Channel
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Losing the private scope (B4.4, B5): a revoked device and a member who loses
 * `board.private` lose
 * their wraps in the same transaction as the change, their sockets close, and
 * no `private` op reaches them afterwards.
 */
class BoardRevocationTest {
    private val db = PostgresHarness.appDatabase()
    private val store = PgBoardStore(db)
    private val devices = PgDevices(db)
    private val members = PgMemberStore(db)

    /** Ana (who manages the group) and Ben, both holding the private key at epoch 1, and Dan without board.private. */
    private fun group(): List<DeviceIdentity> {
        val group = BoardGroups.seed(listOf(MANAGER, HOLDER, MEMBER))
        group.take(2).forEach { store.putWrap(it.groupId, BoardScopes.PRIVATE, 1, it.deviceId, ByteArray(60), it.deviceId) }
        return group
    }

    private fun config(group: List<DeviceIdentity>) = ServerConfig(
        version = "0.1.0",
        auth = MapAuth(group.associateBy { "tok-${it.deviceId}" }),
        devices = devices,
        boardStore = store,
        members = members,
        membership = PgGroupMembership(db),
    )

    private fun wrapRows(device: DeviceIdentity): Int = db.tenant(device.groupId) { connection ->
        connection.prepareStatement("select count(*) from scope_key_wraps where device_id = ?::uuid and scope = 'private'").use {
            it.setString(1, device.deviceId)
            it.executeQuery().use { rows ->
                rows.next()
                rows.getInt(1)
            }
        }
    }

    @Test
    fun `a revoked device loses its scope wraps with its device row and its socket`() = testApplication {
        val group = group()
        val (ana, ben) = group
        application { module(config(group)) }
        val http = createClient { install(WebSockets) }
        val anaSocket = online(http, ana.deviceId)
        val benSocket = online(http, ben.deviceId)

        val revoked = client.delete("/v1/devices/${ben.deviceId}") { header("Authorization", "Bearer tok-${ana.deviceId}") }

        assertEquals(HttpStatusCode.NoContent, revoked.status)
        benSocket.awaitClosed(5_000)
        assertEquals(0, wrapRows(ben))
        assertNull(store.heldEpoch(ben.groupId, ben.deviceId, BoardScopes.PRIVATE))
        assertEquals(1, store.heldEpoch(ana.groupId, ana.deviceId, BoardScopes.PRIVATE), "ana keeps the key")

        anaSocket.send(op(BoardScopes.PRIVATE))
        anaSocket.expect("board.op.ack")
        // The test token map still knows ben: the scope rule alone must refuse him.
        val pulled = client.get("/v1/board/ops?scope=private") { header("Authorization", "Bearer tok-${ben.deviceId}") }
        assertEquals(HttpStatusCode.Forbidden, pulled.status)
    }

    @Test
    fun `a member who loses board private loses the key on every device, and hears no private op`() = testApplication {
        val group = group()
        val (ana, ben) = group
        application { module(config(group)) }
        val http = createClient { install(WebSockets) }
        val anaSocket = online(http, ana.deviceId)
        val benSocket = online(http, ben.deviceId)

        val changed = client.put("/v1/groups/${ana.groupId}/members/${ben.memberId}/permissions") {
            header("Authorization", "Bearer tok-${ana.deviceId}")
            contentType(ContentType.Application.Json)
            setBody("""{"grants":[]}""")
        }

        assertEquals(HttpStatusCode.OK, changed.status)
        assertEquals(0, wrapRows(ben))
        benSocket.awaitClosed(5_000)

        // Not a revocation: the device reconnects at once, with group rights only.
        val benAgain = online(http, ben.deviceId)
        anaSocket.send(op(BoardScopes.PRIVATE))
        anaSocket.expect("board.op.ack")
        benAgain.expectNothing("board.changed", withinMs = 1_000)
        anaSocket.send(op(BoardScopes.SHARED))
        anaSocket.expect("board.op.ack")
        assertEquals("shared", benAgain.expect("board.changed").bodyString("scope"))

        val pulled = client.get("/v1/board/ops?scope=private") { header("Authorization", "Bearer tok-${ben.deviceId}") }
        assertEquals(HttpStatusCode.Forbidden, pulled.status)
        val outcome = store.writeWrap(ben.groupId, WrapRequest(BoardScopes.PRIVATE, ana.deviceId, ben.deviceId, 1, ByteArray(60)))
        assertEquals("E_SCOPE", (outcome as WrapOutcome.Refused).error.code, "no new wrap without board.private")
    }

    @Test
    fun `a personal-space member who loses board private loses the shared group's wrap and socket`() = testApplication {
        // Post-V12 shape (R51): each member's device lives in its personal space;
        // the shared group holds only the membership. The private wrap lives in
        // the shared group's scope.
        val admin = seedAccount(db, "Ana")
        val other = seedAccount(db, "Ben")
        val sharedGroup = newGroup()
        val anaMember = UUID.randomUUID().toString()
        val benMember = UUID.randomUUID().toString()
        db.tenant(sharedGroup) { connection ->
            connection.prepareStatement(
                "insert into groups(id, name, kind, type) values (?::uuid, 'Family', 'shared', 'family')",
            ).use {
                it.setString(1, sharedGroup)
                it.executeUpdate()
            }
            connection.prepareStatement(
                "insert into members(id, group_id, role, display_name, account_id) values " +
                    "(?::uuid, ?::uuid, 'owner', 'Ana', ?::uuid), " +
                    "(?::uuid, ?::uuid, 'member', 'Ben', ?::uuid)",
            ).use {
                it.setString(1, anaMember)
                it.setString(2, sharedGroup)
                it.setString(3, admin.accountId)
                it.setString(4, benMember)
                it.setString(5, sharedGroup)
                it.setString(6, other.accountId)
                it.executeUpdate()
            }
            connection.prepareStatement(
                "insert into member_permissions(group_id, member_id, permission) values " +
                    "(?::uuid, ?::uuid, 'group.manage'), (?::uuid, ?::uuid, 'board.private'), " +
                    "(?::uuid, ?::uuid, 'group.manage'), (?::uuid, ?::uuid, 'board.private')",
            ).use {
                it.setString(1, sharedGroup)
                it.setString(2, anaMember)
                it.setString(3, sharedGroup)
                it.setString(4, anaMember)
                it.setString(5, sharedGroup)
                it.setString(6, benMember)
                it.setString(7, sharedGroup)
                it.setString(8, benMember)
                it.executeUpdate()
            }
        }
        store.putWrap(sharedGroup, BoardScopes.PRIVATE, 1, admin.deviceId, ByteArray(60), admin.deviceId)
        val registry = DeviceRegistry()
        val session = DeviceRegistry.Session(
            DeviceIdentity(admin.deviceId, admin.groupId, admin.memberId, admin.accountId),
            Channel(Channel.UNLIMITED),
        )
        registry.join(session)
        val group = listOf(
            DeviceIdentity(admin.deviceId, admin.groupId, admin.memberId, admin.accountId),
            DeviceIdentity(other.deviceId, other.groupId, other.memberId, other.accountId),
        )
        application { module(config(group).copy(registry = registry)) }
        val service = MemberService(members, registry)

        val outcome = service.change(
            GroupGrant(sharedGroup, benMember, other.accountId),
            anaMember,
            listOf(MemberGrant(Permissions.BOARD_WRITE), MemberGrant(Permissions.GROUP_MANAGE)),
        )

        assertTrue(outcome is PermissionOutcome.Changed, outcome.toString())
        assertEquals(listOf(admin.deviceId), (outcome as PermissionOutcome.Changed).lostPrivate)
        assertEquals(
            0,
            wrapRows(DeviceIdentity(admin.deviceId, sharedGroup, anaMember, admin.accountId)),
            "the private wrap must be gone",
        )
        assertTrue(session.closed.isCompleted, "the lost private socket must close")

        val pulled = client.get("/v1/scope-keys/private?group=$sharedGroup") {
            header("Authorization", "Bearer tok-${admin.deviceId}")
        }
        assertEquals(HttpStatusCode.NotFound, pulled.status)
        assertEquals("E_SCOPE", Json.parseToJsonElement(pulled.bodyAsText()).jsonObject["code"]!!.jsonPrimitive.content)

        val identity = DeviceIdentity(admin.deviceId, sharedGroup, anaMember, admin.accountId)
        val append = BoardService(store).append(identity, UUID.randomUUID().toString(), BoardScopes.PRIVATE, 1, BoardFrames.ciphertext())
        assertEquals("E_SCOPE", (append as BoardResult.Failed).error.code)
    }

    @Test
    fun `a change that keeps or grants board private closes nothing`() {
        val group = group()
        val (ana, _, dan) = group
        val service = MemberService(members, DeviceRegistry())

        val kept = service.change(grant(ana), ana.memberId, Permissions.FOUNDER.map { MemberGrant(it) })
        val granted = service.change(grant(ana), dan.memberId, listOf(MemberGrant(Permissions.BOARD_PRIVATE)))
        val absent = service.change(grant(ana), "00000000-0000-0000-0000-000000000000", emptyList())

        assertEquals(emptyList<String>(), (kept as PermissionOutcome.Changed).lostPrivate)
        assertEquals(emptyList<String>(), (granted as PermissionOutcome.Changed).lostPrivate)
        assertEquals("E_TENANT", (absent as PermissionOutcome.Refused).error.code)
        assertEquals(1, wrapRows(ana))
        assertEquals(0, wrapRows(dan), "the permission alone hands out no key: a holder wraps it")
    }

    private fun grant(device: DeviceIdentity) = GroupGrant(device.groupId, device.memberId, device.accountId)
}
