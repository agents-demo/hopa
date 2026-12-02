package com.hopa.feature.capabilities

/**
 * The two actions the consent screen needs from the OAuth flow. The flow itself
 * lives in the app module; this port keeps the feature module free of it.
 */
interface OAuthLinkPort {
    /** The provider's authorize URL, or null when the provider is not configured. */
    fun start(providerId: String): String?

    /** Revokes the provider token best-effort, clears it and marks the account. */
    suspend fun unlink(providerId: String)
}
