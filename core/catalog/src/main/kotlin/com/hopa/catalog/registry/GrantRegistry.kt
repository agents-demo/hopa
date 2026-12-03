package com.hopa.catalog.registry

/**
 * Grants per app, and the audit line every action that used one leaves behind.
 * Everything fails closed: an unknown app, a missing scope, an expired grant or
 * a revoked one is refused, and a revoked app cannot be used again until the
 * person grants it afresh. Tokens never live here.
 */
class GrantRegistry(
    private val grants: MutableList<AuthGrant> = mutableListOf(),
) {
    fun grant(
        app: String,
        scopes: List<String>,
        at: Long,
        expiresAt: Long = 0,
    ): AuthGrant {
        val cleaned = scopes.map { it.trim() }.filter { it.isNotBlank() }.distinct()
        val grant = AuthGrant(app = app, scopes = cleaned, grantedAt = at, expiresAt = expiresAt)
        grants.removeAll { it.app.equals(app, ignoreCase = true) }
        if (cleaned.isNotEmpty()) {
            grants += grant
        }
        return grant
    }

    fun revoke(app: String, at: Long) {
        grants.replaceAll {
            if (it.app.equals(app, ignoreCase = true)) {
                it.copy(scopes = emptyList(), revokedAt = at)
            } else {
                it
            }
        }
    }

    /** Fails closed: no grant, no scope, expired or revoked means no. */
    fun may(app: String, scope: String, at: Long): Boolean = active(app, at)
        ?.covers(scope) == true

    /**
     * The line an audit log writes when an app acts with a grant, or null when
     * the action must not run. The caller records it; no tokens appear.
     */
    fun use(app: String, scope: String, action: String, at: Long): String? {
        val grant = active(app, at) ?: return null
        if (!grant.covers(scope)) {
            return null
        }
        return "grant app=$app scope=$scope action=$action at=$at"
    }

    /** What the consent screen lists: every grant, including revoked ones. */
    fun visible(): List<AuthGrant> = grants.toList()

    private fun active(app: String, at: Long): AuthGrant? = grants.firstOrNull {
        it.app.equals(app, ignoreCase = true) && it.active(at)
    }
}
