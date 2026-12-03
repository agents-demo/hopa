package com.hopa.backend.personal

import com.hopa.backend.ServerConfig
import com.hopa.backend.auth.DeviceIdentity
import com.hopa.backend.harness.MapAuth
import com.hopa.backend.harness.PostgresHarness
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
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** `GET|POST /v1/personal-key-wraps` (ADR-0034 §3.13, R28). */
class PersonalKeyWrapTest {
    private val db = PostgresHarness.appDatabase()
    private val store = PgPersonalKeyStore(db)

    private data class Device(val id: String, val publicKey: ByteArray, val identity: DeviceIdentity)

    private data class Fixture(val groupId: String, val memberId: String, val accountId: String, val devices: List<Device>)

    private fun account(): String {
        val id = UUID.randomUUID().toString()
        db.read { connection ->
            connection.prepareStatement(
                "insert into accounts(id, phone, password_hash, verified_at) values (?::uuid, ?, 'hash', now())",
            ).use {
                it.setString(1, id)
                it.setString(2, "+1555" + id.filter(Char::isDigit).padEnd(10, '0').take(10))
                it.executeUpdate()
            }
        }
        return id
    }

    /** A personal group, its owner member and [count] live devices with distinct keys. */
    private fun personal(count: Int = 2): Fixture {
        val accountId = account()
        val groupId = UUID.randomUUID().toString()
        val memberId = UUID.randomUUID().toString()
        val devices = (0 until count).map { index ->
            val deviceId = UUID.randomUUID().toString()
            val publicKey = ByteArray(32) { byte -> (index * 31 + byte + 1).toByte() }
            deviceId to publicKey
        }
        db.tenant(groupId) { connection ->
            connection.prepareStatement(
                "insert into groups(id, name, kind, owner_account_id) values (?::uuid, 'Me', 'personal', ?::uuid)",
            ).use {
                it.setString(1, groupId)
                it.setString(2, accountId)
                it.executeUpdate()
            }
            connection.prepareStatement(
                "insert into members(id, group_id, role, display_name, account_id) " +
                    "values (?::uuid, ?::uuid, 'owner', 'Me', ?::uuid)",
            ).use {
                it.setString(1, memberId)
                it.setString(2, groupId)
                it.setString(3, accountId)
                it.executeUpdate()
            }
            devices.forEach { (deviceId, publicKey) ->
                connection.prepareStatement(
                    "insert into devices(id, group_id, member_id, platform, name, public_key, alg) " +
                        "values (?::uuid, ?::uuid, ?::uuid, 'android', 'Pixel', ?, 'x25519')",
                ).use {
                    it.setString(1, deviceId)
                    it.setString(2, groupId)
                    it.setString(3, memberId)
                    it.setBytes(4, publicKey)
                    it.executeUpdate()
                }
            }
        }
        return Fixture(
            groupId,
            memberId,
            accountId,
            devices.map { (deviceId, publicKey) ->
                Device(deviceId, publicKey, DeviceIdentity(deviceId, groupId, memberId, accountId))
            },
        )
    }

    private fun config(vararg groups: List<Device>) = ServerConfig(
        version = "0.1.0",
        auth = MapAuth(
            groups.flatMap { it }
                .associate { device -> "tok-${device.id}" to device.identity },
        ),
        personalKeys = store,
    )

    private fun wrap(seed: Int = 7): ByteArray = ByteArray(60) { (it * 3 + seed).toByte() }

    private fun base64Url(bytes: ByteArray): String =
        Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)

    private suspend fun HttpClient.write(device: Device, target: String, wrapped: ByteArray): HttpResponse =
        post("/v1/personal-key-wraps") {
            header("Authorization", "Bearer tok-${device.id}")
            contentType(ContentType.Application.Json)
            setBody(
                """{"deviceId":"$target","wrappedKey":"${base64Url(wrapped)}"}""",
            )
        }

    private suspend fun HttpClient.read(device: Device): HttpResponse =
        get("/v1/personal-key-wraps") { header("Authorization", "Bearer tok-${device.id}") }

    private suspend fun HttpResponse.json(): JsonObject =
        Json.parseToJsonElement(bodyAsText()).jsonObject

    private fun JsonObject.code(): String = this["code"]!!.jsonPrimitive.content

    @Test
    fun `a device with no wrap answers 404`() = testApplication {
        val me = personal()
        application { module(config(me.devices)) }

        val response = client.read(me.devices[0])

        assertEquals(HttpStatusCode.NotFound, response.status)
        assertEquals("E_KEY", response.json().code())
    }

    @Test
    fun `the first device writes its wrap and reads it back`() = testApplication {
        val me = personal(count = 1)
        val device = me.devices.single()
        application { module(config(me.devices)) }

        val written = wrap()
        val created = client.write(device, device.id, written)
        assertEquals(HttpStatusCode.Created, created.status)
        assertEquals(device.id, created.json()["deviceId"]!!.jsonPrimitive.content)
        assertEquals(device.id, created.json()["wrapperDeviceId"]!!.jsonPrimitive.content)

        val read = client.read(device).json()
        assertEquals(device.id, read["deviceId"]!!.jsonPrimitive.content)
        assertArrayEquals(
            written,
            Base64.getUrlDecoder().decode(read["wrappedKey"]!!.jsonPrimitive.content),
        )
        assertEquals(device.id, read["wrapperDeviceId"]!!.jsonPrimitive.content)
        assertArrayEquals(
            device.publicKey,
            Base64.getUrlDecoder().decode(read["wrapperPublicKey"]!!.jsonPrimitive.content),
        )
        assertTrue(read["wrappedAt"]!!.jsonPrimitive.content.endsWith("Z"))
    }

    @Test
    fun `a holder wraps the key for another device in the same personal space`() = testApplication {
        val me = personal()
        val (phone, pc) = me.devices
        application { module(config(me.devices)) }

        val wrapped = wrap(seed = 11)
        assertEquals(HttpStatusCode.Created, client.write(phone, pc.id, wrapped).status)

        val read = client.read(pc).json()
        assertArrayEquals(
            wrapped,
            Base64.getUrlDecoder().decode(read["wrappedKey"]!!.jsonPrimitive.content),
        )
        assertEquals(phone.id, read["wrapperDeviceId"]!!.jsonPrimitive.content)
        assertArrayEquals(
            phone.publicKey,
            Base64.getUrlDecoder().decode(read["wrapperPublicKey"]!!.jsonPrimitive.content),
        )
    }

    @Test
    fun `a second write upserts the device's wrap`() = testApplication {
        val me = personal(count = 1)
        val device = me.devices.single()
        application { module(config(me.devices)) }

        val first = wrap(seed = 1)
        val second = wrap(seed = 2)
        assertEquals(HttpStatusCode.Created, client.write(device, device.id, first).status)
        assertEquals(HttpStatusCode.Created, client.write(device, device.id, second).status)

        val read = client.read(device).json()
        assertArrayEquals(
            second,
            Base64.getUrlDecoder().decode(read["wrappedKey"]!!.jsonPrimitive.content),
        )
    }

    @Test
    fun `a device outside the personal space is refused`() = testApplication {
        val me = personal()
        val other = personal(count = 1)
        application { module(config(me.devices, other.devices)) }

        val response = client.write(me.devices[0], other.devices.single().id, wrap())

        assertEquals(HttpStatusCode.NotFound, response.status)
        assertEquals("E_TENANT", response.json().code())
    }

    @Test
    fun `a shared group never holds a personal key`() = testApplication {
        val me = personal(count = 1)
        val shared = UUID.randomUUID().toString()
        val sharedDevice = Device(
            UUID.randomUUID().toString(),
            ByteArray(32) { 5 },
            DeviceIdentity(me.devices.single().id, shared, me.memberId, me.accountId),
        )
        application {
            module(
                ServerConfig(
                    version = "0.1.0",
                    auth = MapAuth(mapOf("tok-${sharedDevice.id}" to sharedDevice.identity)),
                    personalKeys = store,
                ),
            )
        }

        val written = client.write(sharedDevice, sharedDevice.id, wrap())
        assertEquals(HttpStatusCode.NotFound, written.status)
        assertEquals("E_TENANT", written.json().code())

        val read = client.read(sharedDevice)
        assertEquals(HttpStatusCode.NotFound, read.status)
        assertEquals("E_TENANT", read.json().code())
    }

    @Test
    fun `a malformed target or wrap is E_SCHEMA`() = testApplication {
        val me = personal(count = 1)
        val device = me.devices.single()
        application { module(config(me.devices)) }

        val badTarget = client.write(device, "not-a-uuid", wrap())
        assertEquals(HttpStatusCode.BadRequest, badTarget.status)
        assertEquals("E_SCHEMA", badTarget.json().code())

        val badWrap = client.write(device, device.id, ByteArray(10))
        assertEquals(HttpStatusCode.BadRequest, badWrap.status)
        assertEquals("E_SCHEMA", badWrap.json().code())
    }
}
