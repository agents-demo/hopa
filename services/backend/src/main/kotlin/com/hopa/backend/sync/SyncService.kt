package com.hopa.backend.sync

import com.hopa.backend.auth.DeviceIdentity
import com.hopa.backend.protocol.GatewayError

/**
 * Sync v0's rules on top of [SyncStore].
 *
 * A push is one batch of at most [MAX_OPS_PER_PUSH] ops from one device; the
 * whole batch is refused before any write if one op is malformed. A pull pages
 * the caller's member log after a client-owned cursor and clamps the page to
 * [MAX_PAGE]. The household and member always come from [DeviceIdentity], never
 * from the request.
 */
class SyncService(private val store: SyncStore) {
    fun push(identity: DeviceIdentity, ops: List<NewSyncOp>): SyncResult<List<SyncAck>> {
        if (ops.isEmpty()) return schema("a push carries at least one op")
        if (ops.size > MAX_OPS_PER_PUSH) return schema("a push carries at most $MAX_OPS_PER_PUSH ops")
        for (op in ops) {
            problem(op)?.let { return schema(it) }
        }
        return try {
            SyncResult.Ok(store.appendBatch(identity.householdId, identity.memberId, identity.deviceId, ops))
        } catch (_: SyncConflict) {
            SyncResult.Failed(
                GatewayError("E_CONFLICT", "op id already stored naming another op, or the turn is already stored"),
            )
        }
    }

    fun pull(identity: DeviceIdentity, after: Long, limit: Int? = null): SyncResult<SyncPage> {
        if (after < 0) return schema("after must not be negative")
        val pageSize = when (limit) {
            null, 0 -> MAX_PAGE
            else -> limit.coerceIn(1, MAX_PAGE)
        }
        val fetched = store.opsAfter(identity.householdId, identity.memberId, after, pageSize + 1)
        return SyncResult.Ok(
            SyncPage(
                ops = fetched.take(pageSize),
                hasMore = fetched.size > pageSize,
                head = store.head(identity.householdId),
            ),
        )
    }

    /** The household's latest seq, for the push acknowledgement. */
    fun head(identity: DeviceIdentity): Long = store.head(identity.householdId)

    private fun problem(op: NewSyncOp): String? = when {
        op.kind !in KINDS -> "unknown op kind"
        op.threadId.isBlank() -> "threadId must not be blank"
        op.kind == KIND_TURN_APPEND && op.turnId.isNullOrBlank() -> "a turn needs a turnId"
        op.kind == KIND_THREAD_UPSERT && op.turnId != null -> "a thread upsert carries no turnId"
        op.body.size < MIN_OP_BYTES -> "ciphertext is shorter than IV and tag"
        op.body.size > MAX_OP_BYTES -> "ciphertext is larger than $MAX_OP_BYTES bytes"
        op.clientAt < 0 -> "clientAt must not be negative"
        else -> null
    }

    private fun schema(message: String) = SyncResult.Failed(GatewayError("E_SCHEMA", message))

    companion object {
        const val KIND_THREAD_UPSERT = "thread.upsert"

        const val KIND_TURN_APPEND = "turn.append"

        val KINDS = setOf(KIND_THREAD_UPSERT, KIND_TURN_APPEND)

        /** Ops one push may carry. */
        const val MAX_OPS_PER_PUSH = 100

        /** IV (12) and GCM tag (16): the shortest well-formed ciphertext. */
        const val MIN_OP_BYTES = 28

        /** Raw ciphertext cap of one op. */
        const val MAX_OP_BYTES = 64 * 1024

        /** Cap of the whole push request body. */
        const val MAX_BODY_BYTES = 256 * 1024

        /** Ops one pull may return. */
        const val MAX_PAGE = 200
    }
}
