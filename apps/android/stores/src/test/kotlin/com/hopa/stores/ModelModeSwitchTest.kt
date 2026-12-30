package com.hopa.stores

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class ModelModeSwitchTest {
    private class FakeSettings(initial: AppSettings) : SettingsRepository {
        private val state = MutableStateFlow(initial)
        override val settings: Flow<AppSettings> = state
        val current: AppSettings get() = state.value
        var updates: Int = 0
            private set

        override suspend fun update(transform: (AppSettings) -> AppSettings) {
            updates++
            state.value = transform(state.value)
        }

        override suspend fun modelKey(): String = ""
        override suspend fun hasModelKey(): Boolean = false
        override suspend fun setModelKey(value: String) = Unit
        override suspend fun bridgeToken(): String = ""
        override suspend fun setBridgeToken(value: String) = Unit
        override suspend fun bridgeRefresh(): String = ""
        override suspend fun setBridgeRefresh(value: String) = Unit
        override suspend fun backendAccessToken(): String = ""
        override suspend fun setBackendAccessToken(value: String) = Unit
        override suspend fun backendRefreshToken(): String = ""
        override suspend fun setBackendRefreshToken(value: String) = Unit
        override suspend fun backendPrivateKey(): String = ""
        override suspend fun setBackendPrivateKey(value: String) = Unit
        override suspend fun backendContentKey(): String = ""
        override suspend fun setBackendContentKey(value: String) = Unit
        override suspend fun clearBackend() = Unit
    }

    @Test
    fun `offline switches Steps to graph and remembers the configured mode`() = runBlocking {
        val settings = FakeSettings(AppSettings(stepSource = "auto"))
        var online = false
        val switch = ModelModeSwitch(settings) { online }

        switch.reconcile()

        assertEquals("graph", settings.current.stepSource)
        assertEquals("auto", settings.current.stepSourceBeforeOffline)

        online = true
        switch.reconcile()

        assertEquals("auto", settings.current.stepSource)
        assertEquals("", settings.current.stepSourceBeforeOffline)
    }

    @Test
    fun `auto with planner first restores both once any network returns`() = runBlocking {
        val settings = FakeSettings(AppSettings(stepSource = "auto", plannerFirst = true))
        var online = false
        val switch = ModelModeSwitch(settings) { online }

        switch.reconcile()
        assertEquals("graph", settings.current.stepSource)
        assertEquals(true, settings.current.plannerFirst)

        online = true
        switch.reconcile()

        assertEquals("auto", settings.current.stepSource)
        assertEquals(true, settings.current.plannerFirst)
        assertEquals("", settings.current.stepSourceBeforeOffline)
    }

    @Test
    fun `a second offline reconcile keeps the saved mode`() = runBlocking {
        val settings = FakeSettings(AppSettings(stepSource = "model"))
        val switch = ModelModeSwitch(settings) { false }

        switch.reconcile()
        settings.update { it.copy(stepSource = "auto") }
        switch.reconcile()

        assertEquals("graph", settings.current.stepSource)
        assertEquals("model", settings.current.stepSourceBeforeOffline)
    }

    @Test
    fun `explicit graph mode stays graph when online`() = runBlocking {
        val settings = FakeSettings(AppSettings(stepSource = "graph"))
        val switch = ModelModeSwitch(settings) { true }

        switch.reconcile()

        assertEquals("graph", settings.current.stepSource)
        assertEquals("", settings.current.stepSourceBeforeOffline)
    }

    @Test
    fun `an on-device model stays available without Wi-Fi`() = runBlocking {
        val settings = FakeSettings(AppSettings(provider = "on-device", stepSource = "auto"))
        val switch = ModelModeSwitch(settings) { false }

        switch.reconcile()

        assertEquals("auto", settings.current.stepSource)
        assertEquals("", settings.current.stepSourceBeforeOffline)
        assertEquals(0, settings.updates)
    }

    @Test
    fun `switching to on-device offline restores the saved mode`() = runBlocking {
        val settings = FakeSettings(AppSettings(provider = "deepseek", stepSource = "auto"))
        val switch = ModelModeSwitch(settings) { false }

        switch.reconcile()
        assertEquals("graph", settings.current.stepSource)
        settings.update { it.copy(provider = "on-device") }
        switch.reconcile()

        assertEquals("auto", settings.current.stepSource)
        assertEquals("", settings.current.stepSourceBeforeOffline)
    }

    @Test
    fun `reconcile does not write when nothing changes`() = runBlocking {
        val settings = FakeSettings(AppSettings(stepSource = "auto"))
        val switch = ModelModeSwitch(settings) { true }

        switch.reconcile()
        switch.reconcile()

        assertEquals(0, settings.updates)
    }
}
