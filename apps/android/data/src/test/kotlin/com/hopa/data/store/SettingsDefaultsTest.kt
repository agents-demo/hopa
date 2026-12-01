package com.hopa.data.store

import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.mutablePreferencesOf
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class SettingsDefaultsTest {
    @Test
    fun `a settings file with no gateway starts at the shipped address`() {
        val settings = DataStoreSettingsRepository.settingsFrom(emptyPreferences())

        assertEquals(
            "wss://hopa-backend-test.onrender.com/v1/gateway",
            settings.backendUrl,
        )
    }

    @Test
    fun `a stored gateway wins over the shipped address`() {
        val prefs = mutablePreferencesOf(
            DataStoreSettingsRepository.BACKEND_URL to "wss://other.example/v1/gateway",
        )

        val settings = DataStoreSettingsRepository.settingsFrom(prefs)

        assertEquals("wss://other.example/v1/gateway", settings.backendUrl)
    }

    @Test
    fun `a fresh settings file has no sync cursor`() {
        val settings = DataStoreSettingsRepository.settingsFrom(emptyPreferences())

        assertEquals(0L, settings.backendSyncSeq)
    }

    @Test
    fun `a stored sync cursor is read back`() {
        val prefs = mutablePreferencesOf(
            DataStoreSettingsRepository.BACKEND_SYNC_SEQ to 42L,
        )

        val settings = DataStoreSettingsRepository.settingsFrom(prefs)

        assertEquals(42L, settings.backendSyncSeq)
    }

    @Test
    fun `a fresh settings file knows no synced titles`() {
        val settings = DataStoreSettingsRepository.settingsFrom(emptyPreferences())

        assertEquals("", settings.backendSyncedTitles)
    }

    @Test
    fun `stored synced titles are read back`() {
        val prefs = mutablePreferencesOf(
            DataStoreSettingsRepository.BACKEND_SYNCED_TITLES to """{"c-1":"Trip"}""",
        )

        val settings = DataStoreSettingsRepository.settingsFrom(prefs)

        assertEquals("""{"c-1":"Trip"}""", settings.backendSyncedTitles)
    }

    @Test
    fun `a fresh settings file knows no sync owner`() {
        val settings = DataStoreSettingsRepository.settingsFrom(emptyPreferences())

        assertEquals("", settings.backendSyncHouseholdId)
        assertEquals("", settings.backendSyncDeviceId)
        assertEquals("", settings.backendSyncedTitlesHouseholdId)
    }

    @Test
    fun `the household and device that own the cursor are read back`() {
        val prefs = mutablePreferencesOf(
            DataStoreSettingsRepository.BACKEND_SYNC_SEQ to 42L,
            DataStoreSettingsRepository.BACKEND_SYNC_HOUSEHOLD_ID to "h1",
            DataStoreSettingsRepository.BACKEND_SYNC_DEVICE_ID to "d1",
            DataStoreSettingsRepository.BACKEND_SYNCED_TITLES_HOUSEHOLD_ID to "h1",
        )

        val settings = DataStoreSettingsRepository.settingsFrom(prefs)

        assertEquals("h1", settings.backendSyncHouseholdId)
        assertEquals("d1", settings.backendSyncDeviceId)
        assertEquals("h1", settings.backendSyncedTitlesHouseholdId)
    }

    @Test
    fun `a fresh settings file knows no credential generation`() {
        val settings = DataStoreSettingsRepository.settingsFrom(emptyPreferences())

        assertEquals(0L, settings.backendCredentialEpoch)
    }

    @Test
    fun `a stored credential generation is read back`() {
        val prefs = mutablePreferencesOf(
            DataStoreSettingsRepository.BACKEND_CREDENTIAL_EPOCH to 3L,
        )

        val settings = DataStoreSettingsRepository.settingsFrom(prefs)

        assertEquals(3L, settings.backendCredentialEpoch)
    }
}
