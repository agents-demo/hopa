package com.hopa.linkhost.support

import com.hopa.backend.identity.DmJwks
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.nio.charset.StandardCharsets
import java.security.KeyFactory
import java.security.PrivateKey
import java.security.Signature
import java.security.spec.PKCS8EncodedKeySpec
import java.util.Base64
import java.util.UUID

/** Builds TEST-ONLY assertions from the committed fixture seed; no real key is used. */
class DmTestSigner {
    val fixture: JsonObject = Json.parseToJsonElement(
        requireNotNull(javaClass.getResource("/fixtures/dm-assertion.json")) { "fixture missing" }.readText(),
    ).jsonObject
    val issuer: String = fixture["issuer"]!!.jsonPrimitive.content
    val kid: String = fixture["testKey"]!!.jsonObject["kid"]!!.jsonPrimitive.content
    val jwksJson: String = fixture["jwks"]!!.toString()
    val jwks: DmJwks = DmJwks.fromJson(jwksJson)

    private val privateKey: PrivateKey = run {
        val seed = Base64.getUrlDecoder().decode(
            fixture["testKey"]!!.jsonObject["seed"]!!.jsonPrimitive.content,
        )
        KeyFactory.getInstance("EdDSA").generatePrivate(PKCS8EncodedKeySpec(ED25519_PKCS8_PREFIX + seed))
    }

    fun assertion(
        subject: String,
        jti: String = newJti(),
        iat: Long = DEFAULT_NOW,
        exp: Long = iat + 120,
        issuer: String = this.issuer,
        audience: String = "hopa",
        kid: String = this.kid,
        name: String? = null,
        alg: String = "EdDSA",
    ): String {
        val header = buildJsonObject {
            put("alg", alg)
            put("typ", "JWT")
            put("kid", kid)
        }
        val claims = buildJsonObject {
            put("iss", issuer)
            put("aud", audience)
            put("sub", subject)
            put("iat", iat)
            put("exp", exp)
            put("jti", jti)
            if (name != null) put("name", name)
        }
        val encoder = Base64.getUrlEncoder().withoutPadding()
        val headerSegment = encoder.encodeToString(header.toString().toByteArray(StandardCharsets.UTF_8))
        val claimsSegment = encoder.encodeToString(claims.toString().toByteArray(StandardCharsets.UTF_8))
        val signingInput = "$headerSegment.$claimsSegment".toByteArray(StandardCharsets.US_ASCII)
        val signature = Signature.getInstance("EdDSA").run {
            initSign(privateKey)
            update(signingInput)
            sign()
        }
        return "$headerSegment.$claimsSegment.${encoder.encodeToString(signature)}"
    }

    /** A fresh assertion minted at the real wall clock, valid for [ttlSeconds]. */
    fun liveAssertion(subject: String, ttlSeconds: Long = 120, name: String? = null): String {
        val now = System.currentTimeMillis() / 1000
        return assertion(subject = subject, jti = newJti(), iat = now, exp = now + ttlSeconds, name = name)
    }

    companion object {
        const val DEFAULT_NOW = 1_795_000_000L

        fun newJti(): String = UUID.randomUUID().toString().replace("-", "")

        fun uniqueSubject(prefix: String = "sub"): String = "$prefix-" + UUID.randomUUID().toString().replace("-", "")

        val ED25519_PKCS8_PREFIX = byteArrayOf(
            0x30, 0x2e, 0x02, 0x01, 0x00, 0x30, 0x05, 0x06, 0x03, 0x2b, 0x65, 0x70, 0x04, 0x22, 0x04, 0x20,
        )
    }
}
