package com.hopa.spaces

/**
 * A generated page is untrusted. Reject the obvious escapes before the page is
 * stored, and add a CSP that blocks everything the runtime does not need.
 */
object SpaceValidator {
    const val MAX_BYTES = 256 * 1024

    private const val CSP = "<meta http-equiv=\"Content-Security-Policy\" " +
        "content=\"default-src 'none'; style-src 'unsafe-inline'; " +
        "script-src 'unsafe-inline'; img-src data:; media-src data:; " +
        "base-uri 'none'; form-action 'none';\">"

    private val forbiddenTags = Regex("(?is)<(iframe|object|embed|frame|frameset)\\b")
    private val externalAttribute = Regex(
        """(?is)\b(?:src|href|action|poster)\s*=\s*["']\s*(?:https?:)?//""",
    )
    private val externalCss = Regex("""(?is)url\s*\(\s*["']?\s*(?:https?:)?//""")
    private val externalImport = Regex("""(?is)@import\s+(?:url\s*\(\s*)?["']?\s*(?:https?:)?//""")
    private val remoteScript = Regex("""(?is)<script[^>]+\bsrc\s*=""")
    private val networkApi = Regex(
        """(?is)\b(?:fetch|XMLHttpRequest|WebSocket|EventSource)\s*\(""",
    )
    private val windowOpen = Regex("""(?is)\bwindow\.open\s*\(""")
    private val metaRefresh = Regex("""(?is)http-equiv\s*=\s*["']refresh["']""")
    private val existingCsp = Regex(
        """(?is)<meta[^>]+http-equiv\s*=\s*["']content-security-policy["'][^>]*>""",
    )

    /** Returns a human-readable problem, or null when the page may run. */
    fun problem(html: String): String? {
        val page = html.trim()
        if (page.isBlank()) return "The model returned an empty page."
        if (page.toByteArray(Charsets.UTF_8).size > MAX_BYTES) return "The page is too large."
        if (!page.contains("<html", ignoreCase = true)) return "The output is not an HTML document."
        if (forbiddenTags.containsMatchIn(page)) return "The page uses an embedded frame."
        if (remoteScript.containsMatchIn(page)) return "The page loads a remote script."
        if (externalAttribute.containsMatchIn(page)) return "The page loads an external resource."
        if (externalCss.containsMatchIn(page)) return "The page uses an external style resource."
        if (externalImport.containsMatchIn(page)) return "The page imports an external style."
        if (networkApi.containsMatchIn(page)) return "The page tries to use the network."
        if (windowOpen.containsMatchIn(page)) return "The page tries to open another window."
        if (metaRefresh.containsMatchIn(page)) return "The page tries to navigate away."
        return null
    }

    /** Remove any weaker CSP and add the runtime's own. */
    fun sanitize(html: String): String {
        val without = existingCsp.replace(html, "")
        val head = Regex("(?is)<head[^>]*>").find(without)
        if (head != null) {
            val at = head.range.last + 1
            return without.substring(0, at) + CSP + without.substring(at)
        }
        return CSP + without
    }
}
