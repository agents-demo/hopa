package com.hopa.backend.groups

import com.hopa.backend.ServerConfig
import com.hopa.backend.harness.PostgresHarness
import com.hopa.backend.harness.newGroup
import com.hopa.backend.members.Permissions
import com.hopa.backend.members.PgGroupMembership
import com.hopa.backend.module
import com.hopa.backend.pairing.PgAuth
import com.hopa.backend.pairing.Tokens
import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpStatusCode
import io.ktor.server.testing.testApplication
import java.sql.Timestamp
import java.time.Instant
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/** `GET /v1/groups` and `GET /v1/groups/{id}` on Postgres (week 4). */
class GroupHttpTest {
    private val db = PostgresHarness.appDatabase()

    private fun config() = ServerConfig(
        version = "0.1.0",
        auth = PgAuth(db),
        membership = PgGroupMembership(db),
        groups = PgGroupStore(db),
    )

    private data class Member(
        val groupId: String,
        val memberId: String,
        val accountId: String? = null,
    )

    private data class Device(
        val member: Member,
        val deviceId: String,
        val token: String,
    ) {
        val identity get() = com.hopa.backend.auth.DeviceIdentity(
            deviceId,
            member.groupId,
            member.memberId,
            member.accountId,
        )
    }

    private fun account(): String {
        val id = UUID.randomUUID().toString()
        db.read { connection ->
            connection.prepareStatement(
                "insert into accounts(id, phone, password_hash) values (?::uuid, ?, 'hash')",
            ).use {
                it.setString(1, id)
                it.setString(2, "+9725" + phoneCounter.incrementAndGet())
                it.executeUpdate()
            }
        }
        return id
    }

    private fun group(
        accountId: String?,
        name: String,
        permissions: Set<String> = emptySet(),
    ): Member {
        val groupId = newGroup()
        val memberId = UUID.randomUUID().toString()
        db.tenant(groupId) { connection ->
            connection.prepareStatement(
                "insert into groups(id, name, kind, type) values (?::uuid, ?, 'shared', 'family')",
            ).use {
                it.setString(1, groupId)
                it.setString(2, name)
                it.executeUpdate()
            }
            connection.prepareStatement(
                "insert into members(id, group_id, role, display_name, account_id) " +
                    "values (?::uuid, ?::uuid, 'owner', ?, ?::uuid)",
            ).use {
                it.setString(1, memberId)
                it.setString(2, groupId)
                it.setString(3, name)
                it.setString(4, accountId)
                it.executeUpdate()
            }
            connection.prepareStatement(
                "insert into member_permissions(group_id, member_id, permission) values (?::uuid, ?::uuid, ?)",
            ).use {
                for (permission in permissions.sorted()) {
                    it.setString(1, groupId)
                    it.setString(2, memberId)
                    it.setString(3, permission)
                    it.executeUpdate()
                }
            }
        }
        return Member(groupId, memberId, accountId)
    }

    private fun addMember(accountId: String?, groupId: String, name: String, permissions: Set<String>): Member {
        val memberId = UUID.randomUUID().toString()
        db.tenant(groupId) { connection ->
            connection.prepareStatement(
                "insert into members(id, group_id, role, display_name, account_id) " +
                    "values (?::uuid, ?::uuid, 'member', ?, ?::uuid)",
            ).use {
                it.setString(1, memberId)
                it.setString(2, groupId)
                it.setString(3, name)
                it.setString(4, accountId)
                it.executeUpdate()
            }
            connection.prepareStatement(
                "insert into member_permissions(group_id, member_id, permission) values (?::uuid, ?::uuid, ?)",
            ).use {
                for (permission in permissions.sorted()) {
                    it.setString(1, groupId)
                    it.setString(2, memberId)
                    it.setString(3, permission)
                    it.executeUpdate()
                }
            }
        }
        return Member(groupId, memberId, accountId)
    }

    private fun device(member: Member): Device {
        if (member.accountId != null) return personalDevice(member.accountId)
        val deviceId = UUID.randomUUID().toString()
        val token = Tokens.mint()
        db.tenant(member.groupId) { connection ->
            connection.prepareStatement(
                "insert into devices(id, group_id, member_id, platform, name) " +
                    "values (?::uuid, ?::uuid, ?::uuid, 'android', 'Pixel')",
            ).use {
                it.setString(1, deviceId)
                it.setString(2, member.groupId)
                it.setString(3, member.memberId)
                it.executeUpdate()
            }
            insertToken(connection, deviceId, member.groupId, token)
        }
        return Device(member, deviceId, token)
    }

    /** The account's post-V12 personal space and its first device. */
    private fun personalDevice(accountId: String): Device {
        val groupId = newGroup()
        val memberId = UUID.randomUUID().toString()
        val deviceId = UUID.randomUUID().toString()
        val token = Tokens.mint()
        db.tenant(groupId) { connection ->
            connection.prepareStatement(
                "insert into groups(id, name, kind, type, owner_account_id) " +
                    "values (?::uuid, 'Me', 'personal', null, ?::uuid)",
            ).use {
                it.setString(1, groupId)
                it.setString(2, accountId)
                it.executeUpdate()
            }
            connection.prepareStatement(
                "insert into members(id, group_id, role, display_name, account_id, kind) " +
                    "values (?::uuid, ?::uuid, 'owner', 'Me', ?::uuid, 'person')",
            ).use {
                it.setString(1, memberId)
                it.setString(2, groupId)
                it.setString(3, accountId)
                it.executeUpdate()
            }
            connection.prepareStatement(
                "insert into member_permissions(group_id, member_id, permission) values (?::uuid, ?::uuid, ?)",
            ).use { statement ->
                for (permission in listOf("board.private", "group.manage")) {
                    statement.setString(1, groupId)
                    statement.setString(2, memberId)
                    statement.setString(3, permission)
                    statement.executeUpdate()
                }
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
            insertToken(connection, deviceId, groupId, token)
        }
        return Device(Member(groupId, memberId, accountId), deviceId, token)
    }

    private fun insertToken(connection: java.sql.Connection, deviceId: String, groupId: String, token: String) {
        connection.prepareStatement(
            "insert into access_tokens(id, device_id, group_id, token_hash, expires_at) " +
                "values (gen_random_uuid(), ?::uuid, ?::uuid, ?, ?)",
        ).use {
            it.setString(1, deviceId)
            it.setString(2, groupId)
            it.setBytes(3, Tokens.hash(token))
            it.setTimestamp(4, Timestamp.from(Instant.now().plusSeconds(900)))
            it.executeUpdate()
        }
    }

    private suspend fun HttpClient.groups(caller: Device): HttpResponse =
        get("/v1/groups") { header("Authorization", "Bearer ${caller.token}") }

    private suspend fun HttpClient.group(caller: Device, groupId: String): HttpResponse =
        get("/v1/groups/$groupId") { header("Authorization", "Bearer ${caller.token}") }

    private suspend fun HttpResponse.json(): JsonObject = Json.parseToJsonElement(bodyAsText()).jsonObject

    private suspend fun HttpResponse.code(): String = json()["code"]!!.jsonPrimitive.content

    @Test
    fun `the list is the caller's groups with member counts and its own permissions`() = testApplication {
        val alice = account()
        val home = group(alice, "Home", Permissions.FOUNDER)
        val team = group(alice, "Team", setOf(Permissions.BOARD_PRIVATE))
        addMember(null, team.groupId, "Cara", emptySet())
        val ana = device(home)
        val foreign = group(account(), "Other", Permissions.FOUNDER)
        device(foreign)
        application { module(config()) }


        val response = client.groups(ana)

        assertEquals(HttpStatusCode.OK, response.status)
        val groups = response.json()["groups"]!!.jsonArray.map { it.jsonObject }
        assertEquals(listOf("Home", "Me", "Team"), groups.map { it["name"]!!.jsonPrimitive.content })
        assertEquals(
            setOf(home.groupId, ana.member.groupId, team.groupId),
            groups.map { it["id"]!!.jsonPrimitive.content }.toSet(),
        )
        val byId = groups.associateBy { it["id"]!!.jsonPrimitive.content }
        assertEquals(
            listOf("board.private", "group.manage"),
            byId.getValue(home.groupId)["permissions"]!!.jsonArray.map { it.jsonPrimitive.content },
        )
        assertEquals(
            listOf("board.private", "group.manage"),
            byId.getValue(ana.member.groupId)["permissions"]!!.jsonArray.map { it.jsonPrimitive.content },
        )
        assertEquals(
            listOf("board.private"),
            byId.getValue(team.groupId)["permissions"]!!.jsonArray.map { it.jsonPrimitive.content },
        )
        assertEquals(1, byId.getValue(home.groupId)["memberCount"]!!.jsonPrimitive.int)
        assertEquals(1, byId.getValue(ana.member.groupId)["memberCount"]!!.jsonPrimitive.int)
        assertEquals(2, byId.getValue(team.groupId)["memberCount"]!!.jsonPrimitive.int)
    }

    @Test
    fun `one group is read when the account is a member and refused otherwise`() = testApplication {
        val alice = account()
        val home = group(alice, "Home", Permissions.FOUNDER)
        val team = group(alice, "Team", setOf(Permissions.BOARD_PRIVATE))
        val ana = device(home)
        val foreign = group(account(), "Foreign", Permissions.FOUNDER)
        application { module(config()) }

        val second = client.group(ana, team.groupId)
        val notMine = client.group(ana, foreign.groupId)

        assertEquals(HttpStatusCode.OK, second.status)
        val body = second.json()
        assertEquals(team.groupId, body["id"]!!.jsonPrimitive.content)
        assertEquals("Team", body["name"]!!.jsonPrimitive.content)
        assertEquals("shared", body["kind"]!!.jsonPrimitive.content)
        assertEquals("family", body["type"]!!.jsonPrimitive.content)
        assertEquals(listOf("board.private"), body["permissions"]!!.jsonArray.map { it.jsonPrimitive.content })
        assertEquals(HttpStatusCode.NotFound, notMine.status)
        assertEquals("E_TENANT", notMine.code())
    }

    @Test
    fun `a malformed group id is E_SCHEMA`() = testApplication {
        val home = group(account(), "Home", Permissions.FOUNDER)
        val ana = device(home)
        application { module(config()) }

        val response = client.group(ana, "not-a-uuid")

        assertEquals(HttpStatusCode.BadRequest, response.status)
        assertEquals("E_SCHEMA", response.code())
    }

    @Test
    fun `a device whose member has no account lists only its own group`() = testApplication {
        val home = group(accountId = null, name = "Pair")
        val ana = device(home)
        val other = group(account(), "Other", Permissions.FOUNDER)
        application { module(config()) }

        val list = client.groups(ana)
        val own = client.group(ana, home.groupId)
        val foreign = client.group(ana, other.groupId)

        assertEquals(HttpStatusCode.OK, list.status)
        assertEquals(1, list.json()["groups"]!!.jsonArray.size)
        assertEquals(home.groupId, list.json()["groups"]!!.jsonArray.single().jsonObject["id"]!!.jsonPrimitive.content)
        assertEquals(HttpStatusCode.OK, own.status)
        assertEquals(HttpStatusCode.NotFound, foreign.status)
        assertEquals("E_TENANT", foreign.code())
    }

    private companion object {
        val phoneCounter = AtomicInteger(20_000_000)
    }
}
