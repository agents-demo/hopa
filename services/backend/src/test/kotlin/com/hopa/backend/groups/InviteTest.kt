package com.hopa.backend.groups

import com.hopa.backend.ServerConfig
import com.hopa.backend.auth.DeviceIdentity
import com.hopa.backend.board.BoardGroups
import com.hopa.backend.board.BoardGroups.MANAGER
import com.hopa.backend.board.BoardGroups.MEMBER
import com.hopa.backend.gateway.DeviceRegistry
import com.hopa.backend.harness.MapAuth
import com.hopa.backend.harness.PostgresHarness
import com.hopa.backend.harness.seedAccount
import com.hopa.backend.members.PgGroupMembership
import com.hopa.backend.members.Permissions
import com.hopa.backend.module
import com.hopa.backend.pairing.Tokens
import com.hopa.backend.store.PgBoardStore
import com.hopa.backend.store.PgDevices
import com.hopa.backend.store.PgMemberStore
import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.server.testing.testApplication
import java.time.Instant
import java.util.UUID
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Invites on Postgres (V12.6): creation returns the secret once, the listing
 * never does, acceptance applies the invite kind's template, reuse and expiry
 * are refused, only `member.invite` holders create or list, and the newcomer
 * stays `pendingKey` until a shared wrap for their device lands.
 */
class InviteTest {
    private val db = PostgresHarness.appDatabase()

    private fun config(identities: List<DeviceIdentity>) = ServerConfig(
        version = "0.1.0",
        auth = MapAuth(identities.associateBy { "tok-${it.deviceId}" }),
        devices = PgDevices(db),
        boardStore = PgBoardStore(db),
        members = PgMemberStore(db),
        membership = PgGroupMembership(db),
        groups = PgGroupStore(db),
        invites = PgInviteStore(db),
        registry = DeviceRegistry(),
    )

    private suspend fun HttpClient.createInvite(
        caller: DeviceIdentity,
        kind: String = "member",
        groupId: String = caller.groupId,
    ): HttpResponse =
        post("/v1/groups/$groupId/invites") {
            header("Authorization", "Bearer tok-${caller.deviceId}")
            contentType(ContentType.Application.Json)
            setBody("""{"kind":"$kind"}""")
        }

    private suspend fun HttpClient.listInvites(
        caller: DeviceIdentity,
        groupId: String = caller.groupId,
    ): HttpResponse =
        get("/v1/groups/$groupId/invites") {
            header("Authorization", "Bearer tok-${caller.deviceId}")
        }

    private suspend fun HttpClient.accept(
        caller: DeviceIdentity,
        secret: String,
        body: String = "{}",
    ): HttpResponse =
        post("/v1/invites/$secret/accept") {
            header("Authorization", "Bearer tok-${caller.deviceId}")
            contentType(ContentType.Application.Json)
            setBody(body)
        }

    private suspend fun HttpResponse.json(): JsonObject = Json.parseToJsonElement(bodyAsText()).jsonObject

    private suspend fun HttpResponse.code(): String = json()["code"]!!.jsonPrimitive.content

    private fun JsonObject.string(name: String): String? = this[name]?.jsonPrimitive?.content

    private fun JsonObject.boolean(name: String): Boolean? = this[name]?.jsonPrimitive?.boolean

    private fun JsonObject.grants(): List<String> =
        this["grants"]!!.jsonArray.map { it.jsonObject["permission"]!!.jsonPrimitive.content }

    private fun member(rows: JsonObject, id: String): JsonObject =
        rows["members"]!!.jsonArray.map { it.jsonObject }.single { it["id"]!!.jsonPrimitive.content == id }

    @Test
    fun `an invite round-trips, the secret is returned once and the listing stays state-only`() = testApplication {
        val (manager) = BoardGroups.seed(listOf(MANAGER))
        val account = seedAccount(db, "Dana")
        val newcomer = DeviceIdentity(account.deviceId, account.groupId, account.memberId, account.accountId)
        application { module(config(listOf(manager, newcomer))) }

        val created = client.createInvite(manager)
        assertEquals(HttpStatusCode.Created, created.status, created.bodyAsText())
        val invite = created.json()
        val secret = invite.string("secret")!!
        assertEquals("member", invite.string("kind"))
        assertEquals(manager.memberId, invite.string("createdBy"))
        assertNotNull(Instant.parse(invite.string("expiresAt")), "expiresAt is an instant")

        val stored = db.tenant(manager.groupId) { connection ->
            connection.prepareStatement("select secret_hash from group_invites where id = ?::uuid").use {
                it.setString(1, invite.string("id"))
                it.executeQuery().use { rows -> rows.next(); rows.getBytes(1) }
            }
        }
        assertArrayEquals(Tokens.hash(secret), stored, "only the hash is stored")
        assertFalse(PostgresHarness.dumpDataOnly().contains(secret), "the secret never reaches the database")

        val listed = client.listInvites(manager)
        assertEquals(HttpStatusCode.OK, listed.status)
        val body = listed.bodyAsText()
        assertFalse(body.contains(secret), "the listing never carries the secret")
        assertFalse(body.contains("secretHash"), "the listing never carries the hash")
        val row = listed.json()["invites"]!!.jsonArray.single().jsonObject
        assertEquals("member", row.string("kind"))
        assertEquals(manager.memberId, row.string("createdBy"))
        assertNull(row.string("acceptedBy"))
        assertNull(row.string("acceptedAt"))

        val accepted = client.accept(newcomer, secret)
        assertEquals(HttpStatusCode.OK, accepted.status, accepted.bodyAsText())
        val result = accepted.json()
        assertEquals(manager.groupId, result["group"]!!.jsonObject.string("id"))
        assertTrue(result["pendingKey"]!!.jsonPrimitive.boolean, "the newcomer has no group-key wrap yet")
        val acceptedMember = result["member"]!!.jsonObject
        assertEquals("Dana", acceptedMember.string("displayName"), "defaults to the personal name, never the phone")
        assertEquals(true, acceptedMember.boolean("hasAccount"))
        assertEquals(
            setOf("board.write", "presence.see", "task.ask"),
            acceptedMember.grants().toSet(),
            "the member invite kind's template grants",
        )

        val after = client.listInvites(manager).json()["invites"]!!.jsonArray.single().jsonObject
        assertEquals(account.accountId, after.string("acceptedBy"))
        assertNotNull(after.string("acceptedAt"))
        assertFalse(client.listInvites(manager).bodyAsText().contains(secret))

        val beforeWrap = member(client.get("/v1/groups/${manager.groupId}/members") {
            header("Authorization", "Bearer tok-${manager.deviceId}")
        }.json(), acceptedMember.string("id")!!)
        assertTrue(beforeWrap["pendingKey"]!!.jsonPrimitive.boolean)

        BoardGroups.seedSharedWrap(db, manager.groupId, account.deviceId)
        val afterWrap = member(client.get("/v1/groups/${manager.groupId}/members") {
            header("Authorization", "Bearer tok-${manager.deviceId}")
        }.json(), acceptedMember.string("id")!!)
        assertFalse(afterWrap["pendingKey"]!!.jsonPrimitive.boolean, "a wrap for the newcomer clears pendingKey")
    }

    @Test
    fun `reuse, expiry and an unknown secret are refused`() = testApplication {
        val (manager) = BoardGroups.seed(listOf(MANAGER))
        val first = seedAccount(db, "Dana")
        val second = seedAccount(db, "Eli")
        val firstIdentity = DeviceIdentity(first.deviceId, first.groupId, first.memberId, first.accountId)
        val secondIdentity = DeviceIdentity(second.deviceId, second.groupId, second.memberId, second.accountId)
        application { module(config(listOf(manager, firstIdentity, secondIdentity))) }

        val secret = client.createInvite(manager).json().string("secret")!!
        assertEquals(HttpStatusCode.OK, client.accept(firstIdentity, secret).status)

        val reused = client.accept(secondIdentity, secret)
        assertEquals(HttpStatusCode.Conflict, reused.status)
        assertEquals("E_CONFLICT", reused.code())

        val expiredSecret = client.createInvite(manager).json().string("secret")!!
        val expiredId = client.listInvites(manager).json()["invites"]!!.jsonArray
            .map { it.jsonObject }
            .single { it.string("acceptedBy") == null }["id"]!!.jsonPrimitive.content
        db.tenant(manager.groupId) { connection ->
            connection.prepareStatement("update group_invites set expires_at = now() - interval '1 hour' where id = ?::uuid").use {
                it.setString(1, expiredId)
                it.executeUpdate()
            }
        }
        val expired = client.accept(secondIdentity, expiredSecret)
        assertEquals(HttpStatusCode.Conflict, expired.status)
        assertEquals("E_CONFLICT", expired.code())

        val unknown = client.accept(secondIdentity, Tokens.mint())
        assertEquals(HttpStatusCode.NotFound, unknown.status)
        assertEquals("E_TENANT", unknown.code())
    }

    @Test
    fun `creating and listing need member invite and accepting needs an account`() = testApplication {
        val (manager, plain) = BoardGroups.seed(listOf(MANAGER, MEMBER))
        application { module(config(listOf(manager, plain))) }

        val created = client.createInvite(plain)
        val listed = client.listInvites(plain)
        assertEquals(HttpStatusCode.Forbidden, created.status)
        assertEquals("E_SCOPE", created.code())
        assertEquals(HttpStatusCode.Forbidden, listed.status)
        assertEquals("E_SCOPE", listed.code())

        val secret = client.createInvite(manager).json().string("secret")!!
        val anonymousMember = client.accept(manager, secret)
        assertEquals(HttpStatusCode.NotFound, anonymousMember.status)
        assertEquals("E_TENANT", anonymousMember.code())
    }

    @Test
    fun `a duplicate membership is refused without consuming the invite`() = testApplication {
        val (manager) = BoardGroups.seed(listOf(MANAGER))
        val account = seedAccount(db, "Dana")
        val newcomer = DeviceIdentity(account.deviceId, account.groupId, account.memberId, account.accountId)
        application { module(config(listOf(manager, newcomer))) }

        assertEquals(HttpStatusCode.OK, client.accept(newcomer, client.createInvite(manager).json().string("secret")!!).status)

        val second = client.createInvite(manager).json().string("secret")!!
        val duplicate = client.accept(newcomer, second)
        assertEquals(HttpStatusCode.Conflict, duplicate.status)
        assertEquals("E_CONFLICT", duplicate.code())

        val unused = client.listInvites(manager).json()["invites"]!!.jsonArray
            .map { it.jsonObject }
            .single { it.string("acceptedBy") == null }
        assertNull(unused.string("acceptedAt"), "a refused duplicate leaves the invite usable")
        assertNull(unused.string("acceptedBy"))
    }

    @Test
    fun `an inviter cannot hand out a permission they do not hold`() = testApplication {
        val canInviteMembers = setOf(
            Permissions.MEMBER_INVITE,
            Permissions.BOARD_WRITE,
            Permissions.PRESENCE_SEE,
            Permissions.TASK_ASK,
        )
        val inviteOnly = setOf(Permissions.MEMBER_INVITE)
        val (manager, limited, pure) = BoardGroups.seed(listOf(MANAGER, canInviteMembers, inviteOnly))
        application { module(config(listOf(manager, limited, pure))) }

        val parent = client.createInvite(limited, kind = "parent")
        val member = client.createInvite(limited, kind = "member")
        val pureMember = client.createInvite(pure, kind = "member")

        assertEquals(HttpStatusCode.Forbidden, parent.status)
        assertEquals("E_SCOPE", parent.code())
        assertEquals(HttpStatusCode.Created, member.status, member.bodyAsText())
        assertEquals(HttpStatusCode.Forbidden, pureMember.status)
        assertEquals("E_SCOPE", pureMember.code())
    }

    @Test
    fun `an unknown kind is E_SCHEMA and a foreign group is E_TENANT`() = testApplication {
        val (manager) = BoardGroups.seed(listOf(MANAGER))
        val other = BoardGroups.seed(listOf(MANAGER))
        application { module(config(listOf(manager, other.single()))) }

        val unknownKind = client.createInvite(manager, kind = "grandparent")
        val foreign = client.listInvites(manager, other.single().groupId)
        val missing = client.listInvites(manager, UUID.randomUUID().toString())

        assertEquals(HttpStatusCode.BadRequest, unknownKind.status)
        assertEquals("E_SCHEMA", unknownKind.code())
        assertEquals(HttpStatusCode.NotFound, foreign.status)
        assertEquals("E_TENANT", foreign.code())
        assertEquals(HttpStatusCode.NotFound, missing.status)
        assertEquals("E_TENANT", missing.code())
    }

    @Test
    fun `an explicit display name overrides the personal one`() = testApplication {
        val (manager) = BoardGroups.seed(listOf(MANAGER))
        val account = seedAccount(db, "Dana")
        val newcomer = DeviceIdentity(account.deviceId, account.groupId, account.memberId, account.accountId)
        application { module(config(listOf(manager, newcomer))) }

        val secret = client.createInvite(manager).json().string("secret")!!
        val accepted = client.accept(newcomer, secret, """{"displayName":"Dana at work"}""")
        assertEquals(HttpStatusCode.OK, accepted.status, accepted.bodyAsText())
        assertEquals("Dana at work", accepted.json()["member"]!!.jsonObject.string("displayName"))
    }

    @Test
    fun `a blank explicit display name is E_SCHEMA`() = testApplication {
        val (manager) = BoardGroups.seed(listOf(MANAGER))
        val account = seedAccount(db, "Dana")
        val newcomer = DeviceIdentity(account.deviceId, account.groupId, account.memberId, account.accountId)
        application { module(config(listOf(manager, newcomer))) }

        val secret = client.createInvite(manager).json().string("secret")!!
        val refused = client.accept(newcomer, secret, """{"displayName":"  "}""")

        assertEquals(HttpStatusCode.BadRequest, refused.status)
        assertEquals("E_SCHEMA", refused.code())
    }
}
