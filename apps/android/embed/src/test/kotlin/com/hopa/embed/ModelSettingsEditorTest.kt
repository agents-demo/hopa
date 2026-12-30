package com.hopa.embed

import com.hopa.stores.AppSettings
import com.hopa.stores.SettingsRepository
import java.io.IOException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ModelSettingsEditorTest {
    private class FakeSettingsRepository(initial: AppSettings = AppSettings()) : SettingsRepository {
        private val state = MutableStateFlow(initial)
        var modelKeyValue: String = ""
        var dropModelKey: Boolean = false
        private var bridgeTokenValue: String = ""
        private var bridgeRefreshValue: String = ""
        private var accessTokenValue: String = ""
        private var refreshTokenValue: String = ""
        private var privateKeyValue: String = ""
        private var contentKeyValue: String = ""

        override val settings: Flow<AppSettings> = state

        fun current(): AppSettings = state.value

        override suspend fun update(transform: (AppSettings) -> AppSettings) {
            state.value = transform(state.value)
        }

        override suspend fun modelKey(): String = modelKeyValue

        override suspend fun hasModelKey(): Boolean = modelKeyValue.isNotBlank()

        override suspend fun setModelKey(value: String) {
            if (!dropModelKey) modelKeyValue = value
        }

        override suspend fun bridgeToken(): String = bridgeTokenValue

        override suspend fun setBridgeToken(value: String) {
            bridgeTokenValue = value
        }

        override suspend fun bridgeRefresh(): String = bridgeRefreshValue

        override suspend fun setBridgeRefresh(value: String) {
            bridgeRefreshValue = value
        }

        override suspend fun backendAccessToken(): String = accessTokenValue

        override suspend fun setBackendAccessToken(value: String) {
            accessTokenValue = value
        }

        override suspend fun backendRefreshToken(): String = refreshTokenValue

        override suspend fun setBackendRefreshToken(value: String) {
            refreshTokenValue = value
        }

        override suspend fun backendPrivateKey(): String = privateKeyValue

        override suspend fun setBackendPrivateKey(value: String) {
            privateKeyValue = value
        }

        override suspend fun backendContentKey(): String = contentKeyValue

        override suspend fun setBackendContentKey(value: String) {
            contentKeyValue = value
        }

        override suspend fun clearBackend() {
            accessTokenValue = ""
            refreshTokenValue = ""
            privateKeyValue = ""
            contentKeyValue = ""
        }
    }

    private val settings = FakeSettingsRepository()
    private val editor = ModelSettingsEditor(settings)

    private fun save(
        provider: String = "stub",
        endpoint: String = "https://api.deepseek.com/v1",
        model: String = "deepseek-v4-flash",
        key: String = "",
    ): String? = runBlocking {
        editor.save(provider = provider, endpoint = endpoint, model = model, key = key)
    }

    @Test
    fun `a key turns the demo provider into a cloud provider`() {
        val notice = save(key = "sk-test")

        assertEquals("openai", settings.current().provider)
        assertEquals("sk-test", settings.modelKeyValue)
        assertTrue(notice!!.contains("openai"))
    }

    @Test
    fun `a lan endpoint with a key becomes the lan provider`() {
        save(endpoint = "http://192.168.1.5:11434/v1", key = "sk-test")

        assertEquals("lan", settings.current().provider)
    }

    @Test
    fun `blank key keeps the saved key and updates the rest`() {
        val repo = FakeSettingsRepository(
            AppSettings(
                provider = "openai",
                endpoint = "https://old.example.com/v1",
                model = "old-model",
            ),
        )
        repo.modelKeyValue = "sk-keep"

        val notice = runBlocking {
            ModelSettingsEditor(repo).save(
                provider = "openai",
                endpoint = "https://new.example.com/v1",
                model = "new-model",
                key = "",
            )
        }

        assertEquals("sk-keep", repo.modelKeyValue)
        assertEquals("https://new.example.com/v1", repo.current().endpoint)
        assertEquals("new-model", repo.current().model)
        assertEquals("openai", repo.current().provider)
        assertEquals(null, notice)
    }

    @Test
    fun `a key that never reaches the keystore fails the save`() {
        settings.dropModelKey = true

        assertThrows(IOException::class.java) {
            save(key = "sk-test")
        }
    }

    @Test
    fun `snapshot reports saved key without exposing the stored value`() {
        settings.modelKeyValue = "sk-secret-value"

        val snapshot = runBlocking { editor.snapshot() }

        assertTrue(snapshot.keySaved)
        assertEquals("stub", snapshot.provider)
        assertFalse(snapshot.toString().contains("sk-secret-value"))
    }

    @Test
    fun `selecting a local model keeps the on-device provider and model id`() {
        runBlocking { editor.useLocalModel("gemma4-e2b") }

        assertEquals("on-device", settings.current().provider)
        assertEquals("gemma4-e2b", settings.current().activeModelId)
        assertEquals("on-device", runBlocking { editor.snapshot() }.provider)
    }

    @Test
    fun `saving on-device settings does not turn them into a key provider`() {
        val notice = save(
            provider = "on-device",
            endpoint = "https://api.example.com/v1",
            model = "test-model",
            key = "",
        )

        assertEquals("on-device", settings.current().provider)
        assertEquals(null, notice)
    }

    @Test
    fun `accepting a licence stores the exact id and hash key`() {
        runBlocking { editor.acceptLicence("gemma4-e2b:abc123") }

        assertEquals(
            setOf("gemma4-e2b:abc123"),
            runBlocking { editor.snapshot() }.acceptedLicences,
        )
    }
}
