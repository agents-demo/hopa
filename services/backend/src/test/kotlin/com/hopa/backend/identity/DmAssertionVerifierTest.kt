package com.hopa.backend.identity

import com.hopa.backend.log.EventLog
import com.hopa.backend.log.JsonEventLog
import java.nio.charset.StandardCharsets
import java.security.KeyFactory
import java.security.MessageDigest
import java.security.PrivateKey
import java.security.Signature
import java.security.spec.PKCS8EncodedKeySpec
import java.time.Instant
import java.util.Base64
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.fail

/**
 * Replays the committed DigitalMate assertion fixtures (T202) against the
 * verifier at the fixture clock, plus the failure-logging contract.
 */
class DmAssertionVerifierTest {
    private val fixture = loadFixture()
    private val now = Instant.ofEpochSecond(fixture["now"]!!.jsonPrimitive.long)
    private val issuer = fixture["issuer"]!!.jsonPrimitive.content
    private val jwks = DmJwks.fromJson(fixture["jwks"]!!.toString())
    private val validCase = fixture["cases"]!!.jsonArray
        .map { it.jsonObject }
        .single { it["name"]!!.jsonPrimitive.content == "valid" }
    private val signer: PrivateKey by lazy {
        val seed = Base64.getUrlDecoder().decode(
            fixture["testKey"]!!.jsonObject["seed"]!!.jsonPrimitive.content,
        )
        KeyFactory.getInstance("EdDSA").generatePrivate(PKCS8EncodedKeySpec(ED25519_PKCS8_PREFIX + seed))
    }

    private class MemoryAssertionUses : AssertionUsesStore {
        val rows = mutableMapOf<String, Instant>()

        override fun recordIfUnused(jti: String, expiresAt: Instant, now: Instant): Boolean {
            rows.entries.removeAll { !it.value.isAfter(now) }
            if (jti in rows) return false
            rows[jti] = expiresAt
            return true
        }
    }

    @Test
    fun `replays all 32 fixture cases with the expected accept or reject reason`() {
        val cases = fixture["cases"]!!.jsonArray
        assertEquals(32, cases.size)

        val uses = MemoryAssertionUses()
        val verifier = DmAssertionVerifier(issuer = issuer, keys = jwks, clock = { now })
        var accepted = 0
        var rejected = 0

        for (element in cases) {
            val case = element.jsonObject
            val name = case["name"]!!.jsonPrimitive.content
            val assertion = case["assertion"]!!.jsonPrimitive.content
            val result = verifier.verify(assertion, uses)
            when (case["expect"]!!.jsonPrimitive.content) {
                "accept" -> {
                    val ok = result as? DmVerification.Accepted
                        ?: fail("$name: expected accept, got $result")
                    val claims = case["claims"]!!.jsonObject
                    assertEquals(claims["sub"]!!.jsonPrimitive.content, ok.identity.subject, name)
                    assertEquals(claims["jti"]!!.jsonPrimitive.content, ok.identity.jti, name)
                    assertEquals(
                        Instant.ofEpochSecond(claims["exp"]!!.jsonPrimitive.long),
                        ok.identity.expiresAt,
                        name,
                    )
                    assertEquals(issuer, ok.identity.issuer, name)
                    val expectedName = claims["name"]?.takeIf { it !is JsonNull }?.jsonPrimitive?.content
                    assertEquals(expectedName, ok.identity.name, name)
                    accepted += 1
                }

                "reject" -> {
                    val bad = result as? DmVerification.Rejected
                        ?: fail("$name: expected reject, got $result")
                    val expected = case["reason"]!!.jsonPrimitive.content
                    assertEquals(expected, bad.reason.wire, "$name (${case["rule"]})")
                    rejected += 1
                }

                else -> fail("$name: unknown expect value")
            }
        }

        assertEquals(10, accepted)
        assertEquals(22, rejected)
    }

    @Test
    fun `a rejection logs only the reason and a hash of a parsed subject`() {
        val events = mutableListOf<Pair<String, Map<String, String>>>()
        val log = EventLog { name, fields -> events += name to fields }
        val verifier = DmAssertionVerifier(issuer = issuer, keys = jwks, clock = { now }, log = log)
        val uses = MemoryAssertionUses()
        val assertion = caseAssertion("wrong-issuer")

        val result = verifier.verify(assertion, uses)
        assertEquals(DmRejectReason.ISSUER, (result as DmVerification.Rejected).reason)

        val (eventName, fields) = events.single()
        assertEquals("dm_assertion_rejected", eventName)
        assertEquals(setOf("reason", "sub_hash"), fields.keys)
        assertEquals("issuer", fields["reason"])
        assertEquals(sha256Hex("local-principal".toByteArray()), fields["sub_hash"])
        assertFalse(fields.values.any { it.contains("local-principal") })
        assertFalse(fields.values.any { it.contains(assertion) })

        val malformed = verifier.verify(caseAssertion("malformed-jws"), uses)
        assertEquals(DmRejectReason.MALFORMED, (malformed as DmVerification.Rejected).reason)
        val malformedFields = events.last().second
        assertEquals(mapOf("reason" to "malformed"), malformedFields)
    }

    @Test
    fun `the JSON log line never contains the assertion, signature, or raw subject`() {
        val lines = mutableListOf<String>()
        val verifier = DmAssertionVerifier(
            issuer = issuer,
            keys = jwks,
            clock = { now },
            log = JsonEventLog(out = { lines += it }, clock = { 0 }),
        )
        val assertion = caseAssertion("bad-signature")

        val result = verifier.verify(assertion, MemoryAssertionUses())
        assertEquals(DmRejectReason.SIGNATURE, (result as DmVerification.Rejected).reason)

        val line = lines.single()
        assertTrue(line.contains("\"reason\":\"signature\""), line)
        assertFalse(line.contains("attacker-sub"), line)
        assertFalse(line.contains(assertion), line)
        assertFalse(line.contains(assertion.split('.').last()), line)
        assertNotNull(sha256Hex("attacker-sub".toByteArray()))
        assertTrue(line.contains(sha256Hex("attacker-sub".toByteArray())), line)
    }

    @Test
    fun `an assertion accepted within leeway is refused as replay even after a sweep`() {
        // The valid fixture assertion expires at fixture now + 120. At now + 150
        // its exp is 30 s past, so it is accepted only through the 60 s leeway.
        val at = now.plusSeconds(150)
        val verifier = DmAssertionVerifier(issuer = issuer, keys = jwks, clock = { at })
        val uses = MemoryAssertionUses()
        val valid = caseAssertion("valid")

        val first = verifier.verify(valid, uses)
        val accepted = first as? DmVerification.Accepted ?: fail("expected accept, got $first")
        assertEquals(Instant.ofEpochSecond(now.epochSecond + 120), accepted.identity.expiresAt)

        val immediate = verifier.verify(valid, uses)
        assertEquals(
            DmRejectReason.REPLAY,
            (immediate as? DmVerification.Rejected)?.reason ?: fail("expected replay, got $immediate"),
        )

        // An accepted insert triggers the store's sweep.
        val other = verifier.verify(caseAssertion("iat-within-leeway"), uses)
        assertTrue(other is DmVerification.Accepted, "expected accept, got $other")

        val later = verifier.verify(valid, uses)
        assertEquals(
            DmRejectReason.REPLAY,
            (later as? DmVerification.Rejected)?.reason ?: fail("expected replay, got $later"),
        )
    }

    @Test
    fun `a normal assertion is still replay at exp plus 40 and a new assertion still works`() {
        var at = now.plusSeconds(120) // the valid fixture assertion's exp
        val verifier = DmAssertionVerifier(issuer = issuer, keys = jwks, clock = { at })
        val uses = MemoryAssertionUses()
        val valid = caseAssertion("valid")

        val first = verifier.verify(valid, uses)
        assertTrue(first is DmVerification.Accepted, "expected accept, got $first")

        at = at.plusSeconds(40)
        val retry = verifier.verify(valid, uses)
        assertEquals(
            DmRejectReason.REPLAY,
            (retry as? DmVerification.Rejected)?.reason ?: fail("expected replay, got $retry"),
        )

        val fresh = verifier.verify(caseAssertion("lifetime-at-300"), uses)
        assertTrue(fresh is DmVerification.Accepted, "expected a new assertion to work, got $fresh")
    }

    @Test
    fun `records replay expiry as exp plus the leeway while identity expiry stays raw`() {
        val recorded = mutableListOf<Pair<String, Instant>>()
        val uses = object : AssertionUsesStore {
            override fun recordIfUnused(jti: String, expiresAt: Instant, now: Instant): Boolean {
                recorded += jti to expiresAt
                return true
            }
        }
        val verifier = DmAssertionVerifier(issuer = issuer, keys = jwks, clock = { now })

        val result = verifier.verify(caseAssertion("valid"), uses)
        val accepted = result as? DmVerification.Accepted ?: fail("expected accept, got $result")
        val rawExp = Instant.ofEpochSecond(now.epochSecond + 120)
        assertEquals(rawExp, accepted.identity.expiresAt)
        assertEquals(
            listOf("a1b2c3d4e5f60718293a4b5c" to rawExp.plusSeconds(60)),
            recorded,
        )
    }

    @Test
    fun `float or string iat and exp are malformed`() {
        val verifier = DmAssertionVerifier(issuer = issuer, keys = jwks, clock = { now })
        val header = validCase["header"]!!.jsonObject
        val baseClaims = validCase["claims"]!!.jsonObject

        val control = verifier.verify(sign(header, baseClaims), MemoryAssertionUses())
        assertTrue(control is DmVerification.Accepted, "signing helper produced a rejection: $control")

        val variants = listOf(
            "iat" to JsonPrimitive(now.epochSecond.toDouble() + 0.5),
            "iat" to JsonPrimitive(now.epochSecond.toString()),
            "exp" to JsonPrimitive(now.epochSecond + 120.5),
            "exp" to JsonPrimitive((now.epochSecond + 120).toString()),
        )
        val uses = MemoryAssertionUses()
        for ((claim, value) in variants) {
            val claims = JsonObject(baseClaims.toMutableMap().apply { put(claim, value) })
            val assertion = sign(header, claims)
            val result = verifier.verify(assertion, uses)
            val rejected = result as? DmVerification.Rejected
                ?: fail("$claim=$value: expected malformed, got $result")
            assertEquals(DmRejectReason.MALFORMED, rejected.reason, "$claim=$value")
        }
    }

    private fun sign(header: JsonObject, claims: JsonObject): String {
        val encoder = Base64.getUrlEncoder().withoutPadding()
        val headerSegment = encoder.encodeToString(header.toString().toByteArray(StandardCharsets.UTF_8))
        val claimsSegment = encoder.encodeToString(claims.toString().toByteArray(StandardCharsets.UTF_8))
        val signingInput = "$headerSegment.$claimsSegment".toByteArray(StandardCharsets.US_ASCII)
        val signature = Signature.getInstance("EdDSA").run {
            initSign(signer)
            update(signingInput)
            sign()
        }
        return "$headerSegment.$claimsSegment.${encoder.encodeToString(signature)}"
    }

    private fun caseAssertion(name: String): String {
        val case = fixture["cases"]!!.jsonArray
            .map { it.jsonObject }
            .single { it["name"]!!.jsonPrimitive.content == name }
        return case["assertion"]!!.jsonPrimitive.content
    }

    private fun sha256Hex(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    private fun loadFixture() =
        Json.parseToJsonElement(
            requireNotNull(javaClass.getResource("/fixtures/dm-assertion.json")) { "fixture missing" }.readText(),
        ).jsonObject

    private companion object {
        val ED25519_PKCS8_PREFIX = byteArrayOf(
            0x30, 0x2e, 0x02, 0x01, 0x00, 0x30, 0x05, 0x06, 0x03, 0x2b, 0x65, 0x70, 0x04, 0x22, 0x04, 0x20,
        )
    }
}
