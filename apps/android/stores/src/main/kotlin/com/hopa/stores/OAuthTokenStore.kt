package com.hopa.stores

/**
 * OAuth tokens behind [SecretStore] aliases, one pair per provider.
 *
 * The token is fetched only after a linked account passes its scope check; the
 * model, the prompt and the run log never see it. Clearing a provider removes
 * both aliases, so revoke leaves nothing behind.
 */
class OAuthTokenStore(
    private val secrets: SecretStore,
) {
    suspend fun save(provider: String, access: String, refresh: String) {
        secrets.set(accessAlias(provider), access)
        secrets.set(refreshAlias(provider), refresh)
    }

    suspend fun access(provider: String): String = secrets.get(accessAlias(provider))

    suspend fun refresh(provider: String): String = secrets.get(refreshAlias(provider))

    suspend fun clear(provider: String) {
        secrets.clear(accessAlias(provider))
        secrets.clear(refreshAlias(provider))
    }

    private fun accessAlias(provider: String): String = "oauth:${provider.lowercase()}:access"

    private fun refreshAlias(provider: String): String = "oauth:${provider.lowercase()}:refresh"
}
