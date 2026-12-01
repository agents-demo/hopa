package com.hopa.backend.board

import com.hopa.backend.ServerConfig
import com.hopa.backend.auth.DeviceIdentity
import com.hopa.backend.board.BoardHouseholds.MEMBER
import com.hopa.backend.board.BoardHouseholds.HOLDER
import com.hopa.backend.harness.MapAuth
import com.hopa.backend.harness.PostgresHarness
import com.hopa.backend.module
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
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.random.Random
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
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

/** `GET|POST /v1/scope-keys/{scope}`: the holder and bootstrap rules on Postgres (B4.2). */
class ScopeKeyHttpTest {
    private val db = PostgresHarness.appDatabase()
    private val store = PgBoardStore(db)
    private val devices = PgDevices(db)

    private fun config(group: List<DeviceIdentity>) = ServerConfig(
        version = "0.1.0",
        auth = MapAuth(group.associateBy { "tok-${it.deviceId}" }),
        devices = devices,
        boardStore = store,
    )

    private fun wrap(): ByteArray = Random.nextBytes(60)

    private suspend fun HttpClient.wrapFor(
        caller: DeviceIdentity,
        target: String,
        epoch: Int,
        wrapped: ByteArray = wrap(),
        scope: String = "private",
    ): HttpResponse = post("/v1/scope-keys/$scope") {
        header("Authorization", "Bearer tok-${caller.deviceId}")
        contentType(ContentType.Application.Json)
        setBody(
            """{"deviceId":"$target","wrappedKey":"${Base64.getUrlEncoder().withoutPadding().encodeToString(wrapped)}","keyEpoch":$epoch}""",
        )
    }

    private suspend fun HttpClient.keyOf(device: DeviceIdentity, scope: String = "private"): HttpResponse =
        get("/v1/scope-keys/$scope") { header("Authorization", "Bearer tok-${device.deviceId}") }

    private suspend fun HttpResponse.json(): JsonObject = Json.parseToJsonElement(bodyAsText()).jsonObject

    private fun JsonObject.code(): String = this["code"]!!.jsonPrimitive.content

    @Test
    fun `a holder's device bootstraps the key for itself and reads it back`() = testApplication {
        val group = BoardHouseholds.seed(listOf(HOLDER, HOLDER))
        val ana = group[0]
        val anaPublic = Random.nextBytes(32)
        BoardHouseholds.setPublicKey(ana, anaPublic)
        application { module(config(group)) }

        val before = client.keyOf(ana)
        assertEquals(HttpStatusCode.NotFound, before.status)
        val missing = before.json()
        assertEquals("E_SCOPE", missing.code())
        assertEquals(JsonNull, missing["currentEpoch"] ?: JsonNull)
        assertEquals(1, missing["bootstrapEpoch"]!!.jsonPrimitive.int)
        assertEquals(JsonNull, missing["lostEpoch"] ?: JsonNull)

        val wrapped = wrap()
        val created = client.wrapFor(ana, ana.deviceId, 1, wrapped)
        assertEquals(HttpStatusCode.Created, created.status)
        val stored = created.json()
        assertTrue(stored["bootstrap"]!!.jsonPrimitive.boolean)
        assertEquals(1, stored["keyEpoch"]!!.jsonPrimitive.int)

        val read = client.keyOf(ana).json()
        assertEquals(1, read["keyEpoch"]!!.jsonPrimitive.int)
        assertEquals(ana.deviceId, read["wrapperDeviceId"]!!.jsonPrimitive.content)
        assertTrue(Base64.getUrlDecoder().decode(read["wrappedKey"]!!.jsonPrimitive.content).contentEquals(wrapped))
        assertTrue(Base64.getUrlDecoder().decode(read["wrapperPublicKey"]!!.jsonPrimitive.content).contentEquals(anaPublic))
        assertEquals(1, store.heldEpoch(ana.householdId, ana.deviceId, BoardScopes.PRIVATE))
    }

    @Test
    fun `of two concurrent bootstraps over HTTP one wins`() = testApplication {
        val group = BoardHouseholds.seed(listOf(HOLDER, HOLDER))
        val (ana, ben) = group
        application { module(config(group)) }

        val answers = coroutineScope {
            listOf(ana, ben).map { device -> async { client.wrapFor(device, device.deviceId, 1).status } }.awaitAll()
        }

        assertEquals(listOf(HttpStatusCode.Conflict, HttpStatusCode.Created), answers.sortedBy { it.value }.reversed())
        val holders = listOf(ana, ben).count { store.heldEpoch(it.householdId, it.deviceId, BoardScopes.PRIVATE) != null }
        assertEquals(1, holders)
    }

    @Test
    fun `of many concurrent bootstraps in the store exactly one is stored`() {
        val pool = Executors.newFixedThreadPool(4)
        try {
            repeat(10) { round ->
                val holders = BoardHouseholds.seed(List(4) { HOLDER })
                val start = CountDownLatch(1)
                val outcomes = holders.map { device ->
                    pool.submit<WrapOutcome> {
                        start.await()
                        store.writeWrap(
                            device.householdId,
                            WrapRequest(BoardScopes.PRIVATE, device.deviceId, device.deviceId, 1, wrap()),
                        )
                    }
                }
                start.countDown()
                val results = outcomes.map { it.get(30, TimeUnit.SECONDS) }
                assertEquals(1, results.count { it is WrapOutcome.Stored }, "round $round: $results")
                assertTrue(results.filterIsInstance<WrapOutcome.Refused>().all { it.error.code == "E_CONFLICT" })
            }
        } finally {
            pool.shutdownNow()
        }
    }

    @Test
    fun `a holder wraps for another holder, who then reads the wrap from the first`() = testApplication {
        val group = BoardHouseholds.seed(listOf(HOLDER, HOLDER))
        val (ana, ben) = group
        application { module(config(group)) }
        client.wrapFor(ana, ana.deviceId, 1)

        val shared = client.wrapFor(ana, ben.deviceId, 1)

        assertEquals(HttpStatusCode.Created, shared.status)
        assertEquals(false, shared.json()["bootstrap"]!!.jsonPrimitive.boolean)
        val read = client.keyOf(ben).json()
        assertEquals(1, read["keyEpoch"]!!.jsonPrimitive.int)
        assertEquals(ana.deviceId, read["wrapperDeviceId"]!!.jsonPrimitive.content)
    }

    @Test
    fun `a holder's device without the key cannot hand it out`() = testApplication {
        val group = BoardHouseholds.seed(listOf(HOLDER, HOLDER, HOLDER))
        val (ana, ben, grandma) = group
        application { module(config(group)) }
        client.wrapFor(ana, ana.deviceId, 1)

        val refused = client.wrapFor(ben, grandma.deviceId, 1)
        assertEquals(HttpStatusCode.Forbidden, refused.status)
        assertEquals("E_SCOPE", refused.json().code())

        val late = client.wrapFor(ben, ben.deviceId, 1)
        assertEquals(HttpStatusCode.Conflict, late.status)
        assertEquals("E_CONFLICT", late.json().code())
        assertNull(store.heldEpoch(grandma.householdId, grandma.deviceId, BoardScopes.PRIVATE))
        assertNull(store.heldEpoch(ben.householdId, ben.deviceId, BoardScopes.PRIVATE))
    }

    @Test
    fun `the key never goes to a non-holder, and a non-holder cannot create one`() = testApplication {
        val group = BoardHouseholds.seed(listOf(HOLDER, MEMBER, MEMBER))
        val (ana, cai, unknownRole) = group
        application { module(config(group)) }

        assertEquals("E_SCOPE", client.wrapFor(cai, cai.deviceId, 1).json().code())
        client.wrapFor(ana, ana.deviceId, 1)

        for (target in listOf(cai, unknownRole)) {
            val refused = client.wrapFor(ana, target.deviceId, 1)
            assertEquals(HttpStatusCode.Forbidden, refused.status)
            assertEquals("E_SCOPE", refused.json().code())
            assertNull(store.heldEpoch(target.householdId, target.deviceId, BoardScopes.PRIVATE))
        }
        val caiRead = client.keyOf(cai)
        assertEquals(HttpStatusCode.NotFound, caiRead.status)
        assertEquals(1, caiRead.json()["currentEpoch"]!!.jsonPrimitive.int)
    }

    @Test
    fun `a stale epoch, another household's device and malformed requests are refused`() = testApplication {
        val group = BoardHouseholds.seed(listOf(HOLDER, HOLDER))
        val (ana, ben) = group
        val stranger = BoardHouseholds.seed(listOf(HOLDER)).single()
        application { module(config(group + stranger)) }

        assertEquals(HttpStatusCode.Conflict, client.wrapFor(ana, ana.deviceId, 2).status, "a bootstrap starts at 1")
        client.wrapFor(ana, ana.deviceId, 1)
        assertEquals(HttpStatusCode.Conflict, client.wrapFor(ana, ben.deviceId, 2).status, "the current epoch is 1")

        val foreign = client.wrapFor(ana, stranger.deviceId, 1)
        assertEquals(HttpStatusCode.NotFound, foreign.status)
        assertEquals("E_TENANT", foreign.json().code())
        assertNull(store.heldEpoch(stranger.householdId, stranger.deviceId, BoardScopes.PRIVATE))

        assertEquals(HttpStatusCode.BadRequest, client.wrapFor(ana, ben.deviceId, 1, Random.nextBytes(59)).status)
        assertEquals(HttpStatusCode.BadRequest, client.wrapFor(ana, "not-a-uuid", 1).status)
        assertEquals(HttpStatusCode.BadRequest, client.wrapFor(ana, ben.deviceId, 0).status)
        assertEquals(HttpStatusCode.BadRequest, client.wrapFor(ana, ben.deviceId, 1, scope = "shared").status)
        assertEquals(HttpStatusCode.BadRequest, client.keyOf(ana, scope = "shared").status)
        val noAuth = client.get("/v1/scope-keys/private")
        assertEquals(HttpStatusCode.Unauthorized, noAuth.status)
    }

    @Test
    fun `when every wrap is gone a new bootstrap creates the next epoch and says what is lost`() = testApplication {
        val group = BoardHouseholds.seed(listOf(HOLDER, HOLDER))
        val (ana, ben) = group
        application { module(config(group)) }
        client.wrapFor(ana, ana.deviceId, 1)
        val op = BoardService(store).append(ana, java.util.UUID.randomUUID().toString(), BoardScopes.PRIVATE, 1, BoardFrames.ciphertext())
        assertTrue(op is BoardResult.Ok)

        devices.revokeDevice(ana.deviceId, ana.householdId)

        val missing = client.keyOf(ben).json()
        assertEquals(JsonNull, missing["currentEpoch"] ?: JsonNull)
        assertEquals(2, missing["bootstrapEpoch"]!!.jsonPrimitive.int)
        assertEquals(1, missing["lostEpoch"]!!.jsonPrimitive.int)
        assertEquals(HttpStatusCode.Conflict, client.wrapFor(ben, ben.deviceId, 1).status, "epoch 1 is spent")

        val reborn = client.wrapFor(ben, ben.deviceId, 2)
        assertEquals(HttpStatusCode.Created, reborn.status)
        val stored = reborn.json()
        assertTrue(stored["bootstrap"]!!.jsonPrimitive.boolean)
        assertEquals(1, stored["lostEpoch"]!!.jsonPrimitive.int)
        assertEquals(2, store.heldEpoch(ben.householdId, ben.deviceId, BoardScopes.PRIVATE))
    }
}
