package com.hopa.catalog.registry

/**
 * The one persisted grant store this process uses. The app container installs
 * it once; the action path reads it per call, so a revoke takes effect on the
 * next step without threading a dependency through every constructor.
 */
object Grants {
    @Volatile
    var store: GrantStore? = null

    /** True when the app has a grant record and it no longer allows `act`. */
    fun refused(app: String): Boolean {
        val current = store ?: return false
        val known = current.list().any { it.app.equals(app, ignoreCase = true) }
        return known && !current.may(app, "act")
    }

    fun reason(app: String): String =
        "$app has no active grant for act; grant it again in Connected apps"

    /** Writes the audit line for one granted action; a missing store writes none. */
    fun audit(
        app: String,
        scope: String,
        action: String,
        runId: String,
        step: Int,
        provider: String = "",
        status: Int = 0,
    ) {
        store?.audit(app, scope, action, runId, step, provider = provider, status = status)
    }
}
