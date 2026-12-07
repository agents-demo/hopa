package com.hopa.spaces

/**
 * A generated page is untrusted. Reject the obvious escapes before the page is
 * stored, and add a CSP that blocks everything the runtime does not need.
 */
object SpaceValidator {
    const val MAX_BYTES = 256 * 1024

    private const val CSP = "<meta http-equiv=\"Content-Security-Policy\" " +
        "content=\"default-src 'none'; style-src 'unsafe-inline'; " +
        "script-src 'unsafe-inline'; img-src data: 'self'; media-src data: 'self'; " +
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
    private val controls = Regex("""(?is)<(button|input|select|textarea|canvas|a\s[^>]*href)\b""")
    private val handlers = Regex(
        """(?is)\baddEventListener\s*\(|\bon(?:click|touchstart|pointerdown|input|change|submit)\s*=""",
    )

    /** A tool that grew a game HUD ignored the intent it was built with. */
    private val gameHud = Regex(
        """(?is)>\s*(score|combo|high score|level|xp|upgrades?|prestige)\s*<""" +
            """|\blevel\s*up\b|\bprestige\b|\bhigh score\b""",
    )

    /**
     * Returns a human-readable problem, or null when the page may run.
     * [intent] tightens the rules: a tool must not ship a game HUD.
     */
    fun problem(html: String, intent: SpaceKind? = null): String? {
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
        if (!page.contains("<body", ignoreCase = true)) return "The page has no body."
        if (!page.contains("</html>", ignoreCase = true)) {
            return "The page was cut off before it finished. Try a simpler game."
        }
        if (!controls.containsMatchIn(page) && !handlers.containsMatchIn(page)) {
            return "The page has nothing to tap or type on, so there is no game to play."
        }
        if (intent == SpaceKind.TOOL && gameHud.containsMatchIn(page)) {
            return "That page is a game with a score and upgrades, not a tool. " +
                "Describe what the tool should keep track of or calculate."
        }
        return null
    }

    /** Remove any weaker CSP, add the runtime's own and a readable fallback. */
    fun sanitize(html: String): String {
        val without = existingCsp.replace(html, "")
        val head = Regex("(?is)<head[^>]*>").find(without)
        val viewport = if (without.contains("name=\"viewport\"", ignoreCase = true)) {
            ""
        } else {
            VIEWPORT
        }
        val prefix = CSP + FALLBACK + viewport
        if (head != null) {
            val at = head.range.last + 1
            return without.substring(0, at) + prefix + without.substring(at)
        }
        return prefix + without
    }

    /**
     * A generated page may style only the body; if that gradient is not
     * painted, the WebView would otherwise show its black canvas.
     */
    private const val FALLBACK =
        "<style>html{background-color:#fff;}html,body{min-height:100vh;}</style>"
    private const val VIEWPORT = "<meta name=\"viewport\" content=\"width=device-width, initial-scale=1\">"
}
