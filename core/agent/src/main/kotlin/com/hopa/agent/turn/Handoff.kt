package com.hopa.agent.turn

/**
 * The few facts one app shows that the next app may need. They are read from
 * the screen the person is leaving, never invented, and are handed to the model
 * as one explicit note instead of hoping it remembers the previous tree.
 */
data class Handoff(
    val address: String = "",
    val date: String = "",
    val confirmation: String = "",
) {
    val empty: Boolean get() = address.isBlank() && date.isBlank() && confirmation.isBlank()

    val line: String
        get() = listOfNotNull(
            address.takeIf { it.isNotBlank() }?.let { "address=$it" },
            date.takeIf { it.isNotBlank() }?.let { "date=$it" },
            confirmation.takeIf { it.isNotBlank() }?.let { "confirmation=$it" },
        ).joinToString("; ")

    companion object {
        private val ADDRESS = Regex(
            """(?i)(?:\b\d{1,5}\s+[A-Za-z][A-Za-z0-9 .'\-]{2,40}?\s""" +
                """(?:Street|St|Avenue|Ave|Road|Rd|Boulevard|Blvd|Lane|Ln|Drive|Dr|""" +
                """Way|Court|Ct|Parkway|Pkwy|Highway|Hwy|Plaza|Square)\b""" +
                """|\b[A-Za-z][A-Za-z0-9 .'\-]{2,40}?\s""" +
                """(?:Street|St|Avenue|Ave|Road|Rd|Boulevard|Blvd|Lane|Ln|Drive|Dr|""" +
                """Way|Court|Ct|Parkway|Pkwy|Highway|Hwy|Plaza|Square)\s+\d{1,5}\b)""" +
                """(?:,\s*[A-Za-z][A-Za-z' .\-]{1,30})?""",
        )
        private val DATE = Regex(
            """\b(?:\d{4}-\d{2}-\d{2}|\d{1,2}[./]\d{1,2}[./]\d{2,4}|""" +
                """(?:Mon|Tue|Wed|Thu|Fri|Sat|Sun)[a-z]*,?\s+\d{1,2}\s+[A-Z][a-z]+)\b""",
            RegexOption.IGNORE_CASE,
        )
        private val CONFIRMATION = Regex(
            """(?i)\b(?:confirmation|booking|order|reservation|reference)\s*""" +
                """(?:#|number|id|code)\s*[:#]?\s*([A-Z0-9-]{4,})\b""",
        )

        fun of(text: String): Handoff = Handoff(
            address = ADDRESS.find(text)?.value?.trim().orEmpty(),
            date = DATE.find(text)?.value?.trim().orEmpty(),
            confirmation = CONFIRMATION.find(text)?.groupValues?.getOrNull(1).orEmpty(),
        )
    }
}
