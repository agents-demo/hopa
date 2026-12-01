package com.hopa.backend.board.client

/** One device of this device's group as `GET /v1/devices` lists it: whose it is, and whether it still counts. */
data class GroupDevice(
    val id: String,
    val memberId: String,
    val revoked: Boolean,
    val current: Boolean,
)
