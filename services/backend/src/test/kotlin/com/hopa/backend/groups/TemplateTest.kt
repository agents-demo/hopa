package com.hopa.backend.groups

import com.hopa.backend.ServerConfig
import com.hopa.backend.auth.DeviceIdentity
import com.hopa.backend.board.BoardGroups
import com.hopa.backend.harness.MapAuth
import com.hopa.backend.harness.PostgresHarness
import com.hopa.backend.harness.newDevice
import com.hopa.backend.harness.seedMember
import com.hopa.backend.members.Permissions
import com.hopa.backend.members.PgGroupMembership
import com.hopa.backend.store.PgMemberStore
import com.hopa.backend.module
import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.put
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.server.testing.testApplication
import java.util.Base64
import java.util.UUID
import kotlin.random.Random
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Templates are applied at creation only (ADR-0034 §3). Family and team with
 * identical rights behave identically, an unknown type is refused, and the
 * server's applied values match `spec/groups/templates.v1.json`.
 */
class TemplateTest {
    private val db = PostgresHarness.appDatabase()

    private fun config(caller: DeviceIdentity) = ServerConfig(
        version = "0.1.0",
        auth = MapAuth(mapOf("tok-${caller.deviceId}" to caller)),
        membership = PgGroupMembership(db),
        members = PgMemberStore(db),
        groups = PgGroupStore(db),
    )

    private fun wrapped(): ByteArray = Random.nextBytes(60)

    private fun base64(bytes: ByteArray) = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)

    private suspend fun HttpClient.create(
        caller: DeviceIdentity,
        name: String,
        type: String,
        wrapped: ByteArray = wrapped(),
    ): HttpResponse = post("/v1/groups") {
        header("Authorization", "Bearer tok-${caller.deviceId}")
        contentType(ContentType.Application.Json)
        setBody("""{"name":"$name","type":"$type","wrappedKey":"${base64(wrapped)}"}""")
    }

    private suspend fun HttpClient.member(
        caller: DeviceIdentity,
        groupId: String,
        memberId: String,
    ): JsonObject = get("/v1/groups/$groupId/members") {
        header("Authorization", "Bearer tok-${caller.deviceId}")
    }.let { response ->
        Json.parseToJsonElement(response.bodyAsText()).jsonObject["members"]!!.jsonArray
            .map { it.jsonObject }
            .single { it["id"]!!.jsonPrimitive.content == memberId }
    }

    private suspend fun HttpResponse.json(): JsonObject = Json.parseToJsonElement(bodyAsText()).jsonObject

    private suspend fun HttpResponse.code(): String = json()["code"]!!.jsonPrimitive.content

    private fun JsonObject.permissions(): List<String> =
        this["permissions"]!!.jsonArray.map { it.jsonPrimitive.content }

    private fun JsonObject.grantNames(): List<String> =
        this["grants"]!!.jsonArray.map { it.jsonObject["permission"]!!.jsonPrimitive.content }

    @Test
    fun `family and team creators get the template set and the epoch-0 wrap`() = testApplication {
        val (device, account) = accountDevice()
        val caller = device.copy(accountId = account)
        application { module(config(caller)) }

        val familyWrapped = wrapped()
        val family = client.create(caller, "Home", "family", familyWrapped)
        val teamWrapped = wrapped()
        val team = client.create(caller, "Work", "team", teamWrapped)

        assertEquals(HttpStatusCode.Created, family.status, family.bodyAsText())
        assertEquals(HttpStatusCode.Created, team.status, team.bodyAsText())
        val familyBody = family.json()
        val teamBody = team.json()
        assertEquals("shared", familyBody["kind"]!!.jsonPrimitive.content)
        assertEquals("family", familyBody["type"]!!.jsonPrimitive.content)
        assertEquals("Home", familyBody["name"]!!.jsonPrimitive.content)
        assertEquals(1, familyBody["memberCount"]!!.jsonPrimitive.int)
        assertEquals(Permissions.TEMPLATE_CREATOR.sorted(), familyBody.permissions())
        assertEquals(familyBody.permissions(), teamBody.permissions(), "a team and a family share the creator set")

        assertCreated(familyBody["id"]!!.jsonPrimitive.content, caller, Permissions.TEMPLATE_CREATOR, familyWrapped)
        assertCreated(teamBody["id"]!!.jsonPrimitive.content, caller, Permissions.TEMPLATE_CREATOR, teamWrapped)
    }

    @Test
    fun `an unknown group type is refused`() = testApplication {
        val (device, account) = accountDevice()
        val caller = device.copy(accountId = account)
        application { module(config(caller)) }

        val friends = client.create(caller, "Friends", "friends")
        val custom = client.create(caller, "Custom", "custom")

        assertEquals(HttpStatusCode.BadRequest, friends.status)
        assertEquals("E_SCHEMA", friends.code())
        assertEquals(HttpStatusCode.BadRequest, custom.status)
        assertEquals("E_SCHEMA", custom.code())
    }

    @Test
    fun `family and team with identical rights behave identically`() = testApplication {
        val (device, account) = accountDevice()
        val caller = device.copy(accountId = account)
        application { module(config(caller)) }

        val familyId = client.create(caller, "Home", "family").json()["id"]!!.jsonPrimitive.content
        val teamId = client.create(caller, "Work", "team").json()["id"]!!.jsonPrimitive.content
        val familyMember = newDevice()
        val teamMember = newDevice()
        seedMember(db, familyId, familyMember, newDevice())
        seedMember(db, teamId, teamMember, newDevice())
        val grants = """
            {"grants":[
              {"permission":"board.write"},
              {"permission":"approve.for","subjectMemberId":"$teamMember"}
            ]}
        """.trimIndent()
        // The subject must be in the same group, so each group names its own member.
        val familyGrants = grants.replace(teamMember, familyMember)

        val familyChanged = client.put("/v1/groups/$familyId/members/$familyMember/permissions") {
            header("Authorization", "Bearer tok-${caller.deviceId}")
            contentType(ContentType.Application.Json)
            setBody(familyGrants)
        }
        val teamChanged = client.put("/v1/groups/$teamId/members/$teamMember/permissions") {
            header("Authorization", "Bearer tok-${caller.deviceId}")
            contentType(ContentType.Application.Json)
            setBody(grants)
        }

        assertEquals(HttpStatusCode.OK, familyChanged.status, familyChanged.bodyAsText())
        assertEquals(HttpStatusCode.OK, teamChanged.status, teamChanged.bodyAsText())
        assertEquals(familyChanged.json().grantNames(), teamChanged.json().grantNames())
        assertEquals(
            client.member(caller, familyId, familyMember).grantNames(),
            client.member(caller, teamId, teamMember).grantNames(),
            "after creation the server never branches on the group type",
        )
    }

    @Test
    fun `the applied values match the reviewed template file`() {
        val text = checkNotNull(javaClass.getResourceAsStream("/groups/templates.v1.json")) {
            "groups/templates.v1.json is missing"
        }.bufferedReader().use { it.readText() }
        val templates = Json.parseToJsonElement(text).jsonObject["templates"]!!.jsonObject

        for (template in GroupTemplates.ALL) {
            val body = templates[template.type]!!.jsonObject
            assertEquals(template.creator.sorted(), strings(body["creator"]!!.jsonArray.map { it.jsonPrimitive.content }))
            assertEquals(template.agent.sorted(), strings(body["agent"]!!.jsonArray.map { it.jsonPrimitive.content }))
            val invites = body["invites"]!!.jsonObject
            assertEquals(template.invites.keys, invites.keys)
            for ((kind, expected) in template.invites) {
                val entry = invites.getValue(kind).jsonObject
                assertEquals(expected.label, entry["label"]!!.jsonPrimitive.content)
                assertEquals(
                    expected.permissions.sorted(),
                    strings(entry["permissions"]!!.jsonArray.map { it.jsonPrimitive.content }),
                )
            }
        }
        assertNotNull(GroupTemplates.of("family"))
        assertTrue(GroupTemplates.of("team")!!.creator.contains(Permissions.BOARD_WRITE))
    }

    private fun strings(values: List<String>): List<String> = values.sorted()

    private fun accountDevice(): Pair<DeviceIdentity, String> {
        val device = BoardGroups.seed(listOf(BoardGroups.MANAGER)).single()
        val account = BoardGroups.linkAccount(device)
        return device to account
    }

    private fun assertCreated(
        groupId: String,
        caller: DeviceIdentity,
        expected: Set<String>,
        wrapped: ByteArray,
    ) {
        val row = db.tenant(groupId) { connection ->
            val memberId = connection.prepareStatement(
                "select id::text from members where account_id = ?::uuid and removed_at is null",
            ).use {
                it.setString(1, caller.accountId)
                it.executeQuery().use { rows -> if (rows.next()) rows.getString(1) else null }
            }
            val grants = connection.prepareStatement(
                "select permission from member_permissions where member_id = ?::uuid order by permission",
            ).use {
                it.setString(1, memberId)
                it.executeQuery().use { rows -> buildList { while (rows.next()) add(rows.getString(1)) } }
            }
            val wrap = connection.prepareStatement(
                "select key_epoch, wrapped_key, wrapper_device_id::text from scope_key_wraps " +
                    "where group_id = ?::uuid and scope = 'shared' and device_id = ?::uuid",
            ).use {
                it.setString(1, groupId)
                it.setString(2, caller.deviceId)
                it.executeQuery().use { rows ->
                    if (!rows.next()) null else Triple(rows.getInt(1), rows.getBytes(2), rows.getString(3))
                }
            }
            Triple(memberId, grants, wrap)
        }
        assertNotNull(row.first)
        assertEquals(expected.sorted(), row.second)
        assertEquals(0, row.third!!.first)
        assertTrue(row.third!!.second.contentEquals(wrapped))
        assertEquals(caller.deviceId, row.third!!.third)
    }
}
