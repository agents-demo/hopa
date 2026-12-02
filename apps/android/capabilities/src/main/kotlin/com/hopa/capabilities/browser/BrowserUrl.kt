package com.hopa.capabilities.browser

/**
 * Which addresses the in-app browser may open.
 *
 * The page is rendered off screen and read by the model, so the check is a
 * security boundary, not a convenience: only `https`, a real host, no login in
 * the address and no control characters that could hide a second URL.
 */
object BrowserUrl {

    fun check(raw: String): String {
        require(raw == raw.trim()) { "the address has outer spaces" }
        require(raw.none { it <= ' ' || it == '\u007f' }) {
            "the address has control characters"
        }
        val uri = runCatching { java.net.URI(raw) }.getOrNull()
            ?: throw IllegalArgumentException("not a valid address")
        require(uri.scheme.equals("https", ignoreCase = true)) {
            "only https:// pages are allowed"
        }
        require(!uri.host.isNullOrBlank()) { "the address has no host" }
        require(uri.userInfo == null) { "the address must not carry a login" }
        return raw
    }
}
