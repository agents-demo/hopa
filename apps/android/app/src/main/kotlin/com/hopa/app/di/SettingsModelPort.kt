package com.hopa.app.di

import com.hopa.inference.client.ModelFactory
import com.hopa.inference.choice.ProviderChoice
import com.hopa.inference.choice.ProviderChoiceRules
import com.hopa.contracts.model.ModelPort
import com.hopa.contracts.model.ModelReply
import com.hopa.contracts.model.ModelRequest
import com.hopa.contracts.model.ModelWithGrammar
import com.hopa.stores.SettingsRepository
import java.io.IOException
import kotlinx.coroutines.flow.first

class SettingsModelPort(
    private val settings: SettingsRepository,
    private val factory: ModelFactory,
    private val rules: ProviderChoiceRules = ProviderChoiceRules(),
    /** Long generations (a whole generated page) need more than the default minute. */
    private val readTimeoutSeconds: Long? = null,
) : ModelWithGrammar {
    private var cachedKey: String = ""
    private var cached: ModelPort? = null

    override suspend fun complete(request: ModelRequest): ModelReply = model().complete(request)

    override suspend fun complete(request: ModelRequest, grammar: String): ModelReply {
        val current = model()
        return if (current is ModelWithGrammar) {
            current.complete(request, grammar)
        } else {
            current.complete(request)
        }
    }

    private suspend fun model(): ModelPort {
        val current = settings.settings.first()
        val key = settings.modelKey()
        val choice = rules.choose(current.provider, current.endpoint, key)
        if (choice == ProviderChoice.CLOUD && key.isBlank()) {
            throw IOException("no model key configured")
        }
        val signature = "${current.provider}|${current.endpoint}|${current.model}|$key"
        val model = if (signature == cachedKey && cached != null) {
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
                cachedKey = signature
            }
        }
        return model
    }
}
