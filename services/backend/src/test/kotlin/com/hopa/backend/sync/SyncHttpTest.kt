package com.hopa.backend.sync

import com.hopa.backend.ServerConfig
import com.hopa.backend.auth.AuthPort
import com.hopa.backend.auth.DeviceIdentity
import com.hopa.backend.harness.MapAuth
import com.hopa.backend.log.EventLog
import com.hopa.backend.module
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
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import kotlinx.serialization.json.put
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** `POST /v1/sync/ops` and `GET /v1/sync/ops` with the in-memory store. */
class SyncHttpTest {
    private val events = mutableListOf<String>()

    private fun household(members: Int = 2): List<DeviceIdentity> {
        val householdId = UUID.randomUUID().toString()
        return (1..members).map {
            DeviceIdentity(UUID.randomUUID().toString(), householdId, UUID.randomUUID().toString())
        }
    }

    private fun config(
        group: List<DeviceIdentity>,
        auth: AuthPort = MapAuth(group.associateBy { "tok-${it.deviceId}" }),
    ) = ServerConfig(
        version = "0.1.0",
        auth = auth,
        syncStore = InMemorySyncStore(clock = { CREATED_AT }),
        log = EventLog { name, fields -> events += "$name $fields" },
    )

    private fun op(
        opId: String = UUID.randomUUID().toString(),
        kind: String = SyncService.KIND_TURN_APPEND,
        threadId: String = "c-1",
        turnId: String? = "m-" + UUID.randomUUID(),
        ct: ByteArray = ByteArray(40) { 7 },
        clientAt: Long = CLIENT_AT,
    ): JsonObject = buildJsonObject {
        put("opId", opId)
        put("kind", kind)
        put("threadId", threadId)
        if (turnId != null) put("turnId", turnId)
        put("ct", Base64.getEncoder().encodeToString(ct))
        put("clientAt", clientAt)
    }

    private fun batch(vararg ops: JsonObject): String =
        buildJsonObject { put("ops", JsonArray(ops.toList())) }.toString()

    /** The same op with a fresh ciphertext, as a client's next pass reseals it. */
    private fun reseal(op: JsonObject): JsonObject = buildJsonObject {
        for ((field, value) in op) {
            if (field == "ct") {
                val body = Base64.getDecoder().decode(value.jsonPrimitive.content)
                put(field, Base64.getEncoder().encodeToString(body + byteArrayOf(0x5a)))
            } else {
                put(field, value)
            }
        }
    }

    private suspend fun HttpClient.push(device: DeviceIdentity?, body: String): HttpResponse =
        post("/v1/sync/ops") {
            if (device != null) header("Authorization", "Bearer tok-${device.deviceId}")
            contentType(ContentType.Application.Json)
            setBody(body)
        }

    private suspend fun HttpClient.pull(device: DeviceIdentity?, query: String = ""): HttpResponse =
        get("/v1/sync/ops$query") {
            if (device != null) header("Authorization", "Bearer tok-${device.deviceId}")
        }

    private suspend fun HttpResponse.json(): JsonObject = Json.parseToJsonElement(bodyAsText()).jsonObject

    private suspend fun HttpResponse.code(): String = json()["code"]!!.jsonPrimitive.content

    private suspend fun HttpResponse.seqs(): List<Long> =
        json()["accepted"]!!.jsonArray.map { it.jsonObject["seq"]!!.jsonPrimitive.long }

    @Test
    fun `push acks two ops with consecutive seqs and the head`() = testApplication {
        val group = household()
        application { module(config(group)) }

        val response = client.push(group[0], batch(op(), op()))

        assertEquals(HttpStatusCode.OK, response.status)
        val body = response.json()
        assertEquals(listOf(1L, 2L), response.seqs())
        assertEquals(2L, body["head"]!!.jsonPrimitive.long)
        assertFalse(body["accepted"]!!.jsonArray.first().jsonObject["duplicate"]!!.jsonPrimitive.boolean)
    }

    @Test
    fun `a replayed batch is all duplicates and the head does not move`() = testApplication {
        val group = household()
        application { module(config(group)) }
        val sent = listOf(op(), op())
        client.push(group[0], batch(*sent.toTypedArray()))

        val replay = client.push(group[0], batch(*sent.toTypedArray()))

        assertEquals(HttpStatusCode.OK, replay.status)
        assertEquals(listOf(1L, 2L), replay.seqs())
        assertTrue(replay.json()["accepted"]!!.jsonArray.all { it.jsonObject["duplicate"]!!.jsonPrimitive.boolean })
        assertEquals(2L, replay.json()["head"]!!.jsonPrimitive.long)
        assertEquals(2, client.pull(group[0]).json()["ops"]!!.jsonArray.size)
    }

    @Test
    fun `a retried batch with freshly sealed bodies is all duplicates and the head does not move`() = testApplication {
        val group = household()
        application { module(config(group)) }
        val sent = listOf(op(), op())
        client.push(group[0], batch(*sent.toTypedArray()))

        // Every pass reseals the whole history: the same ops, new IVs.
        val resealed = sent.map(::reseal)
        val retry = client.push(group[0], batch(*resealed.toTypedArray()))

        assertEquals(HttpStatusCode.OK, retry.status)
        assertEquals(listOf(1L, 2L), retry.seqs())
        assertTrue(retry.json()["accepted"]!!.jsonArray.all { it.jsonObject["duplicate"]!!.jsonPrimitive.boolean })
        assertEquals(2L, retry.json()["head"]!!.jsonPrimitive.long)
        assertEquals(2, client.pull(group[0]).json()["ops"]!!.jsonArray.size)
    }

    @Test
    fun `pull pages the log with after and limit`() = testApplication {
        val group = household()
        val ana = group[0]
        application { module(config(group)) }
        val turnId = "m-" + UUID.randomUUID()
        val sent = listOf(op(turnId = turnId), op())
        client.push(ana, batch(*sent.toTypedArray()))

        val all = client.pull(ana, "?after=0")
        val page = client.pull(ana, "?after=0&limit=1")
        val second = client.pull(ana, "?after=1")

        assertEquals(HttpStatusCode.OK, all.status)
        val body = all.json()
        assertEquals(2, body["ops"]!!.jsonArray.size)
        assertFalse(body["hasMore"]!!.jsonPrimitive.boolean)
        assertEquals(2L, body["head"]!!.jsonPrimitive.long)
        val first = body["ops"]!!.jsonArray.first().jsonObject
        assertEquals(1L, first["seq"]!!.jsonPrimitive.long)
        assertEquals(sent[0]["opId"]!!.jsonPrimitive.content, first["opId"]!!.jsonPrimitive.content)
        assertEquals(SyncService.KIND_TURN_APPEND, first["kind"]!!.jsonPrimitive.content)
        assertEquals("c-1", first["threadId"]!!.jsonPrimitive.content)
        assertEquals(turnId, first["turnId"]!!.jsonPrimitive.content)
        assertEquals(ana.deviceId, first["fromDevice"]!!.jsonPrimitive.content)
        assertEquals(ana.memberId, first["memberId"]!!.jsonPrimitive.content)
        assertEquals(CLIENT_AT, first["clientAt"]!!.jsonPrimitive.long)
        assertTrue(first["at"]!!.jsonPrimitive.content.endsWith("Z"))

        assertEquals(1, page.json()["ops"]!!.jsonArray.size)
        assertTrue(page.json()["hasMore"]!!.jsonPrimitive.boolean)
        assertEquals(listOf(2L), second.json()["ops"]!!.jsonArray.map { it.jsonObject["seq"]!!.jsonPrimitive.long })
    }

    @Test
    fun `a thread upsert carries no turn id`() = testApplication {
        val group = household()
        application { module(config(group)) }
        client.push(group[0], batch(op(kind = SyncService.KIND_THREAD_UPSERT, turnId = null)))

        val pulled = client.pull(group[0]).json()["ops"]!!.jsonArray.single().jsonObject

        assertEquals(SyncService.KIND_THREAD_UPSERT, pulled["kind"]!!.jsonPrimitive.content)
        assertNull(pulled["turnId"])
    }

    @Test
    fun `another household pulls its own empty log`() = testApplication {
        val home = household().first()
        val stranger = household().first()
        application { module(config(listOf(home, stranger))) }
        client.push(home, batch(op()))

        val pulled = client.pull(stranger, "?after=0")

        assertEquals(HttpStatusCode.OK, pulled.status)
        assertTrue(pulled.json()["ops"]!!.jsonArray.isEmpty())
        assertEquals(0L, pulled.json()["head"]!!.jsonPrimitive.long)
    }

    @Test
    fun `a second member of the household reads none of the first member's ops`() = testApplication {
        val (ana, ben) = household()
        application { module(config(listOf(ana, ben))) }
        client.push(ana, batch(op()))

        val pulled = client.pull(ben, "?after=0").json()

        assertTrue(pulled["ops"]!!.jsonArray.isEmpty())
        assertEquals(1L, pulled["head"]!!.jsonPrimitive.long, "the household head is shared, the log is not")
    }

    @Test
    fun `an unknown token is E_AUTH on both routes`() = testApplication {
        val group = household()
        application { module(config(group)) }
        val stranger = DeviceIdentity(UUID.randomUUID().toString(), group[0].householdId, group[0].memberId)

        for (device in listOf(null, stranger)) {
            val pushed = client.push(device, batch(op()))
            assertEquals(HttpStatusCode.Unauthorized, pushed.status)
            assertEquals("E_AUTH", pushed.code())
            val pulled = client.pull(device, "?after=0")
            assertEquals(HttpStatusCode.Unauthorized, pulled.status)
            assertEquals("E_AUTH", pulled.code())
        }
    }

    @Test
    fun `a revoked device token is E_AUTH on both routes`() = testApplication {
        val group = household()
        val auth = RevocableAuth(group.associateBy { "tok-${it.deviceId}" }.toMutableMap())
        application { module(config(group, auth)) }
        val device = group[0]
        assertEquals(HttpStatusCode.OK, client.push(device, batch(op())).status)

        auth.revoke("tok-${device.deviceId}")

        assertEquals(HttpStatusCode.Unauthorized, client.push(device, batch(op())).status)
        assertEquals(HttpStatusCode.Unauthorized, client.pull(device, "?after=0").status)
    }

    @Test
    fun `malformed pushes are E_SCHEMA and an oversized body is 413`() = testApplication {
        val group = household()
        application { module(config(group)) }
        val device = group[0]
        val good = op()
        val malformed = listOf(
            "{}",
            "not json",
            """{"ops":[]}""",
            batch(op(kind = "thread.delete")),
            batch(op(turnId = null)),
            buildJsonObject {
                put("opId", UUID.randomUUID().toString())
                put("kind", SyncService.KIND_TURN_APPEND)
                put("threadId", "c-1")
                put("turnId", "m-1")
                put("ct", "not base64")
                put("clientAt", CLIENT_AT)
            }.let { batch(it) },
        )
        for (body in malformed) {
            val response = client.push(device, body)
            assertEquals(HttpStatusCode.BadRequest, response.status, body)
            assertEquals("E_SCHEMA", response.code(), body)
        }
        val oversized = batch(
            buildJsonObject {
                put("opId", UUID.randomUUID().toString())
                put("kind", SyncService.KIND_TURN_APPEND)
                put("threadId", "c-1")
                put("turnId", "m-2")
                put("ct", Base64.getEncoder().encodeToString(ByteArray(300 * 1024)))
                put("clientAt", CLIENT_AT)
            },
        )
        val tooLarge = client.push(device, oversized)
        assertEquals(HttpStatusCode.PayloadTooLarge, tooLarge.status)
        assertEquals("E_SCHEMA", tooLarge.code())
        assertEquals(0L, client.pull(device).json()["head"]!!.jsonPrimitive.long)
        val accepted = client.push(device, batch(good)).json()["accepted"]!!.jsonArray.single().jsonObject
        assertEquals(good["opId"]!!.jsonPrimitive.content, accepted["opId"]!!.jsonPrimitive.content)
    }

    @Test
    fun `the stored body is exactly what was sent and no log line holds the plaintext`() = testApplication {
        val group = household()
        application { module(config(group)) }
        val plaintext = "goal: buy milk"
        val body = plaintext.toByteArray() + ByteArray(20) { 0x11 }

        client.push(group[0], batch(op(ct = body)))
        val pulled = client.pull(group[0], "?after=0").json()["ops"]!!.jsonArray.single().jsonObject
        val stored = Base64.getDecoder().decode(pulled["ct"]!!.jsonPrimitive.content)

        assertArrayEquals(body, stored)
        // An oversized body is refused by size alone: nothing of it is echoed.
        val refused = client.push(
            group[0],
            batch(op(turnId = "m-loud", ct = plaintext.toByteArray() + ByteArray(SyncService.MAX_OP_BYTES))),
        )
        assertEquals(HttpStatusCode.BadRequest, refused.status)
        assertFalse(refused.bodyAsText().contains(plaintext))
        assertTrue(events.none { it.contains(plaintext) }, events.toString())
    }

    private companion object {
        const val CLIENT_AT = 1_733_000_000_000L
        const val CREATED_AT = 1_733_000_600_000L
    }

    /** A token map that can forget a device, as a revocation does. */
    private class RevocableAuth(private val byToken: MutableMap<String, DeviceIdentity>) : AuthPort {
        override fun deviceFor(token: String): DeviceIdentity? = byToken[token]

        fun revoke(token: String) {
            byToken.remove(token)
        }
    }
}
