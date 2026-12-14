package com.hopa.embed

import com.hopa.contracts.model.ModelPort
import com.hopa.contracts.model.ModelReply
import com.hopa.contracts.model.ModelRequest
import com.hopa.inference.choice.ProviderChoice
import com.hopa.inference.choice.ProviderChoiceRules
import com.hopa.inference.client.ModelFactory
import com.hopa.stores.SettingsRepository
import java.io.IOException
import kotlinx.coroutines.flow.first

/** The embedded mirror of HOPA's settings-backed model port. */
internal class EmbeddedModelPort(
    private val settings: SettingsRepository,
    private val factory: ModelFactory,
    private val rules: ProviderChoiceRules = ProviderChoiceRules(),
    private val readTimeoutSeconds: Long? = null,
) : ModelPort {
    private var cachedSignature: String = ""
    private var cached: ModelPort? = null

    override suspend fun complete(request: ModelRequest): ModelReply {
        val current = settings.settings.first()
        val key = settings.modelKey()
        val choice = rules.choose(current.provider, current.endpoint, key)
        if (choice == ProviderChoice.CLOUD && key.isBlank()) {
            throw IOException("no model key configured")
        }
        val signature = "${current.provider}|${current.endpoint}|${current.model}|$key"
        val model = if (signature == cachedSignature && cached != null) {
            cached!!
        } else {
            factory.create(
                provider = current.provider,
                endpoint = current.endpoint,
                apiKey = key,
                modelName = current.model,
                readTimeoutSeconds = readTimeoutSeconds,
            ).also {
                cached = it
                cachedSignature = signature
            }
        }
        return model.complete(request)
    }
}
