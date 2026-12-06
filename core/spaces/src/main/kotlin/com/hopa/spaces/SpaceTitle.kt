package com.hopa.spaces

/** A readable title for the library, derived from the prompt. */
object SpaceTitle {
    private const val MAX = 48
    private val titleTag = Regex("(?is)<title[^>]*>(.*?)</title>")
    private val h1Tag = Regex("(?is)<h1[^>]*>(.*?)</h1>")
    private val tags = Regex("(?is)<[^>]+>")
    private val spaces = Regex("\\s+")

    fun fromPrompt(prompt: String): String = clean(prompt).ifBlank { "Untitled Space" }

    /** The game's own <title> or <h1>, which is better than the prompt. */
    fun fromHtml(html: String): String? {
        val raw = titleTag.find(html)?.groupValues?.get(1)
            ?: h1Tag.find(html)?.groupValues?.get(1)
            ?: return null
        return clean(raw).takeIf { it.isNotBlank() }
    }

    private fun clean(value: String): String {
        val text = tags.replace(value, " ")
            .replace("&amp;", "&")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&quot;", "\"")
            .replace("&#39;", "'")
            .replace(spaces, " ")
            .trim()
        return if (text.length <= MAX) text else text.take(MAX).trimEnd() + "…"
    }
}
