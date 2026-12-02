package com.hopa.stores

import kotlinx.serialization.Serializable

/**
 * One OAuth provider as data. The phone is a public client: no secret is
 * shipped, and the token exchange uses the code verifier from PKCE. A provider
 * scope maps to the HOPA scope it satisfies (read or act), so a token is only
 * ever fetched for a scope the person granted.
 */
@Serializable
data class OAuthProvider(
    val id: String,
    val app: String,
    val authorizeUrl: String,
    val tokenUrl: String,
    val revokeUrl: String = "",
    val clientId: String,
    val redirectUri: String = "hopa://oauth",
    val scopes: List<String> = emptyList(),
    val grantScopes: Map<String, String> = emptyMap(),
    /** Base URL for documented operations, e.g. https://api.example.com. */
    val apiBase: String = "",
    /** Operations this build may call on the provider; none means no calls. */
    val operations: List<ProviderOperation> = emptyList(),
    /**
     * A test endpoint. A sandbox provider is only honoured by a debug build and
     * may use http on a local host; a release refuses it.
     */
    val sandbox: Boolean = false,
)
