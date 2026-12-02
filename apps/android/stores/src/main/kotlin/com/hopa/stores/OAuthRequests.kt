package com.hopa.stores

import java.net.URLEncoder

/**
 * The authorize URL and the two form bodies an OAuth public client needs.
 *
 * Nothing here performs I/O; the caller opens the URL in a Custom Tab and posts
 * the form to the token endpoint. Only PKCE is supported, so an intercepted
 * code is useless without the verifier.
 */
object OAuthRequests {
    fun authorizeUrl(provider: OAuthProvider, challenge: String, state: String, nonce: String = ""): String {
        val params = mutableListOf(
            "response_type" to "code",
            "client_id" to provider.clientId,
            "redirect_uri" to provider.redirectUri,
            "scope" to provider.scopes.joinToString(" "),
            "state" to state,
            "code_challenge" to challenge,
            "code_challenge_method" to "S256",
        )
        if (nonce.isNotBlank()) {
            params += "nonce" to nonce
        }
        val query = params.joinToString("&") { (key, value) ->
            "${encode(key)}=${encode(value)}"
        }
        val separator = if (provider.authorizeUrl.contains('?')) '&' else '?'
        return provider.authorizeUrl + separator + query
    }

    fun codeForm(provider: OAuthProvider, code: String, verifier: String): Map<String, String> = mapOf(
        "grant_type" to "authorization_code",
        "client_id" to provider.clientId,
        "redirect_uri" to provider.redirectUri,
        "code" to code,
        "code_verifier" to verifier,
    )

    fun refreshForm(provider: OAuthProvider, refreshToken: String): Map<String, String> = mapOf(
        "grant_type" to "refresh_token",
        "client_id" to provider.clientId,
        "refresh_token" to refreshToken,
    )

    private fun encode(value: String): String = URLEncoder.encode(value, "UTF-8")
}
