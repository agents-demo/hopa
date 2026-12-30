package com.hopa.backend.identity

import com.hopa.backend.log.EventLog
import com.hopa.backend.log.JsonEventLog
import java.security.MessageDigest
import java.time.Instant
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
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
}
