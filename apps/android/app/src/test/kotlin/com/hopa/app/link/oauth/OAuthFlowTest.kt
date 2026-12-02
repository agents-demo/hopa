package com.hopa.app.link.oauth

import com.hopa.stores.LinkedAccountStore
import com.hopa.stores.OAuthProviderStore
import com.hopa.stores.OAuthTokenStore
import com.hopa.stores.SecretStore
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

class OAuthFlowTest {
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

    private var clock = 1_700_000_000_000L
    private val secrets = FakeSecrets()
    private val tokens = OAuthTokenStore(secrets)
    private val accounts by lazy {
        LinkedAccountStore(File(folder, "linked.json"), now = { clock })
    }
    private val revoked = mutableListOf<String>()

    private fun flow(): OAuthFlow {
        val providers = OAuthProviderStore(File(folder, "providers.json")).also {
            File(folder, "providers.json").writeText(
                """
                {"providers":[
                  {"id":"example","app":"com.example.app",
                   "authorizeUrl":"https://auth.example/a","tokenUrl":"https://auth.example/t",
                   "revokeUrl":"https://auth.example/r","clientId":"c1",
                   "scopes":["read","write"],"grantScopes":{"read":"read","write":"act"}}
                ]}
                """.trimIndent(),
            )
        }
        return OAuthFlow(
            providers = providers,
            accounts = accounts,
            tokens = tokens,
            exchange = { _, _, _ -> OAuthTokens("a1", "r1", 3600) },
            revoke = { _, token -> revoked += token },
            now = { clock },
        )
    }

    private fun stateOf(url: String): String =
        Regex("(?:^|[?&])state=([^&]+)").find(url)!!.groupValues[1]

    @Test
    fun `a completed flow links the account and stores the token`() = runBlocking {
        val flow = flow()
        val url = flow.start("example")!!
        val state = stateOf(url)

        val result = flow.complete("hopa://oauth?code=c1&state=$state")

        val linked = result as OAuthResult.Linked
        assertEquals("example", linked.account.provider)
        assertEquals(listOf("read", "act"), linked.account.scopes)
        assertTrue(accounts.may("example", "act"))
        assertEquals("a1", tokens.access("example"))
        assertEquals("r1", tokens.refresh("example"))
    }

    @Test
    fun `a state that was never issued is refused`() = runBlocking {
        val flow = flow()
        flow.start("example")

        val result = flow.complete("hopa://oauth?code=c1&state=wrong")

        assertTrue(result is OAuthResult.Failed)
        assertFalse(accounts.may("example", "read"))
        assertEquals("", tokens.access("example"))
    }

    @Test
    fun `a provider error does not link`() = runBlocking {
        val flow = flow()
        val url = flow.start("example")!!
        val state = stateOf(url)

        val result = flow.complete("hopa://oauth?error=access_denied&state=$state")

        assertTrue(result is OAuthResult.Failed)
        assertFalse(accounts.may("example", "read"))
    }

    @Test
    fun `an expired token means no access`() = runBlocking {
        val flow = flow()
        val url = flow.start("example")!!
        flow.complete("hopa://oauth?code=c1&state=${stateOf(url)}")

        clock += 3_600_001

        assertFalse(accounts.may("example", "read"))
    }

    @Test
    fun `unlink revokes the token and the account`() = runBlocking {
        val flow = flow()
        val url = flow.start("example")!!
        flow.complete("hopa://oauth?code=c1&state=${stateOf(url)}")

        flow.unlink("example")

        assertFalse(accounts.may("example", "read"))
        assertEquals("", tokens.access("example"))
        assertEquals(listOf("a1"), revoked)
    }

    @Test
    fun `an unknown provider has no start URL`() {
        assertTrue(flow().start("missing") == null)
    }
}
