package com.hopa.backend.board

import com.hopa.backend.ServerConfig
import com.hopa.backend.accounts.AccountOutcome
import com.hopa.backend.accounts.AccountService
import com.hopa.backend.accounts.SignUpRequest
import com.hopa.backend.auth.DeviceIdentity
import com.hopa.backend.board.BoardGroups.HOLDER
import com.hopa.backend.board.BoardGroups.MEMBER
import com.hopa.backend.harness.MapAuth
import com.hopa.backend.harness.PostgresHarness
import com.hopa.backend.members.PgGroupMembership
import com.hopa.backend.module
import com.hopa.backend.pairing.TokenIssuer
import com.hopa.backend.store.PgBoardStore
import com.hopa.backend.store.PgDevices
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
import java.util.Base64
import java.util.UUID
import kotlin.random.Random
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * The family group key as `scope_key_wraps` scope `shared` (ADR-0034 §3.13):
 * epoch 0, any member's device may receive it, and only a device holding the
 * current epoch may wrap. Covers the V12.2 backfill (wrapper unknown) and the
 * board op that must keep opening from it.
 */
class GroupKeyTest {
    private val db = PostgresHarness.appDatabase()
    private val store = PgBoardStore(db)
    private val devices = PgDevices(db)
    private val service = BoardService(store)

    private fun config(group: List<DeviceIdentity>) = ServerConfig(
        version = "0.1.0",
        auth = MapAuth(group.associateBy { "tok-${it.deviceId}" }),
        devices = devices,
        boardStore = store,
        membership = PgGroupMembership(db),
    )

    private fun wrap(): ByteArray = Random.nextBytes(60)

    private fun base64(bytes: ByteArray) = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)

    private suspend fun HttpClient.wrapFor(
        caller: DeviceIdentity,
        target: String,
        epoch: Int,
        group: String,
        wrapped: ByteArray = wrap(),
    ): HttpResponse = post("/v1/scope-keys/shared?group=$group") {
        header("Authorization", "Bearer tok-${caller.deviceId}")
        contentType(ContentType.Application.Json)
        setBody("""{"deviceId":"$target","wrappedKey":"${base64(wrapped)}","keyEpoch":$epoch}""")
    }

    private suspend fun HttpClient.keyOf(device: DeviceIdentity, group: String): HttpResponse =
        get("/v1/scope-keys/shared?group=$group") {
            header("Authorization", "Bearer tok-${device.deviceId}")
        }

    private suspend fun HttpResponse.json(): JsonObject = Json.parseToJsonElement(bodyAsText()).jsonObject

    private fun JsonObject.code(): String = this["code"]!!.jsonPrimitive.content

    private fun clearSharedWraps(group: String) {
        db.tenant(group) { connection ->
            connection.createStatement().use { it.execute("delete from scope_key_wraps where scope = 'shared'") }
        }
    }

    @Test
    fun `a member bootstraps shared at epoch 0 and another reads the wrap`() = testApplication {
        val devicesInGroup = BoardGroups.seed(listOf(HOLDER, MEMBER))
        val (ana, ben) = devicesInGroup
        val group = ana.groupId
        clearSharedWraps(group)
        application { module(config(devicesInGroup)) }

        val before = client.keyOf(ana, group)
        assertEquals(HttpStatusCode.NotFound, before.status)
        val missing = before.json()
        assertEquals("E_SCOPE", missing.code())
        assertEquals(JsonNull, missing["currentEpoch"] ?: JsonNull)
        assertEquals(0, missing["bootstrapEpoch"]!!.jsonPrimitive.int)

        val wrapped = wrap()
        val created = client.wrapFor(ana, ana.deviceId, 0, group, wrapped)
        assertEquals(HttpStatusCode.Created, created.status)
        assertTrue(created.json()["bootstrap"]!!.jsonPrimitive.boolean)
        assertEquals(0, created.json()["keyEpoch"]!!.jsonPrimitive.int)

        val read = client.keyOf(ana, group).json()
        assertEquals(0, read["keyEpoch"]!!.jsonPrimitive.int)
        assertEquals(ana.deviceId, read["wrapperDeviceId"]!!.jsonPrimitive.content)
        assertTrue(Base64.getUrlDecoder().decode(read["wrappedKey"]!!.jsonPrimitive.content).contentEquals(wrapped))

        // A member without board.private still receives the shared group key.
        assertEquals(HttpStatusCode.Created, client.wrapFor(ana, ben.deviceId, 0, group).status)
        assertEquals(ana.deviceId, client.keyOf(ben, group).json()["wrapperDeviceId"]!!.jsonPrimitive.content)
    }

    @Test
    fun `a stale shared epoch is refused and the current one is required to append`() {
        val (ana, ben) = BoardGroups.seed(listOf(HOLDER, HOLDER))
        val group = ana.groupId

        assertEquals(
            "E_CONFLICT",
            (store.writeWrap(
                group,
                WrapRequest(BoardScopes.SHARED, ana.deviceId, ben.deviceId, 1, wrap()),
            ) as WrapOutcome.Refused).error.code,
        )
        assertEquals("E_SCOPE", (service.append(ana, UUID.randomUUID().toString(), BoardScopes.SHARED, 1, BoardFrames.ciphertext()) as BoardResult.Failed).error.code)
        val ok = service.append(ana, UUID.randomUUID().toString(), BoardScopes.SHARED, 0, BoardFrames.ciphertext())
        assertTrue(ok is BoardResult.Ok)
    }

    @Test
    fun `a device outside the group is refused even for shared`() = testApplication {
        val inside = BoardGroups.seed(listOf(HOLDER))
        val ana = inside.single()
        val stranger = BoardGroups.seed(listOf(HOLDER)).single()
        application { module(config(inside + stranger)) }

        val target = client.wrapFor(ana, stranger.deviceId, 0, ana.groupId)
        assertEquals(HttpStatusCode.NotFound, target.status)
        assertEquals("E_TENANT", target.json().code())

        // The stranger is not a member of Ana's group, so the group in the path is refused.
        val read = client.keyOf(stranger, ana.groupId)
        assertEquals(HttpStatusCode.NotFound, read.status)
        assertEquals("E_TENANT", read.json().code())
    }

    @Test
    fun `a backfilled epoch-0 wrap still opens a family board op`() {
        val (ana) = BoardGroups.seed(listOf(MEMBER))
        // BoardGroups.seed writes the V12.2 copy: scope shared, epoch 0, wrapper unknown.
        assertEquals(0, store.heldEpoch(ana.groupId, ana.deviceId, BoardScopes.SHARED))
        val state = store.scopeKeyState(ana.groupId, BoardScopes.SHARED)
        assertEquals(0, state.currentEpoch)
        assertNull(state.bootstrapEpoch)

        val opId = UUID.randomUUID().toString()
        assertTrue(service.append(ana, opId, BoardScopes.SHARED, 0, BoardFrames.ciphertext()) is BoardResult.Ok)
        assertEquals(listOf(opId), (service.opsAfter(ana, BoardScopes.SHARED, 0) as BoardResult.Ok).value.ops.map { it.opId })
    }

    @Test
    fun `a device without the current shared epoch cannot wrap for another`() {
        val (ana, ben) = BoardGroups.seed(listOf(HOLDER, HOLDER))
        val group = ana.groupId
        db.tenant(group) { connection ->
            connection.prepareStatement("delete from scope_key_wraps where scope = 'shared' and device_id = ?::uuid").use {
                it.setString(1, ana.deviceId)
                it.executeUpdate()
            }
        }

        val outcome = store.writeWrap(
            group,
            WrapRequest(BoardScopes.SHARED, ana.deviceId, ben.deviceId, 0, wrap()),
        )
        assertEquals("E_SCOPE", (outcome as WrapOutcome.Refused).error.code)
    }

    @Test
    fun `a device created after the migration gets a shared wrap and can use the board`() {
        val clock = System.currentTimeMillis()
        val accounts = AccountService(db, TokenIssuer(db, { clock }), clock = { clock })
        val phone = "+1555" + UUID.randomUUID().toString().filter(Char::isDigit).padStart(7, '0').take(7)
        val created = accounts.signUp(
            SignUpRequest(
                phone = phone,
                password = "correct horse battery staple",
                platform = "android",
                name = "New phone",
                publicKey = Base64.getEncoder().encodeToString(ByteArray(32) { 3 }),
                alg = "x25519",
                selfWrappedKey = Base64.getEncoder().encodeToString(ByteArray(60) { 4 }),
            ),
            remoteAddress = "198.51.100.77",
        ) as AccountOutcome.Ok
        val deviceId = created.value.deviceId
        val groupId = created.value.groupId
        val memberId = db.tenant(groupId) { connection ->
            connection.prepareStatement("select member_id::text from devices where id = ?::uuid").use {
                it.setString(1, deviceId)
                it.executeQuery().use { rows ->
                    check(rows.next())
                    rows.getString(1)
                }
            }
        }

        assertEquals(0, store.heldEpoch(groupId, deviceId, BoardScopes.SHARED))
        assertEquals(0, store.scopeKeyState(groupId, BoardScopes.SHARED).currentEpoch)
        val identity = DeviceIdentity(deviceId, groupId, memberId)
        val opId = UUID.randomUUID().toString()
        assertTrue(service.append(identity, opId, BoardScopes.SHARED, 0, BoardFrames.ciphertext()) is BoardResult.Ok)
        assertEquals(
            listOf(opId),
            (service.opsAfter(identity, BoardScopes.SHARED, 0) as BoardResult.Ok).value.ops.map { it.opId },
        )
    }
}
