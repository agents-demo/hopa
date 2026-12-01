package com.hopa.app.link.sync

import com.hopa.backend.sync.client.PullAnswer
import com.hopa.backend.sync.client.PushAck
import com.hopa.backend.sync.client.PushAnswer
import com.hopa.backend.sync.client.RemoteSyncOp
import com.hopa.backend.sync.client.SealedOp
import com.hopa.backend.sync.client.SyncDraft
import com.hopa.backend.sync.client.SyncHttp
import com.hopa.backend.sync.client.SyncHttpException
import com.hopa.backend.sync.client.SyncKind
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * The sync routes in memory: it stores ops by op id, assigns seqs in push order
 * and dedupes a repeated id the way the server does. Seeded ops stand in for a
 * peer's writes. [forDevice] makes a second phone or PC view over the same log.
 */
internal class FakeSyncServer private constructor(
    private val log: SharedSyncLog,
    private val device: String,
) : SyncHttp {
    constructor(
        key: ByteArray = TEST_CONTENT_KEY,
        device: String = "d1",
        log: SharedSyncLog = SharedSyncLog(key),
    ) : this(log, device)

    /** A view of the same log that stamps pushes with another device's id. */
    fun forDevice(device: String): FakeSyncServer = FakeSyncServer(log, device)

    /** Every push body, in call order. */
    val pushBatches = mutableListOf<List<SealedOp>>()

    /** The `after` of every pull, in call order. */
    val pullAfters = mutableListOf<Long>()

    /** The base URL every call carried. */
    val baseUrls = mutableListOf<String>()

    var pulls = 0
        private set

    /** Fails both routes, as a refused session would. */
    var failure: SyncHttpException? = null

    /** Fails only the push, so the pull's work is still visible. */
    var pushFailure: SyncHttpException? = null

    override suspend fun push(token: String, baseUrl: String, ops: List<SealedOp>): PushAnswer {
        (pushFailure ?: failure)?.let { throw it }
        baseUrls += baseUrl
        pushBatches += ops
        val accepted = ops.map { op ->
            val duplicate = log.find(op.opId)
            if (duplicate != null) {
                PushAck(op.opId, duplicate.seq, duplicate = true)
            } else {
                val row = log.append(op.opId, op.kind, op.threadId, op.turnId, op.clientAt, op.ct, device)
                PushAck(op.opId, row.seq, duplicate = false)
            }
        }
        return PushAnswer(head = log.stored.size.toLong(), accepted = accepted)
    }

    override suspend fun pull(token: String, baseUrl: String, after: Long, limit: Int): PullAnswer {
        failure?.let { throw it }
        pulls += 1
        baseUrls += baseUrl
        pullAfters += after
        val page = log.stored.filter { it.seq > after }.sortedBy { it.seq }.take(limit)
        val last = page.lastOrNull()?.seq ?: after
        return PullAnswer(
            ops = page,
            hasMore = log.stored.any { it.seq > last },
            head = log.stored.size.toLong(),
        )
    }

    fun seed(
        kind: SyncKind,
        threadId: String,
        turnId: String?,
        payload: JsonObject,
        opId: String,
        clientAt: Long,
        fromDevice: String = "pc",
    ): RemoteSyncOp = log.append(
        opId,
        kind,
        threadId,
        turnId,
        clientAt,
        log.seal(SyncDraft(opId, kind, threadId, turnId, payload, clientAt)),
        fromDevice,
    )

    fun opCount(opId: String): Int = log.stored.count { it.opId == opId }

    /** The title the last accepted thread upsert left for [threadId]. */
    fun titleOf(threadId: String): String? = log.stored.asReversed()
        .firstOrNull { it.kind == SyncKind.THREAD_UPSERT && it.threadId == threadId }
        ?.let { op -> log.open(op)["title"]?.jsonPrimitive?.content }
}
