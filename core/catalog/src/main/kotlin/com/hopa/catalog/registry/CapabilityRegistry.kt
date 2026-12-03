package com.hopa.catalog.registry

/**
 * The one place that answers "may this app do this action now". The model asks
 * before it proposes a step, the router asks before it recommends an app, and
 * the call path asks before it runs: an unknown action or a changed app version
 * is refused with a sentence, never guessed.
 */
object CapabilityRegistry {
    fun check(
        entries: List<CapabilityAction>,
        app: String,
        action: String,
        installedVersion: String,
    ): CapabilityCheck {
        val entry = entries.firstOrNull {
            it.app.equals(app, ignoreCase = true) && it.action == action
        } ?: return CapabilityCheck(
            allowed = false,
            reason = "the registry does not know $app $action",
        )
        if (!entry.available) {
            return CapabilityCheck(
                allowed = false,
                reason = entry.reason.ifBlank { "$app does not support $action" },
            )
        }
        if (
            entry.version.isNotBlank() &&
            installedVersion.isNotBlank() &&
            entry.version != installedVersion
        ) {
            return CapabilityCheck(
                allowed = false,
                reason = "$app changed from ${entry.version} to $installedVersion; " +
                    "the saved action was not checked against this version",
            )
        }
        return CapabilityCheck(allowed = true)
    }
}
