package com.hopa.backend.pairing

/**
 * What a claimed pairing leaves the phone with. The gateway URL travels with
 * the tokens so a reconnect never has to read the pairing text again.
 */
data class BackendCredentials(
    val deviceId: String,
    val groupId: String,
    val accessToken: String,
    val refreshToken: String,
    val expiresAt: String,
    val gatewayUrl: String,
) {
    /** Tokens are bearer capabilities: a log line must never carry them. */
    override fun toString(): String = "BackendCredentials(deviceId=$deviceId, groupId=$groupId, " +
        "accessToken=<redacted>, refreshToken=<redacted>, expiresAt=$expiresAt, " +
        "gatewayUrl=$gatewayUrl)"
}
