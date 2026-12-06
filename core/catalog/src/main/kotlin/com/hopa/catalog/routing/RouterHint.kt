package com.hopa.catalog.routing

/**
 * The routing block the model reads: one app, one reason and one first action.
 * When the router could not choose, this asks the person instead of pretending
 * one of two equally good apps is the obvious answer.
 */
object RouterHint {
    fun text(
        match: RouteMatch,
        webAvailable: Boolean = true,
        visibleWeb: Boolean = false,
    ): String {
        if (match.needsChoice) {
            val apps = match.choices.joinToString(" and ") {
                "${it.display} (${it.bundle.ifBlank { it.target }})"
            }
            return "ROUTER SUGGESTION: two installed apps fit this task: $apps. " +
                "Ask the person which one before launching; do not pick one silently."
        }
        val target = match.target ?: return ""
        if (target.kind == "site") {
            val domain = target.domains.firstOrNull() ?: return ""
            val reason = reasonLine(match)
            return when {
                webAvailable ->
                    "ROUTER SUGGESTION: this is a ${target.display} task. " +
                        "Open https://$domain with {\"kind\":\"web.navigate\",\"url\":\"https://$domain\"}, " +
                        "then read the page and use its element refs.$reason"
                visibleWeb ->
                    "ROUTER SUGGESTION: this looks like a ${target.display} task, but the " +
                        "hidden browser is unavailable. The app in front is the surface: if " +
                        "it is a browser, open https://$domain in its address bar and read " +
                        "the screen; otherwise use the app in front.$reason"
                else ->
                    "ROUTER SUGGESTION: this looks like a ${target.display} task, but this " +
                        "client has no web capability. If the catalog lists an app for it, use " +
                        "the app; otherwise say plainly that it cannot be done here.$reason"
            }
        }
        if (target.bundle.isEmpty()) {
            if (target.status == "unconfirmed" && looksLikePackage(target.target)) {
                return "ROUTER SUGGESTION: this is a ${target.display} task, but the app " +
                    "is not installed here. Offer to install it from " +
                    "https://play.google.com/store/apps/details?id=${target.target} and " +
                    "ask before opening that page; never install it silently. If a web site " +
                    "for the same task exists, offer that instead."
            }
            return "ROUTER SUGGESTION: this looks like a ${target.display} task, " +
                "but no launch target is verified for it on this device. Do not guess one; " +
                "say what is missing and offer the web channel if one exists."
        }
        return "ROUTER SUGGESTION: this is a ${target.display} task. " +
            "Start with {\"kind\":\"ui.launch\",\"app\":\"${target.bundle}\"}, " +
            "then act on the ELEMENTS of the new screen.${reasonLine(match)}"
    }

    /** One short line the model may say before acting; never invented by the client. */
    private fun reasonLine(match: RouteMatch): String {
        if (match.reason.isBlank()) {
            return ""
        }
        return " Before the first action, say one short line in your own words: " +
            "\"${match.reason}\""
    }

    private fun looksLikePackage(value: String): Boolean {
        if (value.length < 3 || value.contains(' ') || value.contains('/')) {
            return false
        }
        val parts = value.split('.')
        return parts.size >= 2 && parts.all { part ->
            part.isNotEmpty() && part.first().isLetter() &&
                part.all { it.isLetterOrDigit() || it == '_' }
        }
    }
}
