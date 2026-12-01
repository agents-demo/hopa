package com.hopa.app.link.sync

import com.hopa.backend.sync.client.RemoteSyncOp
import com.hopa.backend.sync.client.SyncCodec
import com.hopa.backend.sync.client.SyncDraft
import com.hopa.backend.sync.client.SyncKind
import java.util.Base64
import kotlinx.serialization.json.JsonObject

/** The op log one household shares; a view per device stamps who pushed. */
internal class SharedSyncLog(key: ByteArray = TEST_CONTENT_KEY) {
    private val codec = SyncCodec(key)
    val stored = mutableListOf<RemoteSyncOp>()
    private val byId = mutableMapOf<String, RemoteSyncOp>()

    fun seal(draft: SyncDraft): String = codec.seal(draft).ct

    fun open(op: RemoteSyncOp): JsonObject = codec.open(op)

    fun append(
        opId: String,
        kind: SyncKind,
        threadId: String,
        turnId: String?,
        clientAt: Long,
        ct: String,
        fromDevice: String,
    ): RemoteSyncOp {
        val seq = (stored.maxOfOrNull { it.seq } ?: 0L) + 1
        val row = RemoteSyncOp(
            seq = seq,
            opId = opId,
            kind = kind,
            threadId = threadId,
            turnId = turnId,
            fromDevice = fromDevice,
            memberId = "member-1",
            clientAt = clientAt,
            at = "2026-11-20T00:00:00Z",
            ciphertext = Base64.getDecoder().decode(ct),
        )
        stored += row
        byId[opId] = row
        return row
    }

    fun find(opId: String): RemoteSyncOp? = byId[opId]
}
