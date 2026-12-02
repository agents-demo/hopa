package com.hopa.stores

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

class OAuthProviderStoreTest {
    @TempDir
    lateinit var folder: File

    private fun store(json: String): OAuthProviderStore {
        val file = File(folder, "providers.json")
        file.writeText(json)
        return OAuthProviderStore(file)
    }

    @Test
    fun `providers are read by id without case`() {
        val store = store(
            """
            {"version":1,"providers":[
              {"id":"Example","app":"com.example.app",
               "authorizeUrl":"https://a.example/auth","tokenUrl":"https://a.example/token",
               "clientId":"c1","scopes":["read"],"grantScopes":{"read":"read"}}
            ]}
            """.trimIndent(),
        )

        assertEquals(1, store.all().size)
        assertEquals("com.example.app", store.byId("example")!!.app)
        assertTrue(store.byId("example")!!.grantScopes.containsKey("read"))
    }

    @Test
    fun `a missing or broken file has no providers`() {
        val missing = OAuthProviderStore(File(folder, "missing.json"))
        assertTrue(missing.all().isEmpty())
        assertNull(missing.byId("any"))

        val broken = store("not json")
        assertTrue(broken.all().isEmpty())
    }

    @Test
    fun `a provider without an id is dropped`() {
        val store = store(
            """{"providers":[{"id":"","app":"x","authorizeUrl":"u","tokenUrl":"t","clientId":"c"}]}""",
        )

        assertTrue(store.all().isEmpty())
    }

    @Test
    fun `a release reads only the bundled providers`() {
        val file = File(folder, "providers.json")
        file.writeText(
            """
            {"providers":[
              {"id":"downloaded","app":"com.downloaded",
               "authorizeUrl":"u","tokenUrl":"t","clientId":"c"}
            ]}
            """.trimIndent(),
        )
        val bundled = """
            {"providers":[
              {"id":"shipped","app":"com.shipped",
               "authorizeUrl":"u","tokenUrl":"t","clientId":"c"}
            ]}
        """.trimIndent()

        val store = OAuthProviderStore(file = file, bundled = bundled, allowFile = false)

        assertEquals(listOf("shipped"), store.all().map { it.id })
    }

    @Test
    fun `a debug file may override a bundled provider`() {
        val file = File(folder, "providers.json")
        file.writeText(
            """
            {"providers":[
              {"id":"shipped","app":"com.debug",
               "authorizeUrl":"u","tokenUrl":"t","clientId":"c","sandbox":true}
            ]}
            """.trimIndent(),
        )
        val bundled = """
            {"providers":[
              {"id":"shipped","app":"com.shipped",
               "authorizeUrl":"u","tokenUrl":"t","clientId":"c"}
            ]}
        """.trimIndent()

        val store = OAuthProviderStore(file = file, bundled = bundled, allowFile = true)

        assertEquals("com.debug", store.byId("shipped")!!.app)
        assertTrue(store.byId("shipped")!!.sandbox)
    }
}
