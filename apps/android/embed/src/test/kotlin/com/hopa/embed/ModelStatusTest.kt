package com.hopa.embed

import com.hopa.stores.AppSettings
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class ModelStatusTest {
    @Test
    fun `default settings have no model key so they are missing`() {
        assertEquals(
            ModelState.MISSING,
            ModelStatus.resolve(AppSettings(), key = "", keySaved = false),
        )
    }

    @Test
    fun `a saved key that cannot be read is invalid`() {
        assertEquals(
            ModelState.INVALID,
            ModelStatus.resolve(AppSettings(), key = "", keySaved = true),
        )
    }

    @Test
    fun `no key with a cloud provider is missing`() {
        val settings = AppSettings(
            provider = "openai",
            endpoint = "https://api.example.com/v1",
            model = "test-model",
        )

        assertEquals(
            ModelState.MISSING,
            ModelStatus.resolve(settings, key = "", keySaved = false),
        )
    }

    @Test
    fun `a readable key with provider endpoint and model is ready`() {
        val settings = AppSettings(
            provider = "openai",
            endpoint = "https://api.example.com/v1",
            model = "test-model",
        )

        assertEquals(
            ModelState.READY,
            ModelStatus.resolve(settings, key = "sk-test", keySaved = true),
        )
    }

    @Test
    fun `a readable key with a LAN endpoint is ready`() {
        val settings = AppSettings(
            provider = "lan",
            endpoint = "http://192.168.1.5:11434/v1",
            model = "test-model",
        )

        assertEquals(
            ModelState.READY,
            ModelStatus.resolve(settings, key = "sk-test", keySaved = true),
        )
    }

    @Test
    fun `missing provider is invalid when a key is saved`() {
        val settings = AppSettings(
            provider = "",
            endpoint = "https://api.example.com/v1",
            model = "test-model",
        )

        assertEquals(
            ModelState.INVALID,
            ModelStatus.resolve(settings, key = "sk-test", keySaved = true),
        )
    }

    @Test
    fun `missing endpoint is invalid when a key is saved`() {
        val settings = AppSettings(
            provider = "openai",
            endpoint = "",
            model = "test-model",
        )

        assertEquals(
            ModelState.INVALID,
            ModelStatus.resolve(settings, key = "sk-test", keySaved = true),
        )
    }

    @Test
    fun `missing model is invalid when a key is saved`() {
        val settings = AppSettings(
            provider = "openai",
            endpoint = "https://api.example.com/v1",
            model = "",
        )

        assertEquals(
            ModelState.INVALID,
            ModelStatus.resolve(settings, key = "sk-test", keySaved = true),
        )
    }

    @Test
    fun `a malformed endpoint is invalid when a key is saved`() {
        val settings = AppSettings(
            provider = "openai",
            endpoint = "not a url",
            model = "test-model",
        )

        assertEquals(
            ModelState.INVALID,
            ModelStatus.resolve(settings, key = "sk-test", keySaved = true),
        )
    }

    @Test
    fun `an on-device provider is ready when a model file is installed`() {
        val settings = AppSettings(
            provider = "on-device",
            endpoint = "https://api.example.com/v1",
            model = "test-model",
        )

        assertEquals(
            ModelState.READY,
            ModelStatus.resolve(
                settings,
                key = "",
                keySaved = false,
                localModelReady = true,
            ),
        )
        assertEquals(
            ModelState.READY,
            ModelStatus.resolve(
                settings,
                key = "sk-test",
                keySaved = true,
                localModelReady = true,
            ),
        )
    }

    @Test
    fun `an on-device provider without a model file is missing`() {
        val settings = AppSettings(
            provider = "on-device",
            endpoint = "https://api.example.com/v1",
            model = "test-model",
        )

        assertEquals(
            ModelState.MISSING,
            ModelStatus.resolve(
                settings,
                key = "sk-test",
                keySaved = true,
                localModelReady = false,
            ),
        )
        assertEquals(
            ModelState.MISSING,
            ModelStatus.resolve(
                settings,
                key = "",
                keySaved = false,
                localModelReady = false,
            ),
        )
    }
}
