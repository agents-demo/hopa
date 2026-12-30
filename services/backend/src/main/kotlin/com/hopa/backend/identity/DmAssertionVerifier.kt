package com.hopa.backend.identity

import com.hopa.backend.log.EventLog
import java.math.BigInteger
import java.nio.charset.StandardCharsets
import java.time.Instant
import java.util.Base64
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.longOrNull

/** The contract's log-reason vocabulary; never returned in an HTTP body. */
enum class DmRejectReason(val wire: String) {
    SIGNATURE("signature"),
    EXPIRED("expired"),
    AUDIENCE("audience"),
    ISSUER("issuer"),
    KID("kid"),
    REPLAY("replay"),
    MALFORMED("malformed"),
}

/** The verified identity of a DigitalMate assertion. */
data class DmIdentity(
    val issuer: String,
    val subject: String,
    val jti: String,
    val expiresAt: Instant,
    val name: String?,
)

sealed interface DmVerification {
    data class Accepted(val identity: DmIdentity) : DmVerification
    data class Rejected(val reason: DmRejectReason) : DmVerification
}

/**
 * Verifies a DigitalMate identity assertion (contract dm-identity-assertion.md).
 *
 * [verify] takes the [AssertionUsesStore] bound to the caller's transaction so
 * T205 records the `jti` inside its single exchange transaction. The replay row
 * lives until `exp + 60 s` (the leeway), while [DmIdentity.expiresAt] keeps the
 * raw assertion `exp`. Failures log only the reason and, when the payload was
 * parsed, a SHA-256 hash of `sub`.
 */
class DmAssertionVerifier(
    private val issuer: String,
    private val keys: DmKeySet,
    private val clock: () -> Instant = Instant::now,
    private val log: EventLog = EventLog.None,
) {
    fun verify(assertion: String, uses: AssertionUsesStore): DmVerification {
        val firstDot = assertion.indexOf('.')
        val secondDot = if (firstDot < 0) -1 else assertion.indexOf('.', firstDot + 1)
        if (
            firstDot <= 0 ||
            secondDot <= firstDot + 1 ||
            assertion.indexOf('.', secondDot + 1) != -1
        ) {
            return reject(DmRejectReason.MALFORMED)
        }
        val headerSegment = assertion.substring(0, firstDot)
        val payloadSegment = assertion.substring(firstDot + 1, secondDot)
        val signatureSegment = assertion.substring(secondDot + 1)

        val headerBytes = decodeSegment(headerSegment) ?: return reject(DmRejectReason.MALFORMED)
        val payloadBytes = decodeSegment(payloadSegment) ?: return reject(DmRejectReason.MALFORMED)
        val signatureBytes = decodeSegment(signatureSegment) ?: return reject(DmRejectReason.MALFORMED)
        val header = parseObject(headerBytes) ?: return reject(DmRejectReason.MALFORMED)
        val claims = parseObject(payloadBytes) ?: return reject(DmRejectReason.MALFORMED)
        val subjectForLog = (claims["sub"] as? JsonPrimitive)?.takeIf { it.isString }?.content

        val alg = (header["alg"] as? JsonPrimitive)?.takeIf { it.isString }?.content
        if (alg != "EdDSA") return reject(DmRejectReason.MALFORMED, subjectForLog)
        val typElement = header["typ"]
        if (typElement != null && typElement !is JsonNull) {
            val typ = (typElement as? JsonPrimitive)?.takeIf { it.isString }?.content
            if (typ != "JWT") return reject(DmRejectReason.MALFORMED, subjectForLog)
        }
        val kid = (header["kid"] as? JsonPrimitive)?.takeIf { it.isString }?.content
        if (kid.isNullOrEmpty()) return reject(DmRejectReason.KID, subjectForLog)
        val key = try {
            keys.key(kid)
        } catch (_: DmJwksException) {
            null
        } ?: return reject(DmRejectReason.KID, subjectForLog)

        val signingInput = "$headerSegment.$payloadSegment".toByteArray(StandardCharsets.US_ASCII)
        if (!key.verify(signingInput, signatureBytes)) {
            return reject(DmRejectReason.SIGNATURE, subjectForLog)
        }

        val iss = (claims["iss"] as? JsonPrimitive)?.takeIf { it.isString }?.content
        if (iss != issuer) return reject(DmRejectReason.ISSUER, subjectForLog)
        val aud = (claims["aud"] as? JsonPrimitive)?.takeIf { it.isString }?.content
        if (aud != AUDIENCE) return reject(DmRejectReason.AUDIENCE, subjectForLog)

        val sub = (claims["sub"] as? JsonPrimitive)?.takeIf { it.isString }?.content
        if (sub == null || !validSubject(sub)) {
            return reject(DmRejectReason.MALFORMED, subjectForLog)
        }

        val now = clock().epochSecond
        val iat = integerClaim(claims["iat"]) ?: return reject(DmRejectReason.MALFORMED, subjectForLog)
        val exp = integerClaim(claims["exp"]) ?: return reject(DmRejectReason.MALFORMED, subjectForLog)
        if (iat > now + LEEWAY_SECONDS) return reject(DmRejectReason.EXPIRED, subjectForLog)
        if (exp < now - LEEWAY_SECONDS) return reject(DmRejectReason.EXPIRED, subjectForLog)
        if (exp <= iat) return reject(DmRejectReason.EXPIRED, subjectForLog)
        if (BigInteger.valueOf(exp).subtract(BigInteger.valueOf(iat)) > MAX_LIFETIME) {
            return reject(DmRejectReason.EXPIRED, subjectForLog)
        }

        val jti = (claims["jti"] as? JsonPrimitive)?.takeIf { it.isString }?.content
        if (jti == null || !validJti(jti)) return reject(DmRejectReason.MALFORMED, subjectForLog)

        val nameElement = claims["name"]
        val name: String? = if (nameElement == null || nameElement is JsonNull) {
            null
        } else {
            val primitive = nameElement as? JsonPrimitive
            if (primitive == null || !primitive.isString) {
                return reject(DmRejectReason.MALFORMED, subjectForLog)
            }
            if (primitive.content.codePointCount(0, primitive.content.length) > MAX_NAME_CHARS) {
                return reject(DmRejectReason.MALFORMED, subjectForLog)
            }
            primitive.content
        }

        val expiresAt = Instant.ofEpochSecond(exp)
        val replayExpiresAt = expiresAt.plusSeconds(LEEWAY_SECONDS)
        if (!uses.recordIfUnused(jti, replayExpiresAt, Instant.ofEpochSecond(now))) {
            return reject(DmRejectReason.REPLAY, subjectForLog)
        }
        return DmVerification.Accepted(
            DmIdentity(
                issuer = issuer,
                subject = sub,
                jti = jti,
                expiresAt = expiresAt,
                name = name,
            ),
        )
    }

    private fun reject(reason: DmRejectReason, subject: String? = null): DmVerification.Rejected {
        val fields = LinkedHashMap<String, String>()
        fields["reason"] = reason.wire
        if (subject != null) {
            fields["sub_hash"] = sha256Hex(subject.toByteArray(StandardCharsets.UTF_8))
        }
        log.event("dm_assertion_rejected", fields)
        return DmVerification.Rejected(reason)
    }

    private fun decodeSegment(segment: String): ByteArray? =
        try {
            Base64.getUrlDecoder().decode(segment)
        } catch (_: IllegalArgumentException) {
            null
        }

    private fun parseObject(bytes: ByteArray): JsonObject? =
        try {
            Json.parseToJsonElement(String(bytes, StandardCharsets.UTF_8)) as? JsonObject
        } catch (_: Exception) {
            null
        }

    private fun integerClaim(element: JsonElement?): Long? {
        val primitive = element as? JsonPrimitive ?: return null
        if (primitive is JsonNull || primitive.isString) return null
        return primitive.longOrNull
    }

    private fun validSubject(value: String): Boolean =
        value.toByteArray(StandardCharsets.UTF_8).size in 1..MAX_SUBJECT_BYTES &&
            SUBJECT_PATTERN.matches(value)

    private fun validJti(value: String): Boolean =
        value.toByteArray(StandardCharsets.UTF_8).size in MIN_JTI_BYTES..MAX_JTI_BYTES &&
            JTI_PATTERN.matches(value)

    private companion object {
        const val AUDIENCE = "hopa"
        const val LEEWAY_SECONDS = 60L
        const val MAX_SUBJECT_BYTES = 128
        const val MIN_JTI_BYTES = 16
        const val MAX_JTI_BYTES = 64
        const val MAX_NAME_CHARS = 100
        val MAX_LIFETIME = BigInteger.valueOf(300)
        val SUBJECT_PATTERN = Regex("[A-Za-z0-9._:-]+")
        val JTI_PATTERN = Regex("[A-Za-z0-9_-]+")
    }
}
