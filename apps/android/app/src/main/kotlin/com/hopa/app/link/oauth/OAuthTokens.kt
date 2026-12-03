package com.hopa.app.link.oauth

/** What a token endpoint returned; the caller stores it in the keystore. */
data class OAuthTokens(
    val access: String,
    val refresh: String = "",
    val expiresInSeconds: Long = 0,
)
