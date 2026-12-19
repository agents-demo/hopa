package com.hopa.embed.overlay

/**
 * Host settings for the floating entry: whether a fresh install shows it and
 * how long an overlay approval waits before it is denied. Chat turns keep the
 * gateway's own timeout; the overlay timeout is applied only for its run.
 */
data class FloatingConfig @JvmOverloads constructor(
    val defaultEnabled: Boolean = true,
    val approvalTimeoutMillis: Long = 150_000L,
)
