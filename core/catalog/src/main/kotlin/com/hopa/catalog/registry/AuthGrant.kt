package com.hopa.catalog.registry

import kotlinx.serialization.Serializable

/**
 * One app the person let HOPA act for. A grant carries scopes, not secrets: the
 * token stays in the platform keystore, while this record is what the consent
 * screen shows and what the call path checks before an action.
 */
@Serializable
data class AuthGrant(
    val app: String,
    val scopes: List<String>,
    val grantedAt: Long,
    val expiresAt: Long = 0,
    val revokedAt: Long = 0,
) {
    val revoked: Boolean get() = revokedAt > 0

    fun active(at: Long): Boolean =
        !revoked && (expiresAt <= 0 || expiresAt > at) &&
            scopes.isNotEmpty()

    fun covers(scope: String): Boolean = scopes.any { it == scope }
}
