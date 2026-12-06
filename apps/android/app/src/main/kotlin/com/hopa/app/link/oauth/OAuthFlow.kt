package com.hopa.app.link.oauth

import com.hopa.stores.LinkedAccountStore
import com.hopa.stores.OAuthProvider
import com.hopa.stores.OAuthProviderStore
import com.hopa.stores.OAuthRedirects
import com.hopa.stores.OAuthRequests
import com.hopa.stores.OAuthTokenStore
import com.hopa.stores.Pkce
import java.security.SecureRandom

/**
 * The desktop side of the OAuth public-client flow.
 *
 * `start` generates PKCE and state, keeps them in memory and returns the URL a
 * Custom Tab opens. `complete` accepts the redirect, checks the state, exchanges
 * the code and only then writes the token to the keystore and the account to
 * the visible record. A page reload or a second response cannot reuse a state.
 *
 * The token is never in an error message, a log or an account record.
 */
class OAuthFlow(
    private val providers: OAuthProviderStore,
    private val accounts: LinkedAccountStore,
    private val tokens: OAuthTokenStore,
    private val exchange: suspend (OAuthProvider, String, String) -> OAuthTokens,
    private val revoke: suspend (OAuthProvider, String) -> Unit = { _, _ -> },
    private val random: SecureRandom = SecureRandom(),
    private val now: () -> Long = System::currentTimeMillis,
    /**
     * Called after a successful link with the provider and its mapped HOPA
     * scopes, so the consent record the Connected apps screen shows matches the
     * account. The callback holds no token.
     */
    private val onLinked: (OAuthProvider, List<String>) -> Unit = { _, _ -> },
) {
    private data class Pending(
        val providerId: String,
        val verifier: String,
        val state: String,
    )

    private val pending = mutableMapOf<String, Pending>()

    /** The URL for the provider, or null when the provider is not configured. */
    fun start(providerId: String): String? {
        val provider = providers.byId(providerId) ?: return null
        val verifier = Pkce.verifier(random)
        val state = Pkce.state(random)
        val nonce = Pkce.nonce(random)
        synchronized(pending) { pending[state] = Pending(provider.id, verifier, state) }
        return OAuthRequests.authorizeUrl(
            provider = provider,
            challenge = Pkce.challenge(verifier),
            state = state,
            nonce = nonce,
        )
    }

    suspend fun complete(uri: String?): OAuthResult {
        val redirect = OAuthRedirects.parse(uri)
            ?: return OAuthResult.Failed("No authorization response.")
        if (redirect.error.isNotBlank()) {
            synchronized(pending) { pending.remove(redirect.state) }
            return OAuthResult.Failed("The provider refused: ${redirect.error}.")
        }
        val flow = synchronized(pending) { pending.remove(redirect.state) }
            ?: return OAuthResult.Failed("That authorization does not match a pending link.")
        val provider = providers.byId(flow.providerId)
            ?: return OAuthResult.Failed("The provider is no longer configured.")
        val scopes = hopaScopes(provider)
        if (scopes.isEmpty()) {
            return OAuthResult.Failed("The provider maps no scopes to read or act.")
        }
        val result = runCatching { exchange(provider, redirect.code, flow.verifier) }
            .getOrElse { return OAuthResult.Failed("The token exchange failed.") }
        if (result.access.isBlank()) {
            return OAuthResult.Failed("The provider returned no token.")
        }
        tokens.save(provider.id, result.access, result.refresh)
        val expiresAt = if (result.expiresInSeconds > 0) {
            now() + result.expiresInSeconds * 1_000
        } else {
            0
        }
        val account = accounts.link(provider.id, provider.app, scopes, expiresAt)
        onLinked(provider, scopes)
        return OAuthResult.Linked(account)
    }

    suspend fun unlink(providerId: String) {
        val provider = providers.byId(providerId)
        val token = tokens.access(providerId)
        if (provider != null && token.isNotBlank()) {
            runCatching { revoke(provider, token) }
        }
        tokens.clear(providerId)
        accounts.revoke(providerId)
    }

    /**
     * Delete every local link and every keystore token without calling the
     * provider: the diagnostics delete must finish even offline. A revoke at the
     * provider is best-effort in [unlink].
     */
    suspend fun forgetAll() {
        val ids = (
            providers.all().map { it.id } +
                accounts.list().map { it.provider }
            )
            .filter { it.isNotBlank() }
            .distinctBy { it.lowercase() }
        ids.forEach { tokens.clear(it) }
        accounts.clear()
    }

    /** Provider scopes that map to a HOPA grant scope; anything else is ignored. */
    private fun hopaScopes(provider: OAuthProvider): List<String> =
        provider.scopes
            .mapNotNull { provider.grantScopes[it] }
            .map { it.trim().lowercase() }
            .filter { it == "read" || it == "act" }
            .distinct()
}
