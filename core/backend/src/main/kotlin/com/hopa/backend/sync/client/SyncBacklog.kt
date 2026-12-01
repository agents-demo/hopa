package com.hopa.backend.sync.client

import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull

/** Pure helpers an app uses to build its push batch. */
object SyncBacklog {
    /** Turns per thread in ascending `at` (the payload's), tie by turn id. */
    fun orderTurns(turns: List<SyncDraft>): List<SyncDraft> = turns.sortedWith(
        compareBy<SyncDraft>({ it.threadId }, { atOf(it) }, { it.turnId.orEmpty() }),
    )

    /**
     * Deterministic id for a title push: `"<threadId>:<updatedAt>:<deviceId>"`.
     *
     * [updatedAt] is the thread's revision, which a rename or a delete bumps, so
     * renaming A→B→A produces three distinct ids: the server must not dedupe the
     * third one against the first. It is deliberately not the title content, at
     * the cost that two edits ending on the same string at the same revision
     * (which the store prevents) would collide.
     *
     * The caller decides whether a title needs pushing at all: a title already
     * recorded as synced must not be sent again just because a message bumped
     * `updatedAt`.
     */
    fun titleOpId(threadId: String, updatedAt: Long, deviceId: String): String = "$threadId:$updatedAt:$deviceId"

    /**
     * Deterministic id for a tombstone: `"<threadId>:deleted:<deletedAt>:<deviceId>"`.
     * A deletion is final in v0, so the deletion time is what identifies it; a
     * thread deleted again (were restore ever added) would need a newer time.
     */
    fun tombstoneOpId(threadId: String, deletedAt: Long, deviceId: String): String =
        "$threadId:$DELETED:$deletedAt:$deviceId"

    private fun atOf(draft: SyncDraft): Long = draft.payload["at"]?.jsonPrimitive?.longOrNull ?: draft.clientAt

    private const val DELETED = "deleted"
}
