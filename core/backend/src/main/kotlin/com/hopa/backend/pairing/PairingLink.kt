package com.hopa.backend.pairing

/**
 * The three values a pairing QR carries: the group it joins, the
 * single-use session, and the gateway socket the phone will connect to.
 */
data class PairingLink(
    val groupId: String,
    val session: String,
    val gatewayUrl: String,
)
