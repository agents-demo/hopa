package com.hopa.embed

import com.hopa.stores.SettingsRepository
import java.io.IOException
import kotlinx.coroutines.flow.first

/**
 * Non-UI model settings logic for [ModelSettingsActivity].
 *
 * The snapshot never carries the stored key; save mirrors HOPA's ModelSettings
 * effective-provider rule and verifies the key readback after a write.
 */
internal class ModelSettingsEditor(
    private val settings: SettingsRepository,
) {
    data class Snapshot(
        val provider: String,
        val endpoint: String,
        val model: String,
        val keySaved: Boolean,
        val activeModelId: String = "",
        val acceptedLicences: Set<String> = emptySet(),
    )

    suspend fun snapshot(): Snapshot {
        val current = settings.settings.first()
        return Snapshot(
            provider = current.provider,
            endpoint = current.endpoint,
            model = current.model,
            keySaved = settings.hasModelKey(),
            activeModelId = current.activeModelId,
            acceptedLicences = current.acceptedModelLicences,
        )
    }

    /** Pick the installed file that answers on-device turns. */
    suspend fun useLocalModel(id: String) {
        settings.update { it.copy(provider = "on-device", activeModelId = id) }
    }

    /** Remember the licence for this exact file hash. */
    suspend fun acceptLicence(key: String) {
        settings.update { it.copy(acceptedModelLicences = it.acceptedModelLicences + key) }
    }

    suspend fun save(provider: String, endpoint: String, model: String, key: String): String? {
        val trimmedProvider = provider.trim()
        val trimmedEndpoint = endpoint.trim()
        val effectiveProvider = when {
            key.isBlank() -> trimmedProvider.ifBlank { "stub" }
            trimmedProvider.isBlank() || trimmedProvider.equals("stub", true) ->
                if (trimmedEndpoint.startsWith("http://")) "lan" else "openai"
            else -> trimmedProvider
        }
        settings.update {
            it.copy(
                provider = effectiveProvider,
                endpoint = trimmedEndpoint,
                model = model.trim(),
            )
        }
        if (key.isNotBlank()) {
            settings.setModelKey(key.trim())
        }
        if (key.isNotBlank() && settings.modelKey().isBlank()) {
            throw IOException("the key did not reach the Keystore")
        }
        return if (effectiveProvider != trimmedProvider) {
            "Saved as $effectiveProvider: a key turns the demo off"
        } else {
            null
        }
    }
}
