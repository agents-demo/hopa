package com.hopa.backend.devices

/**
 * One device of the caller's household, as `GET /v1/devices` lists it. The
 * server's own `DeviceView` is the same shape; this copy is what the clients
 * can see, because the service module owns that class.
 */
data class HouseholdDevice(
    val id: String,
    val memberId: String,
    val platform: String,
    val name: String,
    val lastSeenAt: String? = null,
    val revokedAt: String? = null,
    val current: Boolean = false,
)
