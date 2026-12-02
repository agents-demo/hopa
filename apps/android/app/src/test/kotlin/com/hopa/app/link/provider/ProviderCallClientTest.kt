package com.hopa.app.link.provider

import com.hopa.app.link.oauth.OAuthTokens
import com.hopa.catalog.registry.GrantStore
import com.hopa.contracts.turn.ProviderCallRequest
import com.hopa.stores.LinkedAccountStore
import com.hopa.stores.OAuthProvider
import com.hopa.stores.OAuthProviderStore
import com.hopa.stores.OAuthTokenStore
import com.hopa.stores.ProviderCallBudget
import com.hopa.stores.SecretStore
import java.io.File
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

class ProviderCallClientTest {
    private class FakeSecrets : SecretStore {
        val values = mutableMapOf<String, String>()

        override suspend fun get(alias: String): String = values[alias].orEmpty()

        override suspend fun set(alias: String, value: String) {
            values[alias] = value
        }

        override suspend fun clear(alias: String) {
            values.remove(alias)
        }

        override suspend fun present(alias: String): Boolean = values.containsKey(alias)
    }

    @TempDir
    lateinit var folder: File

    private lateinit var server: MockWebServer
    private lateinit var tokens: OAuthTokenStore
    private lateinit var accounts: LinkedAccountStore
    private lateinit var grants: GrantStore
    private val delays = mutableListOf<Long>()
    private val clock = 1_700_000_000_000L

    @BeforeEach
    fun setUp() {
        server = MockWebServer()
        server.start()
        val secrets = FakeSecrets()
        tokens = OAuthTokenStore(secrets)
        accounts = LinkedAccountStore(File(folder, "linked.json"), now = { clock })
        accounts.link("acme", "com.acme", listOf("read", "act"))
        grants = GrantStore(File(folder, "grants.json"), now = { clock })
        grants.grant("com.acme", listOf("read", "act"))
        runBlocking { tokens.save("acme", "a1", "r1") }
    }

    @AfterEach
    fun tearDown() {
        server.shutdown()
    }

    private fun client(
        allowSandbox: Boolean = true,
        budget: ProviderCallBudget = ProviderCallBudget(perTurn = 10, perDay = 10),
        refresh: suspend (OAuthProvider, String) -> OAuthTokens = { _, _ ->
            OAuthTokens("a2", "r2", 3_600)
        },
    ): ProviderCallClient {
        val base = server.url("/").toString().trimEnd('/')
        val bundled = """
            {"providers":[{"id":"acme","app":"com.acme",
             "authorizeUrl":"https://auth.example/a","tokenUrl":"https://auth.example/t",
             "clientId":"c1","scopes":["read","act"],
             "grantScopes":{"read":"read","act":"act"},
             "apiBase":"$base","sandbox":true,
             "operations":[
               {"id":"hotels.search","method":"GET","path":"/hotels","scope":"read",
                "requiredParams":["city"],"response":"json","requiredFields":["hotels"]},
               {"id":"orders.create","method":"POST","path":"/orders","scope":"act",
                "write":true,"response":"json","requiredFields":["id"]}
             ]}]}
        """.trimIndent()
        return ProviderCallClient(
            providers = OAuthProviderStore(bundled = bundled, allowFile = false),
            accounts = accounts,
            tokens = tokens,
            refreshToken = refresh,
            grants = { grants },
            allowSandbox = allowSandbox,
            sleep = { delays += it },
            budget = budget,
        )
    }

    private fun read(runId: String = "run-1"): ProviderCallRequest = ProviderCallRequest(
        provider = "acme",
        operation = "hotels.search",
        parameters = """{"city":"Tel Aviv"}""",
        runId = runId,
        step = 0,
    )

    @Test
    fun `a read injects the token and returns the bounded body`() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"hotels":[{"name":"A"}]}"""))

        val outcome = client().call(read(), approved = false)

        val request = server.takeRequest()
        assertEquals("GET", request.method)
        assertEquals("/hotels?city=Tel%20Aviv", request.path)
        assertEquals("Bearer a1", request.getHeader("Authorization"))
        assertNull(request.getHeader("Idempotency-Key"))
        assertEquals(200, outcome.status)
        assertEquals("read", outcome.scope)
        assertTrue(outcome.text.contains("hotels"))
        assertFalse(outcome.text.contains("a1"))
    }

    @Test
    fun `a 403 names the missing scope and never the token`() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(403))

        val error = runCatching { client().call(read(), approved = false) }.exceptionOrNull()

        assertTrue(error is IllegalStateException)
        assertTrue(error!!.message!!.contains("missing the 'read' scope"))
        assertFalse(error.message!!.contains("a1"))
    }

    @Test
    fun `a 401 refreshes once and keeps the rotated refresh token`() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(401))
        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"hotels":[]}"""))

        client().call(read(), approved = false)

        assertEquals("Bearer a1", server.takeRequest().getHeader("Authorization"))
        assertEquals("Bearer a2", server.takeRequest().getHeader("Authorization"))
        assertEquals("a2", tokens.access("acme"))
        assertEquals("r2", tokens.refresh("acme"))
    }

    @Test
    fun `a second 401 asks for a re-link`() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(401))
        server.enqueue(MockResponse().setResponseCode(401))

        val error = runCatching { client().call(read(), approved = false) }.exceptionOrNull()

        assertTrue(error!!.message!!.contains("link it again"))
    }

    @Test
    fun `a 429 waits the Retry-After value and retries once`() = runBlocking {
        server.enqueue(
            MockResponse().setResponseCode(429).setHeader("Retry-After", "1"),
        )
        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"hotels":[]}"""))

        val outcome = client().call(read(), approved = false)

        assertEquals(listOf(1_000L), delays)
        assertEquals(200, outcome.status)
        assertEquals(2, server.requestCount)
    }

    @Test
    fun `a write carries a stable idempotency key`() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"id":"o1"}"""))

        val outcome = client().call(
            ProviderCallRequest(
                provider = "acme",
                operation = "orders.create",
                parameters = """{"amount":"10","merchant":"Shop"}""",
                runId = "run-1",
                step = 2,
            ),
            approved = true,
        )

        val request = server.takeRequest()
        assertEquals("POST", request.method)
        assertEquals("/orders", request.path)
        assertEquals("run-1:2:acme:orders.create", request.getHeader("Idempotency-Key"))
        assertTrue(request.body.readUtf8().contains("\"amount\""))
        assertEquals("""{"id":"o1"}""", outcome.text)
    }

    @Test
    fun `an unapproved write never reaches the provider`() = runBlocking {
        val error = runCatching {
            client().call(
                ProviderCallRequest("acme", "orders.create", "{}", "run-1", 0),
                approved = false,
            )
        }.exceptionOrNull()

        assertTrue(error!!.message!!.contains("not approved"))
        assertEquals(0, server.requestCount)
    }

    @Test
    fun `an undeclared operation is refused before the network`() = runBlocking {
        val error = runCatching {
            client().resolve(ProviderCallRequest("acme", "orders.delete", "{}", "run-1", 0))
        }.exceptionOrNull()

        assertTrue(error is IllegalArgumentException)
        assertTrue(error!!.message!!.contains("does not declare"))
        assertEquals(0, server.requestCount)
    }

    @Test
    fun `a missing required parameter is refused before the network`() = runBlocking {
        val error = runCatching {
            client().resolve(
                ProviderCallRequest("acme", "hotels.search", "{}", "run-1", 0),
            )
        }.exceptionOrNull()

        assertTrue(error is IllegalArgumentException)
        assertTrue(error!!.message!!.contains("needs the parameter(s) city"))
        assertEquals(0, server.requestCount)
    }

    @Test
    fun `a release refuses a sandbox provider`() = runBlocking {
        val error = runCatching { client(allowSandbox = false).resolve(read()) }.exceptionOrNull()

        assertTrue(error is IllegalArgumentException)
        assertTrue(error!!.message!!.contains("sandbox provider"))
    }

    @Test
    fun `a changed response shape is a refusal`() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"results":[]}"""))

        val error = runCatching { client().call(read(), approved = false) }.exceptionOrNull()

        assertTrue(error!!.message!!.contains("no longer returns hotels"))
    }

    @Test
    fun `the turn cap stops the second call`() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"hotels":[]}"""))
        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"hotels":[]}"""))
        val budget = ProviderCallBudget(perTurn = 1, perDay = 10)

        client(budget = budget).call(read(), approved = false)
        val error = runCatching { client(budget = budget).call(read(), approved = false) }
            .exceptionOrNull()

        assertTrue(error!!.message!!.contains("limit for this turn"))
        assertEquals(1, server.requestCount)
    }
}
