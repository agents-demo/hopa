package com.hopa.backend.http

import com.hopa.backend.ServerConfig
import com.hopa.backend.auth.DeviceIdentity
import com.hopa.backend.files.FILE_MAX_BYTES
import com.hopa.backend.files.FILE_TTL_MS
import com.hopa.backend.harness.FakeDevice
import com.hopa.backend.harness.MapAuth
import com.hopa.backend.harness.PostgresHarness
import com.hopa.backend.harness.newDevice
import com.hopa.backend.harness.newHousehold
import com.hopa.backend.harness.seedHousehold
import com.hopa.backend.module
import com.hopa.backend.protocol.Envelope
import com.hopa.backend.store.PgBlobStore
import io.ktor.client.HttpClient
import io.ktor.client.plugins.websocket.WebSockets
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsBytes
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.server.testing.testApplication
import java.util.UUID
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import kotlinx.serialization.json.put
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** `POST /v1/files` and `GET /v1/files/{id}` on Postgres (B2). */
class FileRoutesTest {
    private val db = PostgresHarness.appDatabase()
    private val store = PgBlobStore(db)

    /** One household and one stranger household, each with an owner member and device. */
    private fun households(): Pair<DeviceIdentity, DeviceIdentity> {
        val home = newHousehold()
        val other = newHousehold()
        val homeMember = UUID.randomUUID().toString()
        val otherMember = UUID.randomUUID().toString()
        val homeDevice = newDevice()
        val otherDevice = newDevice()
        seedHousehold(db, home, homeDevice, homeMember)
        seedHousehold(db, other, otherDevice, otherMember)
        return DeviceIdentity(homeDevice, home, homeMember) to DeviceIdentity(otherDevice, other, otherMember)
    }

    private fun config(identities: List<DeviceIdentity>) = ServerConfig(
        version = "0.1.0",
        auth = MapAuth(identities.associateBy { "tok-${it.deviceId}" }),
        blobStore = store,
    )

    private suspend fun HttpClient.upload(
        token: String?,
        bytes: ByteArray,
        ct: ContentType = ContentType.Application.OctetStream,
    ): HttpResponse = post("/v1/files") {
        if (token != null) header(HttpHeaders.Authorization, "Bearer $token")
        contentType(ct)
        setBody(bytes)
    }

    private suspend fun HttpClient.download(token: String?, id: String): HttpResponse =
        get("/v1/files/$id") {
            if (token != null) header(HttpHeaders.Authorization, "Bearer $token")
        }

    private suspend fun HttpResponse.json(): JsonObject = Json.parseToJsonElement(bodyAsText()).jsonObject

    private suspend fun uploadId(client: HttpClient, identity: DeviceIdentity, bytes: ByteArray): String {
        val response = client.upload("tok-${identity.deviceId}", bytes)
        assertEquals(HttpStatusCode.OK, response.status)
        return response.json()["id"]!!.jsonPrimitive.content
    }

    @Test
    fun `a file uploads and downloads the same bytes`() = testApplication {
        val (home, _) = households()
        application { module(config(listOf(home))) }
        val payload = ByteArray(4096) { (it % 251).toByte() }

        val upload = client.upload("tok-${home.deviceId}", payload)
        assertEquals(HttpStatusCode.OK, upload.status)
        val body = upload.json()
        val id = body["id"]!!.jsonPrimitive.content
        assertTrue(body["expiresAt"]!!.jsonPrimitive.long > System.currentTimeMillis())

        val download = client.download("tok-${home.deviceId}", id)
        assertEquals(HttpStatusCode.OK, download.status)
        assertTrue(download.contentType()?.match(ContentType.Application.OctetStream) == true)
        assertEquals(payload.size.toString(), download.headers[HttpHeaders.ContentLength])
        assertArrayEquals(payload, download.bodyAsBytes())
    }

    @Test
    fun `every file route answers 401 without a token`() = testApplication {
        val (home, _) = households()
        application { module(config(listOf(home))) }

        val upload = client.upload(null, byteArrayOf(1))
        assertEquals(HttpStatusCode.Unauthorized, upload.status)
        assertEquals("E_AUTH", upload.json()["code"]!!.jsonPrimitive.content)

        val download = client.download(null, UUID.randomUUID().toString())
        assertEquals(HttpStatusCode.Unauthorized, download.status)
    }

    @Test
    fun `another household's file is 404`() = testApplication {
        val (home, other) = households()
        application { module(config(listOf(home, other))) }
        val id = uploadId(client, home, byteArrayOf(9, 8, 7))

        val download = client.download("tok-${other.deviceId}", id)

        assertEquals(HttpStatusCode.NotFound, download.status)
        assertEquals("E_TENANT", download.json()["code"]!!.jsonPrimitive.content)
    }

    @Test
    fun `an expired file is 404`() = testApplication {
        val (home, _) = households()
        application { module(config(listOf(home))) }
        val expired = store.put(
            home.householdId,
            home.memberId,
            byteArrayOf(1),
            System.currentTimeMillis() - 2 * FILE_TTL_MS,
        )

        val download = client.download("tok-${home.deviceId}", expired.id)

        assertEquals(HttpStatusCode.NotFound, download.status)
        assertEquals("E_TENANT", download.json()["code"]!!.jsonPrimitive.content)
    }

    @Test
    fun `a body over 25 MiB is 413`() = testApplication {
        val (home, _) = households()
        application { module(config(listOf(home))) }

        val response = client.upload("tok-${home.deviceId}", ByteArray(FILE_MAX_BYTES + 1))

        assertEquals(HttpStatusCode.PayloadTooLarge, response.status)
        assertEquals("E_SCHEMA", response.json()["code"]!!.jsonPrimitive.content)
    }

    @Test
    fun `a non-octet-stream body is 415`() = testApplication {
        val (home, _) = households()
        application { module(config(listOf(home))) }

        val response = client.upload("tok-${home.deviceId}", byteArrayOf(1), ContentType.Application.Json)

        assertEquals(HttpStatusCode.UnsupportedMediaType, response.status)
        assertEquals("E_SCHEMA", response.json()["code"]!!.jsonPrimitive.content)
    }

    @Test
    fun `a hello sweeps the household's expired blobs and the upload path still works`() = testApplication {
        val (home, _) = households()
        application { module(config(listOf(home))) }
        store.put(
            home.householdId,
            home.memberId,
            byteArrayOf(1),
            System.currentTimeMillis() - 2 * FILE_TTL_MS,
        )

        val http = createClient { install(WebSockets) }
        val phone = FakeDevice(home.deviceId, "tok-${home.deviceId}")
        phone.connect(http)
        phone.send(
            Envelope(
                v = 1,
                id = UUID.randomUUID().toString(),
                type = "device.hello",
                ts = 0,
                from = home.deviceId,
                body = buildJsonObject { put("platform", "android") },
            ),
        )
        phone.expect("device.hello.ack")

        // The expired row is already gone: the hello swept it, so nothing is left.
        assertEquals(0, store.sweepExpired(home.householdId, System.currentTimeMillis()))

        // The upload path is unaffected.
        val id = uploadId(client, home, byteArrayOf(4, 5, 6))
        val download = client.download("tok-${home.deviceId}", id)
        assertEquals(HttpStatusCode.OK, download.status)
        assertArrayEquals(byteArrayOf(4, 5, 6), download.bodyAsBytes())
    }
}
