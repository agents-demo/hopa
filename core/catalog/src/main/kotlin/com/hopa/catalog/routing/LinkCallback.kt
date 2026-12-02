package com.hopa.catalog.routing

/**
 * The answer an app sends back to `hopa://callback?requestId=...&status=...`.
 *
 * A deep link is navigation; this is the optional second half for an app that
 * can say what happened. HOPA stores the answer and reports it; it never
 * treats a missing callback as success.
 */
data class LinkCallback(
    val requestId: String,
    val status: String,
    val text: String?,
) {
    companion object {
        const val SCHEME = "hopa"
        const val HOST = "callback"

        private val STATUSES = setOf("ok", "denied", "failed", "cancelled", "opened")
        private const val MAX_TEXT = 500

        /** Parse a callback URI, or null when it is not a valid callback. */
        fun parse(uri: String?): LinkCallback? {
            if (uri.isNullOrBlank()) return null
            val parsed = runCatching { java.net.URI(uri.trim()) }.getOrNull() ?: return null
            if (!parsed.scheme.equals(SCHEME, true) || !parsed.host.equals(HOST, true)) {
                return null
            }
            val params = query(parsed.rawQuery)
            val requestId = params["requestId"]?.trim().orEmpty()
            if (requestId.isEmpty()) return null
            val status = params["status"]?.lowercase().orEmpty().ifBlank { "ok" }
            if (status !in STATUSES) return null
            return LinkCallback(
                requestId = requestId,
                status = status,
                text = params["text"]?.take(MAX_TEXT),
            )
        }

        private fun query(raw: String?): Map<String, String> {
            if (raw.isNullOrBlank()) return emptyMap()
            return raw.split('&').mapNotNull { part ->
                val key = part.substringBefore('=', "").trim()
                if (key.isEmpty()) return@mapNotNull null
                val value = part.substringAfter('=', "")
                key to runCatching { java.net.URLDecoder.decode(value, "UTF-8") }
                    .getOrDefault(value)
            }.toMap()
        }
    }
}
