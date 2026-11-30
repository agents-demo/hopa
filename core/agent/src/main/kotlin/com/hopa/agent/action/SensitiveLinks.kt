package com.hopa.agent.action

/**
 * A link that spends money, sends a message, calls or installs: opening it is a
 * sensitive action, not plain navigation. Web links and the chat deep links
 * (WhatsApp, Telegram, Maps) stay allowed.
 */
internal object SensitiveLinks {

    private val SCHEMES = setOf(
        "tel",
        "sms",
        "mailto",
        "market",
        "uber",
        "lyft",
        "bit",
        "paybox",
    )

    fun isSensitive(url: String?): Boolean {
        if (url.isNullOrBlank()) {
            return false
        }
        return url.trim().substringBefore(':').lowercase() in SCHEMES
    }
}
