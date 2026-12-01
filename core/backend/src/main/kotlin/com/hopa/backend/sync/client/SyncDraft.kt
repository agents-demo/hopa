package com.hopa.backend.sync.client

import kotlinx.serialization.json.JsonObject

/**
 * A local change waiting to be sealed and pushed.
 *
 * [payload] is plaintext until [SyncCodec.seal] encrypts it; it must never be
 * logged or put in an exception message. A `thread.upsert` payload is
 * `{"title": "...", "deletedAt": 0, "clientAt": 173...}` (`deletedAt > 0` is a
 * final tombstone); a `turn.append` payload is
 * `{"role": "user"|"assistant", "text": "...", "at": 173...}`.
 */
data class SyncDraft(
    val opId: String,
    val kind: SyncKind,
    val threadId: String,
    val turnId: String?,
    val payload: JsonObject,
    val clientAt: Long,
) {
    /** Never print [payload]: it is plaintext until [SyncCodec.seal]. */
    override fun toString(): String =
        "SyncDraft(opId=$opId, kind=$kind, threadId=$threadId, turnId=$turnId, clientAt=$clientAt)"
}
