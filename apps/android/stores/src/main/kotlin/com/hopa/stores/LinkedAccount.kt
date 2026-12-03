package com.hopa.stores

import kotlinx.serialization.Serializable

/**
 * An account the person linked for one app. It carries no token: the OAuth
 * token lives in the keystore, and this record is what the UI shows and what a
 * call checks before it asks for the token.
 */
@Serializable
data class LinkedAccount(
    val provider: String,
    val app: String,
    val scopes: List<String>,
    val linkedAt: Long,
    val expiresAt: Long = 0,
    val revokedAt: Long = 0,
) {
    val revoked: Boolean get() = revokedAt > 0

    fun active(at: Long): Boolean = !revoked && (expiresAt <= 0 || expiresAt > at) && scopes.isNotEmpty()

    fun covers(scope: String): Boolean = scopes.any { it == scope }
}
