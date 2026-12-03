package com.hopa.catalog.share

/**
 * What a shared selection is, when that is enough to offer a next step.
 *
 * The classifier is deliberately conservative: a false "Navigate" on a shopping
 * list is worse than no suggestion. A plain relay keeps Android's own share
 * sheet, and [actions] returns nothing for text it does not recognise.
 *
 * The suggestions are prompts, not hidden intents: a tap sends one sentence
 * through the normal turn, where the same approval and screen rules apply.
 */
object SharedText {
    private val URL = Regex("""https?://[^\s<>"']+""", RegexOption.IGNORE_CASE)
    private val COORDINATES = Regex("""-?\d{1,2}\.\d{3,}\s*,\s*-?\d{1,3}\.\d{3,}""")
    private val STREET = Regex(
        """\b\d{1,5}\s+[A-Za-z][A-Za-z0-9 .'\-]{2,40}?\s""" +
            """(?:Street|St|Avenue|Ave|Road|Rd|Boulevard|Blvd|Lane|Ln|Drive|Dr|""" +
            """Way|Court|Ct|Parkway|Pkwy|Highway|Hwy|Plaza|Square)\b""",
        RegexOption.IGNORE_CASE,
    )
    private val PHONE = Regex("""(?<![\w])\+?\d[\d\s().\-]{7,}\d(?![\w])""")
    private val DATE = Regex("""\b(?:\d{4}-\d{2}-\d{2}|\d{1,2}[./]\d{1,2}[./]\d{2,4})\b""")
    private val TIME = Regex("""\b\d{1,2}:\d{2}\b""")
    private val DAY = Regex(
        """\b(?:tomorrow|today|next (?:monday|tuesday|wednesday|thursday|friday|""" +
            """saturday|sunday)|(?:monday|tuesday|wednesday|thursday|friday|""" +
            """saturday|sunday))\b""",
        RegexOption.IGNORE_CASE,
    )

    private const val MAX_TEXT = 2_000

    fun actions(text: String): List<SharedAction> {
        val raw = text.trim()
        if (raw.isEmpty() || raw.length > MAX_TEXT) {
            return emptyList()
        }
        val url = URL.find(raw)?.value?.trimEnd('.', ',', ';', ')', ']', '}')
        val rest = if (url == null) raw else raw.replace(url, " ")
        val found = mutableListOf<SharedAction>()

        if (url != null) {
            found += SharedAction("Open link", "Open $url")
        } else {
            val address = COORDINATES.find(rest)?.value ?: STREET.find(rest)?.value
            if (address != null) {
                found += SharedAction("Navigate", "Navigate to ${address.trim()}")
            }
        }

        phone(rest)?.let { found += SharedAction("Call", "Call $it") }

        whenText(rest)?.let { found += SharedAction("Add event", "Add an event on $it") }

        return found.distinctBy { it.label }.take(2)
    }

    private fun phone(text: String): String? =
        PHONE.findAll(text)
            .map { it.value.trim() }
            .firstOrNull { value -> value.count { it.isDigit() } in 9..15 }

    private fun whenText(text: String): String? {
        val date = DATE.find(text)?.value
        val time = TIME.find(text)?.value
        val day = DAY.find(text)?.value
        return when {
            date != null && time != null -> "$date at $time"
            date != null -> date
            day != null && time != null -> "$day at $time"
            day != null -> day
            time != null -> time
            else -> null
        }
    }
}
