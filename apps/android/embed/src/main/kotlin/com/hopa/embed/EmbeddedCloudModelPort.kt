package com.hopa.embed

import com.hopa.contracts.model.ModelPort
import com.hopa.contracts.model.ModelReply
import com.hopa.contracts.model.ModelRequest
import com.hopa.inference.client.ModelFactory
import com.hopa.stores.SettingsRepository
import java.io.IOException
import kotlinx.coroutines.flow.first

/** The API fallback model for [EngineConfig.cloudFallback]; never demo. */
internal class EmbeddedCloudModelPort(
    private val settings: SettingsRepository,
    private val factory: ModelFactory,
) : ModelPort {
    override suspend fun complete(request: ModelRequest): ModelReply {
        val current = settings.settings.first()
        val key = settings.modelKey()
        if (key.isBlank()) {
            throw IOException("no model key configured")
        }
        return factory.create(
            provider = "api",
            endpoint = current.endpoint,
            apiKey = key,
            modelName = current.model,
        ).complete(request)
    }
}
