package com.hopa.backend.pairing

import com.hopa.backend.crypto.KeyWrap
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
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.IOException
import java.util.Base64

/**
 * `POST /v1/session/exchange` against a loopback server: the first device
 * carries its real self-wrap, an existing device carries no wrap and waits for
 * the key, and every refusal is a stable code with every caller secret
 * scrubbed from the message.
 */
class ExchangeClientTest {
    private val privateKey = X25519Keys.generatePrivateKey()
    private val publicKeyBytes = X25519Keys.publicKeyBytes(privateKey)
    private val contentKey = KeyWrap.generateContentKey()
    private val selfWrap = KeyWrap.wrapForDevice(contentKey, publicKeyBytes, privateKey)
    private val publicKey = base64Url(publicKeyBytes)
    private val selfWrappedKey = base64Url(selfWrap)
    private val assertion = "eyJhbGciOiJFZERTQSJ9.eyJzdWIiOiJzdWJqZWN0LTEifQ.c2lnbmF0dXJl"

    @Test
    fun `first device exchange sends the real self wrap and returns a held account`() = runBlocking {
        withServer(MockResponse().setResponseCode(200).setBody(FIRST_DEVICE)) { server ->
            val result = client(server).exchange(
                assertion = assertion,
                platform = "android",
                name = "Pixel 8",
                publicKey = publicKey,
                selfWrappedKey = selfWrappedKey,
                pushToken = "push-token-secret",
            )

            assertEquals("account-1", result.accountId)
            assertEquals("device-1", result.deviceId)
            assertEquals("group-1", result.groupId)
            assertEquals("access-token-secret", result.accessToken)
            assertEquals("refresh-token-secret", result.refreshToken)
            assertEquals("2026-12-30T10:15:00Z", result.expiresAt)
            assertTrue(result.provisioned)
            assertEquals(KeyState.HELD, result.keyState)
            assertEquals(60, selfWrap.size)
            assertEquals(32, publicKeyBytes.size)
            assertArrayEquals(contentKey, KeyWrap.unwrapByDevice(selfWrap, publicKeyBytes, privateKey))
            val signedIn = result.signedIn()
            assertEquals(result.accountId, signedIn.accountId)
            assertEquals(result.deviceId, signedIn.deviceId)
            assertEquals(result.groupId, signedIn.groupId)
            assertEquals(result.accessToken, signedIn.accessToken)
            assertEquals(result.refreshToken, signedIn.refreshToken)
            assertEquals(result.expiresAt, signedIn.expiresAt)
            assertTrue(result.toString().contains("accessToken=<redacted>"))
            assertTrue(result.toString().contains("refreshToken=<redacted>"))
            assertFalse(result.toString().contains("access-token-secret"))
            assertFalse(result.toString().contains("refresh-token-secret"))

            val request = server.takeRequest()
            assertEquals("POST", request.method)
            assertEquals("/v1/session/exchange", request.path)
            assertTrue(request.getHeader("Content-Type").orEmpty().startsWith("application/json"))
            val body = Json.parseToJsonElement(request.body.readUtf8()).jsonObject
            assertEquals(
                setOf("assertion", "platform", "name", "publicKey", "alg", "selfWrappedKey", "pushToken"),
                body.keys,
            )
            assertEquals(assertion, body.getValue("assertion").jsonPrimitive.content)
            assertEquals("android", body.getValue("platform").jsonPrimitive.content)
            assertEquals("Pixel 8", body.getValue("name").jsonPrimitive.content)
            assertEquals(publicKey, body.getValue("publicKey").jsonPrimitive.content)
            assertEquals("x25519", body.getValue("alg").jsonPrimitive.content)
            assertEquals(selfWrappedKey, body.getValue("selfWrappedKey").jsonPrimitive.content)
            assertEquals("push-token-secret", body.getValue("pushToken").jsonPrimitive.content)
        }
    }

    @Test
    fun `existing device exchange omits optional fields and returns waiting`() = runBlocking {
        withServer(MockResponse().setResponseCode(200).setBody(EXISTING_DEVICE)) { server ->
            val result = client(server).exchange(
                assertion = assertion,
                platform = "digitalmate-server",
                name = "DigitalMate server",
                publicKey = publicKey,
            )

            assertEquals("account-1", result.accountId)
            assertEquals("device-2", result.deviceId)
            assertEquals("group-1", result.groupId)
            assertEquals("access-token-2", result.accessToken)
            assertEquals("refresh-token-2", result.refreshToken)
            assertEquals("2026-12-30T10:30:00Z", result.expiresAt)
            assertFalse(result.provisioned)
            assertEquals(KeyState.WAITING, result.keyState)

            val request = server.takeRequest()
            assertEquals("POST", request.method)
            assertEquals("/v1/session/exchange", request.path)
            val raw = request.body.readUtf8()
            val body = Json.parseToJsonElement(raw).jsonObject
            assertEquals(setOf("assertion", "platform", "name", "publicKey", "alg"), body.keys)
            assertEquals("x25519", body.getValue("alg").jsonPrimitive.content)
            assertEquals("digitalmate-server", body.getValue("platform").jsonPrimitive.content)
            assertFalse(raw.contains("selfWrappedKey"))
            assertFalse(raw.contains("pushToken"))
        }
    }

    @Test
    fun `each exchange refusal maps to its stable code and retryable flag`() = runBlocking {
        val cases = listOf(
            Case(400, """{"code":"E_SCHEMA","message":"invalid request","retryable":false}""", "E_SCHEMA", false),
            Case(401, """{"code":"E_AUTH","message":"authentication failed"}""", "E_AUTH", false),
            Case(404, """{"code":"E_AUTH_MODE","message":"sign-in disabled"}""", "E_AUTH_MODE", false),
            Case(
                409,
                """{"code":"E_FIRST_DEVICE","message":"first device must be android"}""",
                "E_FIRST_DEVICE",
                false,
            ),
            Case(429, """{"code":"E_RATE","message":"too many attempts","retryable":true}""", "E_RATE", true),
            Case(413, """{"code":"E_SCHEMA","message":"request body is too large"}""", "E_SCHEMA", false),
            Case(503, """{"code":"E_UNAVAILABLE","message":"temporarily unavailable"}""", "E_UNAVAILABLE", true),
        )
        val server = MockWebServer()
        cases.forEach { server.enqueue(MockResponse().setResponseCode(it.status).setBody(it.body)) }
        server.start()
        try {
            cases.forEach { case ->
                val failure = exchangeFailure {
                    client(server).exchange(
                        assertion = assertion,
                        platform = "android",
                        name = "Pixel 8",
                        publicKey = publicKey,
                        selfWrappedKey = selfWrappedKey,
                    )
                }
                assertEquals(case.code, failure.code, "code for ${case.status}")
                assertEquals(case.status, failure.status, "status for ${case.status}")
                assertEquals(case.retryable, failure.retryable, "retryable for ${case.status}")
                assertTrue(failure.message.orEmpty().contains(case.code))
            }
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `a 429 without a retryable field is still retryable`() = runBlocking {
        withServer(
            MockResponse().setResponseCode(429).setBody("""{"code":"E_RATE","message":"too many attempts"}"""),
        ) { server ->
            val failure = exchangeFailure {
                client(server).exchange(assertion, "android", "Pixel 8", publicKey, selfWrappedKey = selfWrappedKey)
            }

            assertEquals("E_RATE", failure.code)
            assertEquals(429, failure.status)
            assertTrue(failure.retryable)
        }
    }

    @Test
    fun `exchange errors scrub every caller secret and never echo the body`() = runBlocking {
        val pushToken = "push-token-secret"
        val echoed = listOf(assertion, selfWrappedKey, publicKey, pushToken).joinToString(" ")
        withServer(
            MockResponse().setResponseCode(400).setBody("""{"code":"E_SCHEMA","message":"bad $echoed"}"""),
        ) { server ->
            val failure = exchangeFailure {
                client(server).exchange(
                    assertion = assertion,
                    platform = "android",
                    name = "Pixel 8",
                    publicKey = publicKey,
                    selfWrappedKey = selfWrappedKey,
                    pushToken = pushToken,
                )
            }
            val message = failure.message.orEmpty()

            assertEquals("E_SCHEMA", failure.code)
            assertTrue(message.contains("<redacted>"))
            listOf(assertion, selfWrappedKey, publicKey, pushToken).forEach { secret ->
                assertFalse(message.contains(secret), "message leaked caller secret")
            }
        }
    }

    @Test
    fun `malformed or incomplete success bodies are schema failures without echoing the body`() = runBlocking {
        val bodies = listOf(
            "not json",
            """[{"accessToken":"leaked-access-token","refreshToken":"r"}]""",
            """{"accountId":"account-1","accessToken":"leaked-access-token"}""",
            exchangeJson(keyState = null),
            exchangeJson(keyState = "\"unknown\""),
            exchangeJson(keyState = "\"HELD\""),
            exchangeJson(provisioned = "\"true\""),
            exchangeJson(accountId = ""),
            exchangeJson(accessToken = ""),
            exchangeJson(provisioned = null),
            exchangeJson(keyState = "null"),
        )
        val server = MockWebServer()
        bodies.forEach { server.enqueue(MockResponse().setResponseCode(200).setBody(it)) }
        server.start()
        try {
            bodies.forEachIndexed { index, _ ->
                val failure = exchangeFailure {
                    client(server).exchange(assertion, "android", "Pixel 8", publicKey, selfWrappedKey = selfWrappedKey)
                }
                assertEquals("E_SCHEMA", failure.code, "code for body $index")
                assertEquals(200, failure.status, "status for body $index")
                assertFalse(failure.retryable, "retryable for body $index")
                assertFalse(failure.message.orEmpty().contains("leaked-access-token"))
                assertFalse(failure.message.orEmpty().contains("access-token-secret"))
            }
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `a non-JSON error body falls back by status`() = runBlocking {
        val cases = listOf(
            Triple(400, "E_SCHEMA", false),
            Triple(401, "E_AUTH", false),
            Triple(404, "E_AUTH_MODE", false),
            Triple(409, "E_FIRST_DEVICE", false),
            Triple(413, "E_SCHEMA", false),
            Triple(418, "E_SCHEMA", false),
            Triple(429, "E_RATE", true),
            Triple(503, "E_UNAVAILABLE", true),
        )
        val server = MockWebServer()
        cases.forEach { case ->
            server.enqueue(
                MockResponse().setResponseCode(case.first)
                    .setBody("plain failure $assertion raw-body-secret"),
            )
        }
        server.start()
        try {
            cases.forEach { case ->
                val failure = exchangeFailure {
                    client(server).exchange(
                        assertion = assertion,
                        platform = "android",
                        name = "Pixel 8",
                        publicKey = publicKey,
                        selfWrappedKey = selfWrappedKey,
                    )
                }
                val message = failure.message.orEmpty()

                assertEquals(case.second, failure.code, "code for ${case.first}")
                assertEquals(case.first, failure.status, "status for ${case.first}")
                assertEquals(case.third, failure.retryable, "retryable for ${case.first}")
                assertEquals("exchange refused: ${case.second}", message)
                assertFalse(message.contains("raw-body-secret"))
                assertFalse(message.contains("plain failure"))
                assertFalse(message.contains(assertion))
            }
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `a non-JSON 503 is unavailable and retryable`() = runBlocking {
        withServer(MockResponse().setResponseCode(503).setBody("plain failure")) { server ->
            val failure = exchangeFailure {
                client(server).exchange(assertion, "android", "Pixel 8", publicKey, selfWrappedKey = selfWrappedKey)
            }

            assertEquals("E_UNAVAILABLE", failure.code)
            assertEquals(503, failure.status)
            assertTrue(failure.retryable)
            assertEquals("exchange refused: E_UNAVAILABLE", failure.message)
        }
    }

    @Test
    fun `invalid or blank server codes fall back by status`() = runBlocking {
        val cases = listOf(
            Case(400, """{"code":"","message":"bad"}""", "E_SCHEMA", false),
            Case(409, """{"code":"e_first_device","message":"bad"}""", "E_FIRST_DEVICE", false),
            Case(503, """{"code":"bad-code","message":"bad"}""", "E_UNAVAILABLE", true),
            Case(503, """{"code":"E${"A".repeat(64)}","message":"bad"}""", "E_UNAVAILABLE", true),
        )
        val server = MockWebServer()
        cases.forEach { server.enqueue(MockResponse().setResponseCode(it.status).setBody(it.body)) }
        server.start()
        try {
            cases.forEach { case ->
                val failure = exchangeFailure {
                    client(server).exchange(assertion, "android", "Pixel 8", publicKey, selfWrappedKey = selfWrappedKey)
                }
                assertEquals(case.code, failure.code, "code for status ${case.status}")
                assertEquals(case.status, failure.status)
                assertEquals(case.retryable, failure.retryable)
                assertEquals("exchange refused: ${case.code}", failure.message)
            }
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `server retryable false overrides the 429 and 5xx default`() = runBlocking {
        val cases = listOf(
            Case(429, """{"code":"E_RATE","message":"slow down","retryable":false}""", "E_RATE", false),
            Case(503, """{"code":"E_UNAVAILABLE","message":"down","retryable":false}""", "E_UNAVAILABLE", false),
        )
        val server = MockWebServer()
        cases.forEach { server.enqueue(MockResponse().setResponseCode(it.status).setBody(it.body)) }
        server.start()
        try {
            cases.forEach { case ->
                val failure = exchangeFailure {
                    client(server).exchange(assertion, "android", "Pixel 8", publicKey, selfWrappedKey = selfWrappedKey)
                }
                assertEquals(case.code, failure.code)
                assertFalse(failure.retryable, "retryable for ${case.status}")
            }
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `scrubbing replaces the longest secret first and ignores blank secrets`() = runBlocking {
        val longSecret = "longer-secret-value"
        val shortSecret = "longer"
        withServer(
            MockResponse().setResponseCode(400)
                .setBody("""{"code":"E_SCHEMA","message":"echo $longSecret and value"}"""),
        ) { server ->
            val failure = exchangeFailure {
                client(server).exchange(
                    assertion = shortSecret,
                    platform = "android",
                    name = "Pixel 8",
                    publicKey = longSecret,
                )
            }

            assertEquals("exchange refused: E_SCHEMA echo <redacted> and value", failure.message)
            assertFalse(failure.message.orEmpty().contains(longSecret))
            assertFalse(failure.message.orEmpty().contains(shortSecret))
        }
        withServer(
            MockResponse().setResponseCode(400)
                .setBody("""{"code":"E_SCHEMA","message":"bad value"}"""),
        ) { server ->
            val failure = exchangeFailure {
                client(server).exchange(
                    assertion = "",
                    platform = "android",
                    name = "Pixel 8",
                    publicKey = "",
                    selfWrappedKey = "",
                    pushToken = "",
                )
            }

            assertEquals("exchange refused: E_SCHEMA bad value", failure.message)
            assertFalse(failure.message.orEmpty().contains("<redacted>"))
        }
    }

    @Test
    fun `an unreachable server is unavailable and retryable`() = runBlocking {
        val server = MockWebServer().apply { start() }
        val url = "http://${server.hostName}:${server.port}"
        server.shutdown()

        val failure = exchangeFailure {
            ExchangeClient(url, OkHttpClient()).exchange(
                assertion = assertion,
                platform = "android",
                name = "Pixel 8",
                publicKey = publicKey,
                selfWrappedKey = selfWrappedKey,
            )
        }
        val message = failure.message.orEmpty()

        assertEquals("E_UNAVAILABLE", failure.code)
        assertEquals(0, failure.status)
        assertTrue(failure.retryable)
        assertNotNull(failure.cause)
        assertTrue(failure.cause is IOException)
        listOf(assertion, selfWrappedKey, publicKey).forEach { secret ->
            assertFalse(message.contains(secret))
            assertFalse(failure.cause?.message.orEmpty().contains(secret))
        }
    }

    private fun client(server: MockWebServer) =
        ExchangeClient("http://${server.hostName}:${server.port}", OkHttpClient())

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

    private suspend fun exchangeFailure(block: suspend () -> ExchangedAccount): ExchangeException {
        try {
            block()
        } catch (error: ExchangeException) {
            return error
        }
        throw AssertionError("expected ExchangeException")
    }

    private fun base64Url(bytes: ByteArray): String = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)

    private fun exchangeJson(
        accountId: String = "a",
        deviceId: String = "d",
        accessToken: String = "a",
        expiresAt: String = "x",
        provisioned: String? = "true",
        keyState: String? = "\"held\"",
    ): String {
        val state = if (keyState == null) "" else ""","keyState":$keyState"""
        val provision = if (provisioned == null) "" else ""","provisioned":$provisioned"""
        return """{"accountId":"$accountId","deviceId":"$deviceId","groupId":"g",""" +
            """"accessToken":"$accessToken","refreshToken":"r","expiresAt":"$expiresAt"""" +
            "$provision$state}"
    }

    private data class Case(val status: Int, val body: String, val code: String, val retryable: Boolean)

    private companion object {
        val FIRST_DEVICE = """
            {"accountId":"account-1","deviceId":"device-1","groupId":"group-1",
             "accessToken":"access-token-secret","refreshToken":"refresh-token-secret",
             "expiresAt":"2026-12-30T10:15:00Z","provisioned":true,"keyState":"held"}
        """.trimIndent()

        val EXISTING_DEVICE = """
            {"accountId":"account-1","deviceId":"device-2","groupId":"group-1",
             "accessToken":"access-token-2","refreshToken":"refresh-token-2",
             "expiresAt":"2026-12-30T10:30:00Z","provisioned":false,"keyState":"waiting"}
        """.trimIndent()
    }
}
