package com.hopa.backend.board.client

/**
 * Where the private key should go now (D16, D17): the devices of members holding `board.private`
 * that this device may wrap for ([wrap]: their keys are verified), and those it may not yet
 * ([unverified]: the person compares [KeyFingerprint]s on both screens first). This device is in
 * neither: it holds the key already.
 */
data class WrapTargets(
    val wrap: List<VerifiedDevice>,
    val unverified: List<String>,
)
