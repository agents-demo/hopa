package com.hopa.agent.snapshot

import kotlinx.serialization.Serializable

/**
 * Where a task stopped: the app, the redacted screen and the state a person
 * would expect to find on return. `expiresAt` makes a stale snapshot unusable
 * instead of offering a screen the app has already left.
 */
@Serializable
data class Snapshot(
    val goal: String,
    val app: String,
    val screen: String,
    val state: String = "",
    val at: Long,
    val expiresAt: Long,
) {
    fun fresh(now: Long): Boolean = expiresAt > now
}
