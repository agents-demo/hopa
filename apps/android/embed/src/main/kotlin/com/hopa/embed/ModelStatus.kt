package com.hopa.embed

import com.hopa.inference.choice.ProviderState
import com.hopa.inference.choice.ProviderStateResolver
import com.hopa.stores.AppSettings
import java.net.URI

/**
 * Maps stored settings and the readable key to the contract's three states.
 *
 * No network call: this is the same resolver HOPA's model settings use, plus
 * the fields the embedded engine needs before a key can work at all.
 */
internal object ModelStatus {
    private val resolver = ProviderStateResolver()

    fun resolve(
        settings: AppSettings,
        key: String,
        keySaved: Boolean,
        localModelReady: Boolean = false,
    ): ModelState {
        if (settings.provider.trim().equals("on-device", ignoreCase = true)) {
            return if (localModelReady) ModelState.READY else ModelState.MISSING
        }
        if (key.isBlank()) {
            return if (keySaved) ModelState.INVALID else ModelState.MISSING
        }
        val state = resolver.resolve(settings.provider, settings.endpoint, key)
        return when (state) {
            ProviderState.DEMO, ProviderState.NO_MODEL -> ModelState.MISSING
            ProviderState.ON_DEVICE -> if (localModelReady) ModelState.READY else ModelState.MISSING
            ProviderState.CLOUD, ProviderState.LAN -> {
                val valid = settings.provider.isNotBlank() &&
                    settings.model.isNotBlank() &&
                    validEndpoint(settings.endpoint)
                if (valid) ModelState.READY else ModelState.INVALID
            }
        }
    }

    private fun validEndpoint(endpoint: String): Boolean {
        val trimmed = endpoint.trim()
        if (!trimmed.startsWith("http://") && !trimmed.startsWith("https://")) {
            return false
        }
        return runCatching { !URI(trimmed).host.isNullOrBlank() }.getOrDefault(false)
    }
}
