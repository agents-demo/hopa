package com.hopa.backend.crypto

import com.hopa.backend.pairing.X25519Keys
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.IOException
import java.util.Base64

/**
 * `GET`/`POST /v1/personal-key-wraps` against a loopback server with a real
 * X25519 + AES-GCM device wrap: a 404 `E_KEY` is the normal wait, a stored wrap
 * is 201, and no token or wrap ever reaches an error message or `toString`.
 */
class KeyWrapClientTest {
    private val senderPrivate = X25519Keys.generatePrivateKey()
    private val senderPublic = X25519Keys.publicKeyBytes(senderPrivate)
    private val recipientPrivate = X25519Keys.generatePrivateKey()
    private val recipientPublic = X25519Keys.publicKeyBytes(recipientPrivate)
    private val contentKey = KeyWrap.generateContentKey()
    private val wrapped = KeyWrap.wrapForDevice(contentKey, recipientPublic, senderPrivate)
    private val wrappedUrl = base64Url(wrapped)
    private val wrappedStandard = Base64.getEncoder().encodeToString(wrapped)
    private val senderPublicUrl = base64Url(senderPublic)
    private val token = "access-token-secret"

    @Test
    fun `read parses a stored wrap with its optional wrapper fields`() = runBlocking {
        val body = """{"deviceId":"device-1","wrappedKey":"$wrappedUrl",""" +
            """"wrappedAt":"2026-12-30T10:00:00Z","wrapperDeviceId":"sender-1",""" +
            """"wrapperPublicKey":"$senderPublicUrl"}"""
        withServer(MockResponse().setResponseCode(200).setBody(body)) { server ->
            val wrap = client(server).read(token)

            assertNotNull(wrap)
            assertEquals("device-1", wrap!!.deviceId)
            assertArrayEquals(wrapped, wrap.wrappedKey)
            assertEquals(60, wrap.wrappedKey.size)
            assertEquals("2026-12-30T10:00:00Z", wrap.wrappedAt)
            assertEquals("sender-1", wrap.wrapperDeviceId)
            assertArrayEquals(senderPublic, wrap.wrapperPublicKey)
            assertArrayEquals(contentKey, KeyWrap.unwrapByDevice(wrap.wrappedKey, senderPublic, recipientPrivate))

            assertTrue(wrap.toString().contains("wrappedKey=<redacted>"))
            assertFalse(wrap.toString().contains(wrappedUrl))
            assertFalse(wrap.toString().contains(wrappedStandard))

            val request = server.takeRequest()
            assertEquals("GET", request.method)
            assertEquals("/v1/personal-key-wraps", request.path)
            assertEquals("Bearer $token", request.getHeader("Authorization"))
        }
    }

    @Test
    fun `read parses a standard base64 wrap and absent optional fields`() = runBlocking {
        val body = """{"deviceId":"device-1","wrappedKey":"$wrappedStandard",""" +
            """"wrappedAt":"2026-12-30T10:00:00Z"}"""
        withServer(MockResponse().setResponseCode(200).setBody(body)) { server ->
            val wrap = client(server).read(token)

            assertNotNull(wrap)
            assertArrayEquals(wrapped, wrap!!.wrappedKey)
            assertNull(wrap.wrapperDeviceId)
            assertNull(wrap.wrapperPublicKey)
        }
    }

    @Test
    fun `read decodes a standard base64 value with plus and slash`() = runBlocking {
        val bytes = ByteArray(60) { index ->
            when (index % 6) {
                0 -> 0xFB.toByte()
                1 -> 0xEF.toByte()
                2 -> 0xBE.toByte()
                else -> 0xFF.toByte()
            }
        }
        val encoded = Base64.getEncoder().encodeToString(bytes)
        assertTrue(encoded.contains('+'))
        assertTrue(encoded.contains('/'))
        val body = """{"deviceId":"device-1","wrappedKey":"$encoded",""" +
            """"wrappedAt":"2026-12-30T10:00:00Z","wrapperPublicKey":"""" +
            Base64.getEncoder().encodeToString(ByteArray(32) { 0xFF.toByte() }) + """"}"""
        withServer(MockResponse().setResponseCode(200).setBody(body)) { server ->
            val wrap = client(server).read(token)

            assertNotNull(wrap)
            assertArrayEquals(bytes, wrap!!.wrappedKey)
            assertArrayEquals(ByteArray(32) { 0xFF.toByte() }, wrap.wrapperPublicKey)
        }
    }

    @Test
    fun `parsed wraps compare by value and differ by key bytes`() = runBlocking {
        val body = """{"deviceId":"device-1","wrappedKey":"$wrappedUrl",""" +
            """"wrappedAt":"2026-12-30T10:00:00Z","wrapperDeviceId":"sender-1",""" +
            """"wrapperPublicKey":"$senderPublicUrl"}"""
        val flipped = wrapped.copyOf().also { it[0] = (it[0].toInt() xor 1).toByte() }
        val flippedBody = """{"deviceId":"device-1","wrappedKey":"${base64Url(flipped)}",""" +
            """"wrappedAt":"2026-12-30T10:00:00Z","wrapperDeviceId":"sender-1",""" +
            """"wrapperPublicKey":"$senderPublicUrl"}"""
        val server = MockWebServer()
        server.enqueue(MockResponse().setResponseCode(200).setBody(body))
        server.enqueue(MockResponse().setResponseCode(200).setBody(body))
        server.enqueue(MockResponse().setResponseCode(200).setBody(flippedBody))
        server.start()
        try {
            val first = client(server).read(token)
            val second = client(server).read(token)
            val third = client(server).read(token)

            assertNotNull(first)
            assertEquals(first, second)
            assertEquals(first.hashCode(), second.hashCode())
            assertNotEquals(first, third)
            assertNotEquals(first, first!!.copy(wrapperPublicKey = null))
            assertEquals(first, first.copy(wrappedKey = wrapped.copyOf()))
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `read throws when E_KEY comes with a non-404 status`() = runBlocking {
        withServer(
            MockResponse().setResponseCode(400)
                .setBody("""{"code":"E_KEY","message":"this device holds no personal key wrap"}"""),
        ) { server ->
            val failure = readFailure(server, token)

            assertEquals("E_KEY", failure.code)
            assertEquals(400, failure.status)
            assertFalse(failure.retryable)
        }
    }

    @Test
    fun `invalid or blank server codes fall back by status`() = runBlocking {
        val cases = listOf(
            Case(401, """{"code":"","message":"bad"}""", "E_AUTH", false),
            Case(503, """{"code":"E-bad","message":"bad"}""", "E_UNAVAILABLE", true),
            Case(400, """{"code":"E${"A".repeat(64)}","message":"bad"}""", "E_SCHEMA", false),
        )
        val server = MockWebServer()
        cases.forEach { server.enqueue(MockResponse().setResponseCode(it.status).setBody(it.body)) }
        server.start()
        try {
            cases.forEach { case ->
                val failure = readFailure(server, token)
                assertEquals(case.code, failure.code, "code for status ${case.status}")
                assertEquals(case.status, failure.status)
                assertEquals(case.retryable, failure.retryable)
                assertEquals("key wrap refused: ${case.code}", failure.message)
            }
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `invalid server code falls back on store too`() = runBlocking {
        withServer(
            MockResponse().setResponseCode(409).setBody("""{"code":"bad code","message":"bad"}"""),
        ) { server ->
            val failure = storeFailure(server, "target-device", wrapped)

            assertEquals("E_SCHEMA", failure.code)
            assertEquals(409, failure.status)
            assertFalse(failure.retryable)
            assertEquals("key wrap refused: E_SCHEMA", failure.message)
        }
    }

    @Test
    fun `server retryable false overrides the 429 and 5xx default in read and store`() = runBlocking {
        val server = MockWebServer()
        server.enqueue(
            MockResponse().setResponseCode(429)
                .setBody("""{"code":"E_RATE","message":"slow down","retryable":false}"""),
        )
        server.enqueue(
            MockResponse().setResponseCode(503)
                .setBody("""{"code":"E_UNAVAILABLE","message":"down","retryable":false}"""),
        )
        server.enqueue(
            MockResponse().setResponseCode(429)
                .setBody("""{"code":"E_RATE","message":"slow down","retryable":false}"""),
        )
        server.enqueue(
            MockResponse().setResponseCode(503)
                .setBody("""{"code":"E_UNAVAILABLE","message":"down","retryable":false}"""),
        )
        server.start()
        try {
            val readRate = readFailure(server, token)
            val readDown = readFailure(server, token)
            val storeRate = storeFailure(server, "target-device", wrapped)
            val storeDown = storeFailure(server, "target-device", wrapped)

            assertEquals("E_RATE", readRate.code)
            assertFalse(readRate.retryable)
            assertEquals("E_UNAVAILABLE", readDown.code)
            assertFalse(readDown.retryable)
            assertEquals("E_RATE", storeRate.code)
            assertFalse(storeRate.retryable)
            assertEquals("E_UNAVAILABLE", storeDown.code)
            assertFalse(storeDown.retryable)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `read returns null when the device has no wrap yet`() = runBlocking {
        withServer(
            MockResponse().setResponseCode(404)
                .setBody("""{"code":"E_KEY","message":"this device holds no personal key wrap"}"""),
        ) { server ->
            assertNull(client(server).read(token))
        }
    }

    @Test
    fun `read maps each refusal to its stable code and retryable flag`() = runBlocking {
        val cases = listOf(
            Case(400, """{"code":"E_SCHEMA","message":"bad request"}""", "E_SCHEMA", false),
            Case(401, """{"code":"E_AUTH","message":"unknown or expired token"}""", "E_AUTH", false),
            Case(404, """{"code":"E_TENANT","message":"not this account's personal space"}""", "E_TENANT", false),
            Case(413, """{"code":"E_SCHEMA","message":"body is too large"}""", "E_SCHEMA", false),
            Case(429, """{"code":"E_RATE","message":"too many attempts","retryable":true}""", "E_RATE", true),
            Case(503, """{"code":"E_UNAVAILABLE","message":"temporarily unavailable"}""", "E_UNAVAILABLE", true),
        )
        val server = MockWebServer()
        cases.forEach { server.enqueue(MockResponse().setResponseCode(it.status).setBody(it.body)) }
        server.start()
        try {
            cases.forEach { case ->
                val failure = readFailure(server, token)
                assertEquals(case.code, failure.code, "code for ${case.status}")
                assertEquals(case.status, failure.status, "status for ${case.status}")
                assertEquals(case.retryable, failure.retryable, "retryable for ${case.status}")
            }
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `read maps a 503 without a body to retryable unavailable`() = runBlocking {
        withServer(MockResponse().setResponseCode(503).setBody("plain failure")) { server ->
            val failure = readFailure(server, token)

            assertEquals("E_UNAVAILABLE", failure.code)
            assertEquals(503, failure.status)
            assertTrue(failure.retryable)
            assertFalse(failure.message.orEmpty().contains("plain failure"))
        }
    }

    @Test
    fun `read failures scrub the access token`() = runBlocking {
        withServer(
            MockResponse().setResponseCode(401)
                .setBody("""{"code":"E_AUTH","message":"bad token $token"}"""),
        ) { server ->
            val failure = readFailure(server, token)

            assertEquals("E_AUTH", failure.code)
            assertTrue(failure.message.orEmpty().contains("<redacted>"))
            assertFalse(failure.message.orEmpty().contains(token))
        }
    }

    @Test
    fun `malformed or incomplete read bodies are schema failures without echoing secrets`() = runBlocking {
        val short = base64Url(ByteArray(59))
        val long = base64Url(ByteArray(61))
        val shortKey = base64Url(ByteArray(31))
        val bodies = listOf(
            "not json",
            """[{"deviceId":"device-1"}]""",
            """{"wrappedKey":"$wrappedUrl","wrappedAt":"2026-12-30T10:00:00Z"}""",
            """{"deviceId":"","wrappedKey":"$wrappedUrl","wrappedAt":"2026-12-30T10:00:00Z"}""",
            """{"deviceId":"device-1","wrappedKey":"$wrappedUrl"}""",
            """{"deviceId":"device-1","wrappedKey":"$wrappedUrl","wrappedAt":""}""",
            """{"deviceId":"device-1","wrappedKey":"%%%","wrappedAt":"2026-12-30T10:00:00Z"}""",
            """{"deviceId":"device-1","wrappedKey":"$short","wrappedAt":"2026-12-30T10:00:00Z"}""",
            """{"deviceId":"device-1","wrappedKey":"$long","wrappedAt":"2026-12-30T10:00:00Z"}""",
            """{"deviceId":"device-1","wrappedKey":"$wrappedUrl","wrappedAt":"2026-12-30T10:00:00Z",""" +
                """"wrapperPublicKey":"$shortKey"}""",
            """{"deviceId":"device-1","wrappedKey":"$wrappedUrl","wrappedAt":"2026-12-30T10:00:00Z",""" +
                """"wrapperPublicKey":"%%%"}""",
            """{"deviceId":1,"wrappedKey":"$wrappedUrl","wrappedAt":"2026-12-30T10:00:00Z"}""",
            """{"deviceId":"device-1","wrappedKey":"$wrappedUrl","wrappedAt":"2026-12-30T10:00:00Z",""" +
                """"wrapperDeviceId":""}""",
            """{"deviceId":"device-1","wrappedKey":123,"wrappedAt":"2026-12-30T10:00:00Z",""" +
                """"leaked":"leaked-body-secret"}""",
        )
        val server = MockWebServer()
        bodies.forEach { server.enqueue(MockResponse().setResponseCode(200).setBody(it)) }
        server.start()
        try {
            bodies.forEachIndexed { index, _ ->
                val failure = readFailure(server, token)
                assertEquals("E_SCHEMA", failure.code, "code for body $index")
                assertEquals(200, failure.status, "status for body $index")
                assertFalse(failure.retryable, "retryable for body $index")
                assertFalse(failure.message.orEmpty().contains(token))
                assertFalse(failure.message.orEmpty().contains(wrappedUrl))
                assertFalse(failure.message.orEmpty().contains(wrappedStandard))
                assertFalse(failure.message.orEmpty().contains("leaked-body-secret"))
            }
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `read on an unreachable server is unavailable and retryable`() = runBlocking {
        val server = MockWebServer().apply { start() }
        val url = "http://${server.hostName}:${server.port}"
        server.shutdown()

        val failure = readFailureUrl(url, token)

        assertEquals("E_UNAVAILABLE", failure.code)
        assertEquals(0, failure.status)
        assertTrue(failure.retryable)
        assertNotNull(failure.cause)
        assertTrue(failure.cause is IOException)
        assertFalse(failure.message.orEmpty().contains(token))
        assertFalse(failure.cause?.message.orEmpty().contains(token))
    }

    @Test
    fun `store posts the bearer and a base64url sixty byte wrap and parses 201`() = runBlocking {
        withServer(
            MockResponse().setResponseCode(201)
                .setBody("""{"deviceId":"target-device","wrapperDeviceId":"sender-device"}"""),
        ) { server ->
            val stored = client(server).store(token, "target-device", wrapped)

            assertEquals("target-device", stored.deviceId)
            assertEquals("sender-device", stored.wrapperDeviceId)
            assertTrue(stored.toString().contains("deviceId=target-device"))
            assertFalse(stored.toString().contains(token))
            assertFalse(stored.toString().contains(wrappedUrl))

            val request = server.takeRequest()
            assertEquals("POST", request.method)
            assertEquals("/v1/personal-key-wraps", request.path)
            assertEquals("Bearer $token", request.getHeader("Authorization"))
            assertTrue(request.getHeader("Content-Type").orEmpty().startsWith("application/json"))
            val body = Json.parseToJsonElement(request.body.readUtf8()).jsonObject
            assertEquals(setOf("deviceId", "wrappedKey"), body.keys)
            assertEquals("target-device", body.getValue("deviceId").jsonPrimitive.content)
            val encoded = body.getValue("wrappedKey").jsonPrimitive.content
            assertEquals(wrappedUrl, encoded)
            assertFalse(encoded.contains('+'))
            assertFalse(encoded.contains('/'))
            assertFalse(encoded.contains('='))
            assertArrayEquals(wrapped, Base64.getUrlDecoder().decode(encoded))
        }
    }

    @Test
    fun `store accepts any 2xx and parses the stored wrap`() = runBlocking {
        withServer(
            MockResponse().setResponseCode(200).setBody("""{"deviceId":"target-device"}"""),
        ) { server ->
            val stored = client(server).store(token, "target-device", wrapped)

            assertEquals("target-device", stored.deviceId)
            assertNull(stored.wrapperDeviceId)
        }
    }

    @Test
    fun `store rejects a key that is not sixty bytes before touching the network`() = runBlocking {
        val server = MockWebServer().apply { start() }
        try {
            val client = client(server)
            listOf(0, 59, 61, 76).forEach { size ->
                val bad = ByteArray(size) { 0x42 }
                var failure: IllegalArgumentException? = null
                try {
                    client.store(token, "target-device", bad)
                } catch (error: IllegalArgumentException) {
                    failure = error
                }
                assertNotNull(failure, "size $size")
                assertEquals("wrappedKey must be 60 bytes", failure!!.message)
                if (size > 0) {
                    val encoded = Base64.getEncoder().encodeToString(bad)
                    assertFalse(failure.message.orEmpty().contains(encoded))
                }
            }
            assertEquals(0, server.requestCount)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `store maps each refusal to its stable code and retryable flag`() = runBlocking {
        val cases = listOf(
            Case(400, """{"code":"E_SCHEMA","message":"deviceId must be a uuid"}""", "E_SCHEMA", false),
            Case(401, """{"code":"E_AUTH","message":"unknown or expired token"}""", "E_AUTH", false),
            Case(404, """{"code":"E_TENANT","message":"no such device in this personal space"}""", "E_TENANT", false),
            Case(413, """{"code":"E_SCHEMA","message":"body is too large"}""", "E_SCHEMA", false),
            Case(429, """{"code":"E_RATE","message":"too many attempts","retryable":true}""", "E_RATE", true),
            Case(500, """{"code":"E_UNAVAILABLE","message":"internal error"}""", "E_UNAVAILABLE", true),
        )
        val server = MockWebServer()
        cases.forEach { server.enqueue(MockResponse().setResponseCode(it.status).setBody(it.body)) }
        server.start()
        try {
            cases.forEach { case ->
                val failure = storeFailure(server, "target-device", wrapped)
                assertEquals(case.code, failure.code, "code for ${case.status}")
                assertEquals(case.status, failure.status, "status for ${case.status}")
                assertEquals(case.retryable, failure.retryable, "retryable for ${case.status}")
            }
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `store failures scrub the access token and the wrapped key`() = runBlocking {
        val echoed = "$token $wrappedUrl $wrappedStandard"
        withServer(
            MockResponse().setResponseCode(400).setBody("""{"code":"E_SCHEMA","message":"bad $echoed"}"""),
        ) { server ->
            val failure = storeFailure(server, "target-device", wrapped)
            val message = failure.message.orEmpty()

            assertEquals("E_SCHEMA", failure.code)
            assertTrue(message.contains("<redacted>"))
            listOf(token, wrappedUrl, wrappedStandard).forEach { secret ->
                assertFalse(message.contains(secret), "message leaked secret")
            }
        }
    }

    @Test
    fun `store maps a non-JSON error body to a generic schema failure`() = runBlocking {
        withServer(
            MockResponse().setResponseCode(400).setBody("plain failure $token $wrappedUrl raw-body-secret"),
        ) { server ->
            val failure = storeFailure(server, "target-device", wrapped)
            val message = failure.message.orEmpty()

            assertEquals("E_SCHEMA", failure.code)
            assertEquals(400, failure.status)
            assertFalse(failure.retryable)
            assertFalse(message.contains(token))
            assertFalse(message.contains(wrappedUrl))
            assertFalse(message.contains("raw-body-secret"))
            assertFalse(message.contains("plain failure"))
        }
    }

    @Test
    fun `malformed or incomplete stored bodies are schema failures without echoing secrets`() = runBlocking {
        val bodies = listOf(
            "not json",
            """[{"deviceId":"target-device"}]""",
            """{"wrapperDeviceId":"sender-device"}""",
            """{"deviceId":""}""",
            """{"deviceId":123}""",
            """{"deviceId":"target-device","wrapperDeviceId":123}""",
            """{"deviceId":"target-device","wrapperDeviceId":""}""",
            """{"deviceId":"target-device","wrapperDeviceId":[]}""",
        )
        val server = MockWebServer()
        bodies.forEach { server.enqueue(MockResponse().setResponseCode(201).setBody(it)) }
        server.start()
        try {
            bodies.forEachIndexed { index, _ ->
                val failure = storeFailure(server, "target-device", wrapped)
                assertEquals("E_SCHEMA", failure.code, "code for body $index")
                assertEquals(201, failure.status, "status for body $index")
                assertFalse(failure.retryable, "retryable for body $index")
                assertFalse(failure.message.orEmpty().contains(token))
                assertFalse(failure.message.orEmpty().contains(wrappedUrl))
                assertFalse(failure.message.orEmpty().contains("leaked-body-secret"))
            }
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `store on an unreachable server is unavailable and retryable`() = runBlocking {
        val server = MockWebServer().apply { start() }
        val url = "http://${server.hostName}:${server.port}"
        server.shutdown()

        val failure = storeFailureUrl(url, "target-device", wrapped)

        assertEquals("E_UNAVAILABLE", failure.code)
        assertEquals(0, failure.status)
        assertTrue(failure.retryable)
        assertNotNull(failure.cause)
        assertTrue(failure.cause is IOException)
        assertFalse(failure.message.orEmpty().contains(token))
        assertFalse(failure.message.orEmpty().contains(wrappedUrl))
        assertFalse(failure.cause?.message.orEmpty().contains(token))
        assertFalse(failure.cause?.message.orEmpty().contains(wrappedUrl))
    }

    private fun client(server: MockWebServer) = client(serverUrl(server))

    private fun client(url: String) = KeyWrapClient(url, OkHttpClient())

    private fun serverUrl(server: MockWebServer) = "http://${server.hostName}:${server.port}"

    private suspend fun withServer(response: MockResponse, block: suspend (MockWebServer) -> Unit) {
        val server = MockWebServer()
        server.enqueue(response)
        server.start()
        try {
            block(server)
        } finally {
            server.shutdown()
        }
    }

    private suspend fun readFailure(server: MockWebServer, accessToken: String): KeyWrapException =
        readFailureUrl(serverUrl(server), accessToken)

    private suspend fun readFailureUrl(url: String, accessToken: String): KeyWrapException {
        try {
            client(url).read(accessToken)
        } catch (error: KeyWrapException) {
            return error
        }
        throw AssertionError("expected KeyWrapException")
    }

    private suspend fun storeFailure(server: MockWebServer, deviceId: String, key: ByteArray): KeyWrapException =
        storeFailureUrl(serverUrl(server), deviceId, key)

    private suspend fun storeFailureUrl(url: String, deviceId: String, key: ByteArray): KeyWrapException {
        try {
            client(url).store(token, deviceId, key)
        } catch (error: KeyWrapException) {
            return error
        }
        throw AssertionError("expected KeyWrapException")
    }

    private fun base64Url(bytes: ByteArray): String = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)

    private data class Case(val status: Int, val body: String, val code: String, val retryable: Boolean)
}
