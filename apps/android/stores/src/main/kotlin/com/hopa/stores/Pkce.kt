package com.hopa.stores

import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64

/**
 * PKCE (RFC 7636), S256 only.
 *
 * The verifier is 32 random bytes in base64url (43 characters), the challenge
 * is its SHA-256 in base64url without padding. `state` and `nonce` are random
 * handles the caller stores next to the pending link; they are not secrets and
 * are never persisted after the flow.
 */
object Pkce {
    fun verifier(random: SecureRandom = SecureRandom()): String {
        val bytes = ByteArray(32).also(random::nextBytes)
        return encode(bytes)
    }

    fun challenge(verifier: String): String {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(verifier.toByteArray(Charsets.US_ASCII))
        return encode(digest)
    }

    fun state(random: SecureRandom = SecureRandom()): String = handle(random)

    fun nonce(random: SecureRandom = SecureRandom()): String = handle(random)

    private fun handle(random: SecureRandom): String {
        val bytes = ByteArray(16).also(random::nextBytes)
        return encode(bytes)
    }

    private fun encode(bytes: ByteArray): String = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
}
