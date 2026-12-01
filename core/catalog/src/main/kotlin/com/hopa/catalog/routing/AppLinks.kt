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

    /** True when [url] has an allowed scheme and no whitespace tricks. */
    fun isSafe(url: String): Boolean {
        val trimmed = url.trim()
        if (trimmed.isEmpty() || trimmed.any { it.isWhitespace() }) {
            return false
        }
        val scheme = trimmed.substringBefore(':', "").lowercase()
        return scheme in ALLOWED
    }
}
