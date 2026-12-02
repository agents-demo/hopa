package com.hopa.stores

import java.net.URI
import java.net.URLDecoder

/**
 * Reads the authorization response from the redirect URI.
 *
 * Only the query is read: `code`, `state` and `error`. The caller compares the
 * state with the one it generated; this parser never decides whether a flow is
 * valid, and it never logs the code.
 */
object OAuthRedirects {
    fun parse(uri: String?): OAuthRedirect? {
        val text = uri.orEmpty().trim()
        if (text.isEmpty()) {
            return null
        }
        val query = runCatching { URI(text).rawQuery }.getOrNull().orEmpty()
        if (query.isBlank()) {
            return null
        }
        val values = query.split('&').mapNotNull { pair ->
            val index = pair.indexOf('=')
            if (index <= 0) {
                null
            } else {
                decode(pair.substring(0, index)) to decode(pair.substring(index + 1))
            }
        }.toMap()
        val code = values["code"].orEmpty()
        val error = values["error"].orEmpty()
        if (code.isBlank() && error.isBlank()) {
            return null
        }
        return OAuthRedirect(
            code = code,
            state = values["state"].orEmpty(),
            error = error,
        )
    }

    private fun decode(value: String): String = runCatching { URLDecoder.decode(value, "UTF-8") }.getOrDefault(value)
}
