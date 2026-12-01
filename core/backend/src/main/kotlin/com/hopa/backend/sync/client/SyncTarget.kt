package com.hopa.backend.sync.client

/**
 * What an app's local store must offer for [SyncEngine] to apply remote ops.
 * The store owns the merge rules that need local state (turn dedupe and the
 * tombstone rule), so the engine can stay stateless.
 */
interface SyncTarget {
    /** True when this device already holds the turn (dedupe by turn id). */
    suspend fun hasTurn(threadId: String, turnId: String): Boolean

    suspend fun appendTurn(threadId: String, turnId: String, role: String, text: String, at: Long)

    /**
     * A tombstone (deletedAt > 0) hides the thread; deleted threads never take a
     * title. [title] `null` means "no title change", never "clear the title".
     */
    suspend fun applyThread(threadId: String, title: String?, deletedAt: Long, clientAt: Long)
}
