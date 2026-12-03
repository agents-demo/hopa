package com.hopa.backend.board.client

/** One device of this device's group as `GET /v1/devices` lists it: whose it is, and whether it still counts. */
data class GroupDevice(
    val id: String,
    val memberId: String,
    val revoked: Boolean,
    val current: Boolean,
    /** Base64url X25519 public key for a live device; null when absent. */
    val publicKey: String? = null,
)
