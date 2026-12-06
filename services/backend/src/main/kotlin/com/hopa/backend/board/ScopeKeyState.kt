package com.hopa.backend.board

/**
 * Where a scope's key stands in a group. [currentEpoch] is the highest
 * epoch with any wrap, or null when no wrap exists. [lastEpoch] is the highest
 * epoch the group has ever used, from the wraps and from the ops, so a
 * key whose wraps are all gone is still remembered by the ops written under it.
 * [lastOpEpoch] is the highest epoch an op carries, or null when the scope has
 * no op yet; a shared bootstrap at epoch 0 cannot tell "no op" from "an op at
 * epoch 0" by [lastEpoch] alone.
 *
 * `private` starts at the epoch after the last one used. `shared` is the
 * family group's old household key and always starts at 0 (ADR-0034 §3.13):
 * every existing board op carries that epoch, and a new group is created at it.
 */
data class ScopeKeyState(
    val scope: String,
    val currentEpoch: Int?,
    val lastEpoch: Int,
    val lastOpEpoch: Int? = null,
) {
    /** The epoch a bootstrap creates now; null while a current key exists. */
    val bootstrapEpoch: Int?
        get() = when {
            currentEpoch != null -> null
            scope == BoardScopes.SHARED -> 0
            else -> lastEpoch + 1
        }

    /**
     * The epoch whose ops a bootstrap leaves unreadable; null when nothing is
     * lost. A shared bootstrap creates a new epoch-0 key, so any existing
     * epoch-0 op becomes unreadable too.
     */
    val lostEpoch: Int?
        get() = when {
            currentEpoch != null -> null
            scope == BoardScopes.SHARED -> lastOpEpoch
            lastEpoch > 0 -> lastEpoch
            else -> null
        }
}
