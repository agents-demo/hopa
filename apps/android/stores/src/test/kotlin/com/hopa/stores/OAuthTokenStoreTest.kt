package com.hopa.stores

import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class OAuthTokenStoreTest {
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

    @Test
    fun `tokens are saved under provider aliases and cleared together`() = runBlocking {
        val secrets = FakeSecrets()
        val store = OAuthTokenStore(secrets)

        store.save("Google", "access-1", "refresh-1")

        assertEquals("access-1", store.access("google"))
        assertEquals("refresh-1", store.refresh("GOOGLE"))
        assertTrue(secrets.present("oauth:google:access"))
        assertTrue(secrets.present("oauth:google:refresh"))

        store.clear("google")

        assertFalse(secrets.present("oauth:google:access"))
        assertFalse(secrets.present("oauth:google:refresh"))
        assertEquals("", store.access("google"))
    }

    @Test
    fun `one provider does not clear another`() = runBlocking {
        val store = OAuthTokenStore(FakeSecrets())
        store.save("google", "a1", "r1")
        store.save("booking", "a2", "r2")

        store.clear("google")

        assertEquals("a2", store.access("booking"))
        assertEquals("r2", store.refresh("booking"))
    }
}
