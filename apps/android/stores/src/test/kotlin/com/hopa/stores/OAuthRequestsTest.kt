package com.hopa.stores

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class OAuthRequestsTest {
    private val provider = OAuthProvider(
        id = "example",
        app = "com.example.app",
        authorizeUrl = "https://auth.example/authorize",
        tokenUrl = "https://auth.example/token",
        revokeUrl = "https://auth.example/revoke",
        clientId = "client-1",
        redirectUri = "hopa://oauth",
        scopes = listOf("read", "write"),
    )

    @Test
    fun `the authorize URL carries PKCE and the redirect`() {
        val url = OAuthRequests.authorizeUrl(provider, "challenge-1", "state-1")

        assertTrue(url.contains("response_type=code"))
        assertTrue(url.contains("client_id=client-1"))
        assertTrue(url.contains("redirect_uri=hopa%3A%2F%2Foauth"))
        assertTrue(url.contains("scope=read+write"))
        assertTrue(url.contains("code_challenge=challenge-1"))
        assertTrue(url.contains("code_challenge_method=S256"))
        assertTrue(url.contains("state=state-1"))
    }

    @Test
    fun `an existing query is joined with an ampersand`() {
        val url = OAuthRequests.authorizeUrl(
            provider.copy(authorizeUrl = "https://auth.example/authorize?tenant=a"),
            "c",
            "s",
        )

        assertTrue(url.contains("?tenant=a&response_type=code"))
    }

    @Test
    fun `the code form carries the verifier and no secret`() {
        val form = OAuthRequests.codeForm(provider, "code-1", "verifier-1")

        assertEquals("authorization_code", form["grant_type"])
        assertEquals("client-1", form["client_id"])
        assertEquals("hopa://oauth", form["redirect_uri"])
        assertEquals("code-1", form["code"])
        assertEquals("verifier-1", form["code_verifier"])
        assertTrue(form.keys.none { it.contains("secret", ignoreCase = true) })
    }

    @Test
    fun `the refresh form names the refresh token`() {
        val form = OAuthRequests.refreshForm(provider, "refresh-1")

        assertEquals("refresh_token", form["grant_type"])
        assertEquals("refresh-1", form["refresh_token"])
        assertEquals("client-1", form["client_id"])
    }
}
