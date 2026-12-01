package com.hopa.backend.sync.client

/**
 * What one [SyncEngine.pull] did. [skipped] lists the seqs that were not applied
 * because the op was unusable: an unknown kind, or a known kind whose decrypted
 * payload has a shape or value problem. A skipped op still advances the cursor,
 * so it cannot wedge the member's log.
 *
 * A duplicate turn is not a skip: the store already holds it, so nothing was
 * lost. [ignored] counts ops the caller told the engine to step over (typically
 * this device's own ops replayed by the gateway); they are not skips either.
 */
data class SyncReport(
    val applied: Int,
    val skipped: List<Long>,
    val ignored: Int = 0,
)
