package com.hopa.backend.members

import com.hopa.backend.ServerConfig
import com.hopa.backend.auth.DeviceIdentity
import com.hopa.backend.board.BoardGroups
import com.hopa.backend.board.BoardGroups.MANAGER
import com.hopa.backend.board.BoardGroups.MEMBER
import com.hopa.backend.board.BoardGroups.READER
import com.hopa.backend.gateway.DeviceRegistry
import com.hopa.backend.harness.MapAuth
import com.hopa.backend.groups.PgGroupStore
import com.hopa.backend.harness.PostgresHarness
import com.hopa.backend.harness.seedAccount
import com.hopa.backend.module
import com.hopa.backend.store.PgBoardStore
import com.hopa.backend.store.PgDevices
import com.hopa.backend.store.PgMemberStore
import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.put
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.server.testing.testApplication
import java.util.UUID
import kotlinx.coroutines.channels.Channel
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * `GET /v1/groups/{id}/members` and
 * `PUT /v1/groups/{id}/members/{memberId}/permissions` on Postgres (V12.5):
 * grants with subjects round-trip, `pendingKey` follows the current shared
 * wrap, presence needs `presence.see`, and the last manager stays.
 */
class GroupMembersTest {
    private val db = PostgresHarness.appDatabase()

    private fun config(
        groups: List<DeviceIdentity>,
        registry: DeviceRegistry = DeviceRegistry(),
    ) = ServerConfig(
        version = "0.1.0",
        auth = MapAuth(groups.associateBy { "tok-${it.deviceId}" }),
        devices = PgDevices(db),
        boardStore = PgBoardStore(db),
        members = PgMemberStore(db, registry),
        membership = PgGroupMembership(db),
        groups = PgGroupStore(db),
        registry = registry,
    )

    private suspend fun HttpClient.membersOf(caller: DeviceIdentity, groupId: String = caller.groupId): HttpResponse =
        get("/v1/groups/$groupId/members") { header("Authorization", "Bearer tok-${caller.deviceId}") }

    private suspend fun HttpClient.setPermissions(
        caller: DeviceIdentity,
        memberId: String,
        json: String,
        groupId: String = caller.groupId,
    ): HttpResponse =
        put("/v1/groups/$groupId/members/$memberId/permissions") {
            header("Authorization", "Bearer tok-${caller.deviceId}")
            contentType(ContentType.Application.Json)
            setBody(json)
        }

    private suspend fun HttpResponse.json(): JsonObject = Json.parseToJsonElement(bodyAsText()).jsonObject

    private suspend fun HttpResponse.code(): String = json()["code"]!!.jsonPrimitive.content

    private suspend fun HttpClient.member(caller: DeviceIdentity, memberId: String): JsonObject =
        membersOf(caller).json()["members"]!!.jsonArray
            .map { it.jsonObject }
            .single { it["id"]!!.jsonPrimitive.content == memberId }

    private fun JsonObject.grants(): List<Pair<String, String?>> =
        this["grants"]!!.jsonArray.map { grant ->
            val fields = grant.jsonObject
            fields["permission"]!!.jsonPrimitive.content to
                fields["subjectMemberId"]?.jsonPrimitive?.content
        }

    private fun online(member: JsonObject): Boolean? =
        member["online"]?.jsonPrimitive?.boolean

    @Test
    fun `every live member sees the roster with grants, kind and pending key`() = testApplication {
        val (ana, ben, dan) = BoardGroups.seed(listOf(MANAGER, MEMBER, READER))
        application { module(config(listOf(ana, ben, dan))) }

        val response = client.membersOf(dan)

        assertEquals(HttpStatusCode.OK, response.status)
        val body = response.json()
        assertEquals(dan.memberId, body["selfMemberId"]!!.jsonPrimitive.content)
        val members = body["members"]!!.jsonArray.map { it.jsonObject }
        assertEquals(3, members.size)
        assertFalse(members.any { it["hasAccount"]!!.jsonPrimitive.boolean }, "seeded members have no account")
        assertTrue(members.all { it["kind"]!!.jsonPrimitive.content == "person" })
        assertTrue(members.all { !it["pendingKey"]!!.jsonPrimitive.boolean }, "the seed writes epoch-0 wraps")
        assertEquals(
            listOf(ana.deviceId),
            members.single { it["id"]!!.jsonPrimitive.content == ana.memberId }["devices"]!!.jsonArray
                .map { it.jsonObject["id"]!!.jsonPrimitive.content },
            "the roster carries each member's live device (R48)",
        )
        assertEquals(
            setOf(
                "group.manage", "member.invite", "board.write", "board.private", "task.ask", "presence.see",
            ),
            client.member(dan, ana.memberId).grants().map { it.first }.toSet(),
        )
        assertEquals(listOf("board.write"), client.member(dan, ben.memberId).grants().map { it.first })
        assertEquals(emptyList<Pair<String, String?>>(), client.member(dan, dan.memberId).grants())
    }

    @Test
    fun `grant subjects round-trip including two approve for subjects`() = testApplication {
        val (ana, ben, cara, dan) = BoardGroups.seed(listOf(MANAGER, MEMBER, MEMBER, READER))
        application { module(config(listOf(ana, ben, cara, dan))) }

        val response = client.setPermissions(
            ana,
            dan.memberId,
            """
            {"grants":[
              {"permission":"board.write"},
              {"permission":"approve.for","subjectMemberId":"${ben.memberId}"},
              {"permission":"approve.for","subjectMemberId":"${cara.memberId}"}
            ]}
            """.trimIndent(),
        )

        assertEquals(HttpStatusCode.OK, response.status)
        val expected = listOf(
            "approve.for" to ben.memberId,
            "approve.for" to cara.memberId,
            "board.write" to null,
        ).sortedWith(compareBy({ it.first }, { it.second ?: "" }))
        assertEquals(expected, response.json().grants())
        assertEquals(expected, client.member(dan, dan.memberId).grants())
    }

    @Test
    fun `pending key is true before a wrap and false after one`() = testApplication {
        val (ana, ben) = BoardGroups.seed(listOf(MANAGER, MEMBER))
        application { module(config(listOf(ana, ben))) }

        db.tenant(ana.groupId) { connection ->
            connection.prepareStatement("delete from scope_key_wraps where device_id = ?::uuid and scope = 'shared'").use {
                it.setString(1, ben.deviceId)
                it.executeUpdate()
            }
        }
        assertTrue(client.member(ana, ben.memberId)["pendingKey"]!!.jsonPrimitive.boolean)

        BoardGroups.seedSharedWrap(db, ana.groupId, ben.deviceId)
        assertFalse(client.member(ana, ben.memberId)["pendingKey"]!!.jsonPrimitive.boolean)
    }

    @Test
    fun `pending key is not applicable to a personal group`() {
        val account = seedAccount(db, "Me")

        val member = PgMemberStore(db).list(account.groupId).single()

        assertFalse(member.pendingKey, "a personal space has no shared group key")
        assertEquals(listOf(account.deviceId), member.devices.map { it.id })
    }

    @Test
    fun `presence is visible only to a member holding presence see`() = testApplication {
        val (ana, ben, dan) = BoardGroups.seed(listOf(MANAGER, MEMBER, READER))
        val registry = DeviceRegistry()
        registry.join(
            DeviceRegistry.Session(
                DeviceIdentity("device-ben", ana.groupId, ben.memberId),
                Channel(Channel.UNLIMITED),
            ),
        )
        application { module(config(listOf(ana, ben, dan), registry)) }

        val asManager = client.member(ana, ben.memberId)
        val asReader = client.member(dan, ben.memberId)

        assertEquals(true, online(asManager), "a manager holds presence.see")
        assertNull(online(asReader), "a member without presence.see gets no presence field")
    }

    @Test
    fun `only a member who manages the group changes permissions`() = testApplication {
        val (ana, ben, dan) = BoardGroups.seed(listOf(MANAGER, MEMBER, READER))
        application { module(config(listOf(ana, ben, dan))) }

        val byHolder = client.setPermissions(ben, dan.memberId, """{"grants":[{"permission":"board.private"}]}""")
        val bySelf = client.setPermissions(dan, dan.memberId, """{"grants":[{"permission":"group.manage"}]}""")

        assertEquals(HttpStatusCode.Forbidden, byHolder.status)
        assertEquals("E_SCOPE", byHolder.code())
        assertEquals(HttpStatusCode.Forbidden, bySelf.status)
        assertEquals(emptyList<Pair<String, String?>>(), client.member(ana, dan.memberId).grants())
    }

    @Test
    fun `a foreign member or subject is not found and stays unchanged`() = testApplication {
        val group = BoardGroups.seed(listOf(MANAGER, MEMBER))
        val other = BoardGroups.seed(listOf(MANAGER, READER))
        val (ana, dan) = group
        application { module(config(group + other)) }

        val foreignTarget = client.setPermissions(ana, other[1].memberId, """{"grants":[{"permission":"board.write"}]}""")
        val foreignSubject = client.setPermissions(
            ana,
            dan.memberId,
            """{"grants":[{"permission":"approve.for","subjectMemberId":"${other[1].memberId}"}]}""",
        )

        assertEquals(HttpStatusCode.NotFound, foreignTarget.status)
        assertEquals("E_TENANT", foreignTarget.code())
        assertEquals(HttpStatusCode.NotFound, foreignSubject.status)
        assertEquals("E_TENANT", foreignSubject.code())
        assertEquals(listOf("board.write"), client.member(ana, dan.memberId).grants().map { it.first })
        assertEquals(emptyList<Pair<String, String?>>(), client.member(other[0], other[1].memberId).grants())
    }

    @Test
    fun `an unknown or foreign group is the same E_TENANT`() = testApplication {
        val (ana) = BoardGroups.seed(listOf(MANAGER))
        val other = BoardGroups.seed(listOf(MANAGER))
        application { module(config(listOf(ana, other.single()))) }

        val foreign = client.membersOf(ana, other.single().groupId)
        val unknown = client.membersOf(ana, UUID.randomUUID().toString())

        assertEquals(HttpStatusCode.NotFound, foreign.status)
        assertEquals("E_TENANT", foreign.code())
        assertEquals(HttpStatusCode.NotFound, unknown.status)
        assertEquals("E_TENANT", unknown.code())
    }

    @Test
    fun `malformed requests are E_SCHEMA and a missing token is E_AUTH`() = testApplication {
        val (ana, ben, dan) = BoardGroups.seed(listOf(MANAGER, MEMBER, READER))
        application { module(config(listOf(ana, ben, dan))) }

        val answers = listOf(
            client.setPermissions(ana, dan.memberId, """{"grants":[{"permission":"holder"}]}"""),
            client.setPermissions(ana, dan.memberId, """{"grants":[{"permission":"approve.for"}]}"""),
            client.setPermissions(
                ana,
                dan.memberId,
                """{"grants":[{"permission":"board.write","subjectMemberId":"${ben.memberId}"}]}""",
            ),
            client.setPermissions(
                ana,
                dan.memberId,
                """{"grants":[{"permission":"board.write"},{"permission":"board.write"}]}""",
            ),
            client.setPermissions(ana, "not-a-uuid", """{"grants":[]}"""),
            client.setPermissions(ana, dan.memberId, """{}"""),
        )

        answers.forEach {
            assertEquals(HttpStatusCode.BadRequest, it.status, it.bodyAsText())
            assertEquals("E_SCHEMA", it.code())
        }
        assertEquals(HttpStatusCode.Unauthorized, client.get("/v1/groups/${ana.groupId}/members").status)
        assertEquals(emptyList<Pair<String, String?>>(), client.member(ana, dan.memberId).grants())
    }

    @Test
    fun `a tombstoned manager does not count toward keeping a live one`() = testApplication {
        val (ana, ben) = BoardGroups.seed(listOf(MANAGER, MANAGER))
        application { module(config(listOf(ana, ben))) }
        db.tenant(ana.groupId) { connection ->
            connection.prepareStatement("update members set removed_at = now() where id = ?::uuid").use {
                it.setString(1, ben.memberId)
                it.executeUpdate()
            }
        }

        val stripped = client.setPermissions(ana, ana.memberId, """{"grants":[{"permission":"board.write"}]}""")

        assertEquals(HttpStatusCode.Conflict, stripped.status)
        assertEquals("E_CONFLICT", stripped.code())
        assertEquals(
            MANAGER,
            client.member(ana, ana.memberId).grants().map { it.first }.toSet(),
        )
    }

    @Test
    fun `the last manager cannot be stripped, one of two can step down`() = testApplication {
        val (ana, ben) = BoardGroups.seed(listOf(MANAGER, MEMBER))
        application { module(config(listOf(ana, ben))) }

        val alone = client.setPermissions(ana, ana.memberId, """{"grants":[{"permission":"board.write"}]}""")
        val promoted = client.setPermissions(
            ana,
            ben.memberId,
            """{"grants":[{"permission":"board.write"},{"permission":"group.manage"}]}""",
        )
        val stepped = client.setPermissions(ana, ana.memberId, """{"grants":[{"permission":"board.write"}]}""")
        val benAlone = client.setPermissions(ben, ben.memberId, """{"grants":[]}""")

        assertEquals(HttpStatusCode.Conflict, alone.status)
        assertEquals("E_CONFLICT", alone.code())
        assertEquals(HttpStatusCode.OK, promoted.status)
        assertEquals(HttpStatusCode.OK, stepped.status)
        assertEquals(HttpStatusCode.Conflict, benAlone.status)
        assertEquals(listOf("board.write"), client.member(ana, ana.memberId).grants().map { it.first })
        assertEquals(listOf("board.write", "group.manage"), client.member(ana, ben.memberId).grants().map { it.first })
    }
}
