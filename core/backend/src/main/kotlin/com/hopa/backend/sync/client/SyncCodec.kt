package com.hopa.backend.sync.client

import com.hopa.backend.crypto.PayloadCipher
import com.hopa.contracts.json.HopaJson
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import java.util.Base64

/**
 * Seals and opens sync payloads with [PayloadCipher] under one household
 * content key. Sealed bytes are standard base64 on the wire.
 *
 * [open] throws [javax.crypto.AEADBadTagException] for the wrong key or a
 * tampered blob. [seal] refuses ids the server would refuse, a turn without a
 * turn id, a thread upsert with one, and a ciphertext over 64 KiB.
 */
class SyncCodec(private val contentKey: ByteArray) {
    fun seal(draft: SyncDraft): SealedOp {
        validate(draft)
        val sealed = PayloadCipher.seal(contentKey, draft.payload.toString().toByteArray())
        require(sealed.size <= MAX_CIPHERTEXT_BYTES) {
            "ciphertext is larger than $MAX_CIPHERTEXT_BYTES bytes"
        }
        return SealedOp(
            opId = draft.opId,
            kind = draft.kind,
            threadId = draft.threadId,
            turnId = draft.turnId,
            ct = Base64.getEncoder().encodeToString(sealed),
            clientAt = draft.clientAt,
        )
    }

    fun open(op: RemoteSyncOp): JsonObject {
        val plaintext = String(PayloadCipher.open(contentKey, op.ciphertext), Charsets.UTF_8)
        return try {
            HopaJson.element.parseToJsonElement(plaintext).jsonObject
        } catch (_: IllegalArgumentException) {
            // Do not chain the parser failure: its message can quote the plaintext.
            throw IllegalArgumentException("sync payload is not a json object")
        }
    }

    private fun validate(draft: SyncDraft) {
        require(draft.opId.isNotBlank()) { "opId must not be blank" }
        require(draft.threadId.isNotBlank()) { "threadId must not be blank" }
        when (draft.kind) {
            SyncKind.TURN_APPEND -> require(!draft.turnId.isNullOrBlank()) { "a turn needs a turnId" }
            SyncKind.THREAD_UPSERT -> require(draft.turnId == null) { "a thread upsert carries no turnId" }
        }
    }

    companion object {
        /** Raw ciphertext cap of one op, matching the server's `MAX_OP_BYTES`. */
        const val MAX_CIPHERTEXT_BYTES = 64 * 1024
    }
}
