package com.hopa.backend.sync.client

import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.longOrNull

/**
 * Pushes sealed drafts and applies remote ops in seq order. It owns no storage:
 * [SyncTarget] merges into the app's store and [SyncCursor] remembers the last
 * applied seq.
 *
 * A pull reports what it skipped. An op it cannot open (a bad tag, or plaintext
 * that is not a JSON object) throws and leaves the cursor at the last good seq,
 * even when the store already holds the turn. An op with a shape or value
 * problem (an unknown kind, a blank turn id, a role other than `user` or
 * `assistant`, a non-string title, a non-numeric `deletedAt`) is a recorded skip:
 * the cursor moves past it so it cannot wedge the member's log.
 *
 * Ops the caller asks to [ignore] (typically this device's own ops, which the
 * gateway replays on pull) are stepped over without being opened, advance the
 * cursor and are counted apart from skipped ones: nothing was lost, so they must
 * not look like an unusable op.
 */
class SyncEngine(
    private val http: SyncHttp,
    private val codec: SyncCodec,
    private val target: SyncTarget,
    private val cursor: SyncCursor,
    private val token: () -> String,
    private val baseUrl: () -> String,
    private val ignore: (RemoteSyncOp) -> Boolean = { false },
) {
    /**
     * Seals every draft, then sends them in batches bounded by [MAX_BATCH] ops
     * and roughly [MAX_BATCH_BYTES] of JSON, and merges the answers
     * ([PushAnswer.head] of the last batch, acks in order). An empty input makes
     * no call. A push never advances the cursor.
     *
     * A failure part-way loses the acks of the batches already sent; retrying
     * the whole list is safe because ids are deterministic and the server
     * dedupes them.
     */
    suspend fun push(drafts: List<SyncDraft>): PushAnswer {
        if (drafts.isEmpty()) return PushAnswer(cursor.read(), emptyList())
        val sealed = drafts.map(codec::seal)
        var head = cursor.read()
        val accepted = mutableListOf<PushAck>()
        for (batch in batches(sealed)) {
            val answer = http.push(token(), baseUrl(), batch)
            head = answer.head
            accepted += answer.accepted
        }
        return PushAnswer(head, accepted)
    }

    /**
     * Splits on count and on an upper bound of the JSON body size, keeping
     * headroom under the server's 256 KiB cap. The estimate is conservative:
     * base64 lengths are exact and each op gets more overhead than its keys and
     * punctuation need. One op over the budget still travels alone.
     */
    private fun batches(sealed: List<SealedOp>): List<List<SealedOp>> {
        val batches = mutableListOf<List<SealedOp>>()
        var current = mutableListOf<SealedOp>()
        var size = BODY_OVERHEAD_BYTES
        for (op in sealed) {
            val opBytes = OP_OVERHEAD_BYTES + op.ct.length + op.opId.length + op.kind.wire.length +
                op.threadId.length + (op.turnId?.length ?: 0)
            if (current.isNotEmpty() && (current.size >= MAX_BATCH || size + opBytes > MAX_BATCH_BYTES)) {
                batches += current
                current = mutableListOf()
                size = BODY_OVERHEAD_BYTES
            }
            current += op
            size += opBytes
        }
        if (current.isNotEmpty()) batches += current
        return batches
    }

    /**
     * Pulls every page after the cursor and reports what was applied, what was
     * skipped and what was ignored. A skipped or ignored op still advances the
     * cursor; an op that cannot be opened throws and leaves the cursor at the
     * last good seq.
     */
    suspend fun pull(limit: Int = DEFAULT_PULL_LIMIT): SyncReport {
        require(limit > 0) { "limit must be positive" }
        var applied = 0
        var ignored = 0
        val skipped = mutableListOf<Long>()
        var more: Boolean
        do {
            val before = cursor.read()
            val page = http.pull(token(), baseUrl(), before, limit)
            var last = before
            for (op in page.ops.sortedBy { it.seq }) {
                if (op.seq <= last) continue
                if (ignore(op)) {
                    // Nothing to merge and nothing wrong: step over it.
                    ignored++
                } else {
                    when (apply(op)) {
                        Outcome.APPLIED -> applied++
                        Outcome.SKIPPED -> skipped += op.seq
                        Outcome.DUPLICATE -> Unit
                    }
                }
                cursor.write(op.seq)
                last = op.seq
            }
            more = page.hasMore && last > before
        } while (more)
        return SyncReport(applied, skipped, ignored)
    }

    private suspend fun apply(op: RemoteSyncOp): Outcome = when (op.kind) {
        SyncKind.TURN_APPEND -> applyTurn(op)
        SyncKind.THREAD_UPSERT -> applyThread(op)
        null -> Outcome.SKIPPED
    }

    private suspend fun applyTurn(op: RemoteSyncOp): Outcome {
        // Open first: a bad tag must throw even when the store already has the turn.
        val payload = codec.open(op)
        val turnId = op.turnId
        if (turnId.isNullOrBlank()) return Outcome.SKIPPED
        if (target.hasTurn(op.threadId, turnId)) return Outcome.DUPLICATE
        val role = payload.stringField("role")
        val text = payload.stringField("text")
        if (role == null || role !in ROLES || text.isNullOrBlank()) return Outcome.SKIPPED
        val at = payload.longField("at") ?: op.clientAt
        target.appendTurn(op.threadId, turnId, role, text, at)
        return Outcome.APPLIED
    }

    private suspend fun applyThread(op: RemoteSyncOp): Outcome {
        val payload = codec.open(op)
        val deletedElement = payload["deletedAt"]
        val deletedAt = when {
            deletedElement == null || deletedElement is JsonNull -> 0L
            else -> payload.longField("deletedAt") ?: return Outcome.SKIPPED
        }
        val titleElement = payload["title"]
        val title = when {
            titleElement == null || titleElement is JsonNull -> null
            titleElement is JsonPrimitive && titleElement.isString -> titleElement.content
            else -> return Outcome.SKIPPED
        }
        val clientAt = payload.longField("clientAt") ?: op.clientAt
        target.applyThread(op.threadId, title, deletedAt, clientAt)
        return Outcome.APPLIED
    }

    /** A string field, or null when absent, JSON null, or another JSON type. */
    private fun JsonObject.stringField(key: String): String? {
        val primitive = this[key] as? JsonPrimitive ?: return null
        return if (primitive.isString) primitive.content else null
    }

    /** A numeric field, or null when absent, JSON null, or another JSON type. */
    private fun JsonObject.longField(key: String): Long? = (this[key] as? JsonPrimitive)?.longOrNull

    private enum class Outcome {
        APPLIED,
        SKIPPED,
        DUPLICATE,
    }

    companion object {
        /** Ops one push may carry, matching the server. */
        const val MAX_BATCH = 100

        /** A conservative ceiling for one push body, under the server's 256 KiB. */
        const val MAX_BATCH_BYTES = 200 * 1024

        /** The default page size, matching the server's maximum. */
        const val DEFAULT_PULL_LIMIT = 200

        private const val BODY_OVERHEAD_BYTES = 32
        private const val OP_OVERHEAD_BYTES = 256

        private val ROLES = setOf("user", "assistant")
    }
}
