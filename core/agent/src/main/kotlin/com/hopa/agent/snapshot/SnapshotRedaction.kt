package com.hopa.agent.snapshot

/**
 * Secrets never reach the snapshot file. A card number, an OTP, a bearer token
 * or a long hex secret is replaced before the text is written, so the store
 * cannot leak what the screen showed.
 */
object SnapshotRedaction {
    private val CARD = Regex("""\b(?:\d[ -]?){13,19}\b""")
    private val OTP = Regex("""(?i)\b(?:code|otp|verification|pin)\D{0,10}(\d{4,8})\b""")
    private val TOKEN = Regex("""(?i)\b(?:bearer|token|password|passcode)\s*[:=]?\s*\S{6,}""")
    private val HEX = Regex("""\b[A-Fa-f0-9]{32,}\b""")
    private const val MASK = "[redacted]"

    fun clean(text: String): String {
        var value = CARD.replace(text, MASK)
        value = OTP.replace(value) { match ->
            match.value.replace(match.groupValues[1], MASK)
        }
        value = TOKEN.replace(value, MASK)
        return HEX.replace(value, MASK)
    }
}
