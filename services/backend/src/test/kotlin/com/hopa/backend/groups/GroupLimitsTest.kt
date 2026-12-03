package com.hopa.backend.groups

import com.hopa.backend.ServerConfig
import com.hopa.backend.auth.DeviceIdentity
import com.hopa.backend.board.BoardGroups
import com.hopa.backend.gateway.DeviceRegistry
import com.hopa.backend.harness.MapAuth
import com.hopa.backend.harness.PostgresHarness
import com.hopa.backend.harness.newDevice
import com.hopa.backend.harness.newGroup
import com.hopa.backend.harness.seedAccount
import com.hopa.backend.harness.seedGroup
import com.hopa.backend.harness.seedMember
import com.hopa.backend.members.PgGroupMembership
import com.hopa.backend.module
import com.hopa.backend.store.PgBoardStore
import com.hopa.backend.store.PgDevices
import com.hopa.backend.store.PgMemberStore
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.server.testing.testApplication
import java.sql.SQLException
import java.util.Base64
import java.util.UUID
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

/**
 * The V12.6 limits: 50 live members per shared group, 20 shared groups per
 * account, and one agent per group. A trigger refusal is a stable `E_CONFLICT`,
 * never a 500.
 */
class GroupLimitsTest {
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

    private suspend fun HttpResponse.code(): String =
        Json.parseToJsonElement(bodyAsText()).jsonObject["code"]!!.jsonPrimitive.content

    @Test
    fun `fifty members are allowed and the fifty-first is refused`() {
        val members = BoardGroups.seed(List(50) { BoardGroups.READER })
        val group = members.first().groupId

        val refused = assertThrows<SQLException> {
            seedMember(db, group, UUID.randomUUID().toString(), newDevice())
        }
        assertEquals("P0001", refused.sqlState)

        val live = db.tenant(group) { connection ->
            connection.createStatement().use { statement ->
                statement.executeQuery("select count(*) from members where removed_at is null").use { rows ->
                    rows.next()
                    rows.getInt(1)
                }
            }
        }
        assertEquals(50, live)
    }

    @Test
    fun `twenty shared groups are allowed and the twenty-first is E_CONFLICT`() = testApplication {
        val account = seedAccount(db, "Dana")
        val identity = DeviceIdentity(account.deviceId, account.groupId, account.memberId, account.accountId)
        application { module(config(listOf(identity))) }

        val wrappedKey = Base64.getEncoder().encodeToString(ByteArray(60) { 5 })
        repeat(20) { index ->
            val created = client.post("/v1/groups") {
                header("Authorization", "Bearer tok-${identity.deviceId}")
                contentType(ContentType.Application.Json)
                setBody("""{"name":"Group $index","type":"family","wrappedKey":"$wrappedKey"}""")
            }
            assertEquals(HttpStatusCode.Created, created.status, created.bodyAsText())
        }

        val refused = client.post("/v1/groups") {
            header("Authorization", "Bearer tok-${identity.deviceId}")
            contentType(ContentType.Application.Json)
            setBody("""{"name":"Group 21","type":"family","wrappedKey":"$wrappedKey"}""")
        }
        assertEquals(HttpStatusCode.Conflict, refused.status, refused.bodyAsText())
        assertEquals("E_CONFLICT", refused.code())

        val memberships = db.account(account.accountId) { connection ->
            connection.prepareStatement(
                "select count(distinct group_id) from members where account_id = ?::uuid and removed_at is null",
            ).use {
                it.setString(1, account.accountId)
                it.executeQuery().use { rows -> rows.next(); rows.getInt(1) }
            }
        }
        assertEquals(21, memberships, "the personal space plus twenty shared groups")
    }

    @Test
    fun `an account without a personal row is still capped at twenty shared groups`() = testApplication {
        val accountId = UUID.randomUUID().toString()
        db.read { connection ->
            connection.prepareStatement(
                "insert into accounts(id, phone, password_hash, verified_at) values (?::uuid, ?, 'hash', now())",
            ).use {
                it.setString(1, accountId)
                it.setString(2, "+972" + accountId.replace("-", "").take(9))
                it.executeUpdate()
            }
        }

        var identity: DeviceIdentity? = null
        repeat(19) {
            val group = newGroup()
            val member = UUID.randomUUID().toString()
            val device = newDevice()
            seedGroup(db, group, device, member)
            db.tenant(group) { connection ->
                connection.prepareStatement("update members set account_id = ?::uuid where id = ?::uuid").use {
                    it.setString(1, accountId)
                    it.setString(2, member)
                    it.executeUpdate()
                }
            }
            identity = DeviceIdentity(device, group, member, accountId)
        }
        val caller = identity!!

        application { module(config(listOf(caller))) }

        val wrappedKey = Base64.getEncoder().encodeToString(ByteArray(60) { 6 })
        val twentieth = client.post("/v1/groups") {
            header("Authorization", "Bearer tok-${caller.deviceId}")
            contentType(ContentType.Application.Json)
            setBody("""{"name":"Shared 20","type":"family","wrappedKey":"$wrappedKey"}""")
        }
        assertEquals(HttpStatusCode.Created, twentieth.status, twentieth.bodyAsText())

        val refused = client.post("/v1/groups") {
            header("Authorization", "Bearer tok-${caller.deviceId}")
            contentType(ContentType.Application.Json)
            setBody("""{"name":"Shared 21","type":"family","wrappedKey":"$wrappedKey"}""")
        }
        assertEquals(HttpStatusCode.Conflict, refused.status, refused.bodyAsText())
        assertEquals("E_CONFLICT", refused.code())
    }

    @Test
    fun `one agent is allowed and a second is refused`() {
        val (founder) = BoardGroups.seed(listOf(BoardGroups.MANAGER))
        db.tenant(founder.groupId) { connection ->
            connection.prepareStatement(
                "insert into members(id, group_id, role, display_name, kind) " +
                    "values (?::uuid, ?::uuid, 'member', 'Agent', 'agent')",
            ).use {
                it.setString(1, newGroup())
                it.setString(2, founder.groupId)
                it.executeUpdate()
            }
        }

        val refused = assertThrows<SQLException> {
            db.tenant(founder.groupId) { connection ->
                connection.prepareStatement(
                    "insert into members(id, group_id, role, display_name, kind) " +
                        "values (?::uuid, ?::uuid, 'member', 'Other agent', 'agent')",
                ).use {
                    it.setString(1, newGroup())
                    it.setString(2, founder.groupId)
                    it.executeUpdate()
                }
            }
        }
        assertEquals("P0001", refused.sqlState)
    }
}
