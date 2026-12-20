package com.hopa.catalog.routing

/**
 * The schemes a model may put in `system.openLink` or `web.navigate`.
 *
 * A deep link is navigation, not an API: the target app decides what to do and
 * usually returns nothing. The allowlist keeps a model from turning a link into
 * an arbitrary intent (`intent://`), a local file read (`file://`,
 * `content://`) or script execution (`javascript:`).
 */
object AppLinks {

    private val ALLOWED = setOf(
        // Web and the system handlers a phone already trusts.
        "http", "https", "tel", "mailto", "sms", "geo", "market",
        // Windows Settings, used by the PC client's path selector.
        "ms-settings",
        // Real app schemes; the app still asks for its own confirmations.
        "whatsapp", "tg", "waze", "uber", "lyft", "bit", "paybox",
    )

    /**
     * The package a known link belongs to. The executor opens it explicitly
     * when the package is installed, so a browser does not steal a chat link;
     * a missing app falls back to the normal implicit handler.
     */
    private val PACKAGES = mapOf(
        "whatsapp" to "com.whatsapp",
        "wa.me" to "com.whatsapp",
        "api.whatsapp.com" to "com.whatsapp",
        "whatsapp.com" to "com.whatsapp",
        "chat.whatsapp.com" to "com.whatsapp",
        "call.whatsapp.com" to "com.whatsapp",
        "event.whatsapp.com" to "com.whatsapp",
        "tg" to "org.telegram.messenger",
        "t.me" to "org.telegram.messenger",
        "telegram.me" to "org.telegram.messenger",
        "waze" to "com.waze",
        "waze.com" to "com.waze",
        "uber" to "com.ubercab",
        "uber.com" to "com.ubercab",
        "m.uber.com" to "com.ubercab",
        "lyft" to "me.lyft.android",
        "lyft.com" to "me.lyft.android",
        "market" to "com.android.vending",
        // The four anchor apps and Instagram (anchor/external_api.md):
        // explicit packages keep a browser/chooser from stealing the link.
        "mailto" to "com.google.android.gm",
        "mail.google.com" to "com.google.android.gm",
        "calendar.google.com" to "com.google.android.calendar",
        "agoda.com" to "com.agoda.mobile.consumer",
        "instagram.com" to "com.instagram.android",
        "ig.me" to "com.instagram.android",
        "instagr.am" to "com.instagram.android",
        "geo" to "com.google.android.apps.maps",
    )

    /** True when [url] has an allowed scheme and no whitespace tricks. */
    fun isSafe(url: String): Boolean {
        val trimmed = url.trim()
        if (trimmed.isEmpty() || trimmed.any { it.isWhitespace() }) {
            return false
        }
        val scheme = trimmed.substringBefore(':', "").lowercase()
        return scheme in ALLOWED
    }

    /**
     * The known package for [url], or null when the link should go to the
     * system chooser (telephone, mail, maps, an arbitrary website).
     */
    fun targetPackage(url: String): String? {
        val trimmed = url.trim()
        if (trimmed.isEmpty()) return null
        val scheme = trimmed.substringBefore(':', "").lowercase()
        PACKAGES[scheme]?.let { return it }
        if (scheme != "http" && scheme != "https") return null
        val uri = runCatching { java.net.URI(trimmed) }.getOrNull() ?: return null
        val host = uri.host?.lowercase()?.removePrefix("www.") ?: return null
        // A Maps directions link is still a web URL, but it belongs to Maps.
        if (host == "maps.google.com" || (host == "google.com" && uri.path?.startsWith("/maps") == true)) {
            return "com.google.android.apps.maps"
        }
        return PACKAGES[host]
    }

    /**
     * The link forms this app is known to answer, for the capability screen.
     * A scheme is shown as `whatsapp://…`, a host as `https://wa.me/…`; nothing
     * here claims that an app can do more than open that link.
     */
    fun linksFor(packageName: String): List<String> =
        PACKAGES.entries
            .filter { it.value == packageName }
            .map { (key, _) ->
                if (key.contains('.')) "https://$key/\u2026" else "$key://\u2026"
            }
            .distinct()

    /**
     * The message for a known link whose app is not installed. It names the
     * package and its store page, so the model can offer an install instead of
     * retrying a link that cannot open. The page is never opened automatically.
     */
    fun missingAppHint(packageName: String): String {
        val id = packageName.trim()
        return if (PACKAGE.matches(id)) {
            "The app $id is not installed on this phone. Do not retry the same link; " +
                "offer https://play.google.com/store/apps/details?id=$id and ask before " +
                "opening it."
        } else {
            "The app for this link is not installed on this phone. Say what is missing " +
                "and offer a web fallback if one exists."
        }
    }

    private val PACKAGE = Regex("[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z][A-Za-z0-9_]*)+")
}
