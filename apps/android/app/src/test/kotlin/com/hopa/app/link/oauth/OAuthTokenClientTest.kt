package com.hopa.app.link.oauth

import com.hopa.stores.OAuthProvider
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test

class OAuthTokenClientTest {
    private lateinit var server: MockWebServer
    private lateinit var provider: OAuthProvider

    @BeforeEach
    fun start() {
        server = MockWebServer()
        server.start()
        provider = OAuthProvider(
            id = "example",
            app = "com.example.app",
            authorizeUrl = server.url("/authorize").toString(),
            tokenUrl = server.url("/token").toString(),
            revokeUrl = server.url("/revoke").toString(),
            clientId = "client-1",
            scopes = listOf("read"),
        )
    }

    @AfterEach
    fun stop() {
        server.shutdown()
    }

    @Test
    fun `exchange sends the verifier and parses the tokens`() = runBlocking {
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody("""{"access_token":"a1","refresh_token":"r1","expires_in":3600}"""),
        )

        val tokens = OAuthTokenClient().exchange(provider, "code-1", "verifier-1")

        assertEquals("a1", tokens.access)
        assertEquals("r1", tokens.refresh)
        assertEquals(3600L, tokens.expiresInSeconds)
        val request = server.takeRequest()
        assertEquals("/token", request.path)
        val body = request.body.readUtf8()
        assertTrue(body.contains("code_verifier=verifier-1"))
        assertTrue(body.contains("grant_type=authorization_code"))
        assertTrue(body.contains("code=code-1"))
    }

    @Test
    fun `refresh sends the refresh token`() = runBlocking {
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody("""{"access_token":"a2","refresh_token":"r2"}"""),
        )

        val tokens = OAuthTokenClient().refresh(provider, "r1")

        assertEquals("a2", tokens.access)
        val body = server.takeRequest().body.readUtf8()
        assertTrue(body.contains("grant_type=refresh_token"))
        assertTrue(body.contains("refresh_token=r1"))
    }

    @Test
    fun `a refusal carries the status and no token`() = runBlocking {
        server.enqueue(
            MockResponse()
                .setResponseCode(400)
                .setBody("""{"error":"invalid_grant","access_token":"should-not-leak"}"""),
        )

        val error = assertThrows(OAuthException::class.java) {
            runBlocking { OAuthTokenClient().exchange(provider, "bad", "v") }
        }

        assertEquals(400, error.status)
        assertTrue(error.message!!.contains("invalid_grant"))
        assertFalse(error.message!!.contains("should-not-leak"))
    }

    @Test
    fun `revoke posts the token`() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(200).setBody("{}"))

        OAuthTokenClient().revoke(provider, "a1")

        val body = server.takeRequest().body.readUtf8()
        assertTrue(body.contains("token=a1"))
        assertTrue(body.contains("client_id=client-1"))
    }
}
