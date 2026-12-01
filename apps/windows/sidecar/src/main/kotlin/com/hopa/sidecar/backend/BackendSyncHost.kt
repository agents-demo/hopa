package com.hopa.sidecar.backend

import com.hopa.backend.pairing.BackendUrls
import com.hopa.backend.sync.client.OkHttpSyncHttp
import com.hopa.backend.sync.client.PullAnswer
import com.hopa.backend.sync.client.PushAnswer
import com.hopa.backend.sync.client.RemoteSyncOp
import com.hopa.backend.sync.client.SealedOp
import com.hopa.backend.sync.client.SyncBacklog
import com.hopa.backend.sync.client.SyncCodec
import com.hopa.backend.sync.client.SyncCursor
import com.hopa.backend.sync.client.SyncDraft
import com.hopa.backend.sync.client.SyncEngine
import com.hopa.backend.sync.client.SyncHttp
import com.hopa.backend.sync.client.SyncKind
import com.hopa.backend.sync.client.SyncTarget
import com.hopa.contracts.chat.ChatMessage
import com.hopa.contracts.chat.Conversation
import com.hopa.sidecar.store.ChatStore
import java.nio.file.Path
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * The PC's half of sync v0: one pull-then-push pass against the household op
 * log, on the same [ChatStore] the chat already uses.
 *
 * A pass reads the stored session once and derives the token, the device, the
 * gateway URL and the content key from that one snapshot, so a re-pair can never
 * seal one household's ops under another household's key. The shared engine owns
 * the wire rules; this class only maps [ChatStore] rows to its target, builds the
 * local backlog and serialises passes.
 *
 * Two local rules matter here, both mirrored from the phone:
 * - A title already recorded as synced is not sent again just because a message
 *   bumped `updatedAt`, while a rename back to an earlier name still travels
 *   under a new op id.
 * - An op this PC wrote is inert when it comes back on a later pull, so our own
 *   older title can never undo a rename that has not been pushed yet.
 *
 * A failure logs one line with the exception's class name only, never a message,
 * a title or a turn: those could carry plaintext.
 */
class BackendSyncHost(
    private val sessions: () -> BackendSession?,
    private val chats: ChatStore,
    private val cursorFile: Path,
    private val notify: (String) -> Unit,
    private val log: (String) -> Unit = {},
    private val http: SyncHttp = OkHttpSyncHttp(),
    private val scope: CoroutineScope,
) {
    /** Serialises passes: a trigger that lands mid-pass waits instead of racing. */
    private val pass = Mutex()
    private val triggers = Any()

    @Volatile
    private var running = false
    private var pending: Job? = null
    private var inPass = false
    private var again = false

    private val titlesFile: Path = cursorFile.resolveSibling(TITLES_FILE)

    /**
     * One pull-then-push pass; waits for a pass already in flight.
     *
     * @return the ops this pass applied. A failed push does not hide them; a
     *   pull that failed returns 0, because the engine never reported a count.
     */
    suspend fun syncNow(): Int = withContext(Dispatchers.IO) {
        try {
            pass.withLock { runPass() }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            // A store read, a bad tag or a transport reset. Nothing is logged
            // with the message, because it could quote plaintext.
            log("sync pass failed (${failure.javaClass.simpleName})")
            0
        }
    }

    /** Begin coalescing local and remote triggers into passes; one runs now. */
    fun start() {
        running = true
        schedule()
    }

    /** Stop triggering passes. One already in flight is allowed to finish. */
    fun stop() {
        running = false
        synchronized(triggers) {
            again = false
            if (!inPass) {
                pending?.cancel()
                pending = null
            }
        }
    }

    /** The gateway said a peer wrote up to some seq. */
    fun onRemoteChanged() = schedule()

    /** A local create, append, rename or delete; the next pass sends it. */
    fun onLocalChange(@Suppress("UNUSED_PARAMETER") conversationId: String) = schedule()

    /**
     * Coalesces triggers into passes. A trigger inside the debounce window or
     * during a pass never aborts that pass: it marks exactly one more pass to run
     * when the current one finishes, so a stream of `sync.changed` frames cannot
     * starve the pull it interrupted.
     */
    private fun schedule() {
        synchronized(triggers) {
            if (!running) {
                return
            }
            if (pending?.isActive == true) {
                again = true
                return
            }
            pending = scope.launch { runScheduled() }
        }
    }

    private suspend fun runScheduled() {
        val self = coroutineContext[Job]
        try {
            delay(DEBOUNCE_MS)
            do {
                synchronized(triggers) { again = false }
                runOnce()
            } while (synchronized(triggers) { again && running })
        } finally {
            synchronized(triggers) {
                inPass = false
                if (pending === self) {
                    pending = null
                }
            }
        }
    }

    /** One scheduled pass; a failure is reported by [syncNow], never by a trigger. */
    private suspend fun runOnce() {
        synchronized(triggers) { inPass = true }
        try {
            syncNow()
        } finally {
            synchronized(triggers) { inPass = false }
        }
    }

    private suspend fun runPass(): Int {
        // One snapshot: the token and the key must describe the same household.
        val session = sessions() ?: return 0
        if (session.deviceId.isBlank() || session.accessToken.isBlank() || session.gatewayUrl.isBlank()) return 0
        val key = backendContentKey(session)
        if (key == null) {
            log("sync pass skipped: the stored session has no usable content key")
            return 0
        }

        val cursorStore = SyncCursorFile(cursorFile)
        val titlesStore = SyncedTitlesFile(titlesFile)
        val storedSeq = cursorStore.read(session.householdId, session.deviceId)
        val start: Long
        val storedTitles: Map<String, String>
        if (storedSeq == null) {
            // A re-pair: the previous household's seq sits on top of this one's
            // earliest ops, and its titles are not this household's history.
            start = 0
            storedTitles = emptyMap()
            runCatching {
                cursorStore.write(0, session.householdId, session.deviceId)
                titlesStore.write(session.householdId, emptyMap())
            }.onFailure { failed ->
                log("sync state reset failed (${failed.javaClass.simpleName})")
            }
            log("sync state reset: the stored household is not this one")
        } else {
            start = storedSeq
            storedTitles = titlesStore.read(session.householdId)
        }
        val cursor = PassCursor(start)
        val recordedTitles = storedTitles.toMutableMap()

        val target = ChatTarget(chats) { threadId, title ->
            // A pulled title is already on the server; record it so the next
            // pass does not treat it as an unsent local edit.
            recordedTitles[threadId] = title
        }
        val engine = SyncEngine(
            http = OwnOpsIgnored(http, session.deviceId),
            codec = SyncCodec(key),
            target = target,
            cursor = cursor,
            token = { session.accessToken },
            baseUrl = { BackendUrls.httpBase(session.gatewayUrl) },
        )

        val report = try {
            engine.pull()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            log("sync pull failed (${failure.javaClass.simpleName})")
            return 0
        }

        // The pull is done: persist its cursor and announce what it applied even
        // if the push below fails, or the next pass would see duplicates and
        // never announce those rows. A merge that did not reach disk must not be
        // covered by a cursor that did: hold both records so the ops are pulled
        // again after a restart.
        val saveFailure = chats.lastSaveFailure
        if (saveFailure != null) {
            log("sync merge not saved (${saveFailure.javaClass.simpleName}); state held at $start")
        } else {
            if (cursor.read() != start) {
                runCatching {
                    cursorStore.write(cursor.read(), session.householdId, session.deviceId)
                }.onFailure { failed ->
                    log("sync cursor write failed (${failed.javaClass.simpleName})")
                }
            }
            if (recordedTitles != storedTitles) {
                runCatching { titlesStore.write(session.householdId, recordedTitles) }.onFailure { failed ->
                    log("sync titles write failed (${failed.javaClass.simpleName})")
                }
            }
        }
        for (id in target.changed) {
            runCatching { notify(id) }.onFailure { failed ->
                log("sync notify failed (${failed.javaClass.simpleName})")
            }
        }

        val backlog = backlog(session.deviceId, recordedTitles)
        if (backlog.drafts.isEmpty()) {
            return report.applied
        }
        val answer = try {
            engine.push(backlog.drafts)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            // What the pull applied still stands (and its cursor is persisted),
            // so the caller sees that count instead of a misleading zero.
            log("sync push failed (${failure.javaClass.simpleName})")
            return report.applied
        }
        // Only an acknowledged op proves the server holds the title. A duplicate
        // ack means it already did.
        var recorded = false
        for (ack in answer.accepted) {
            val pushed = backlog.titles[ack.opId] ?: continue
            if (recordedTitles[pushed.threadId] != pushed.title) {
                recordedTitles[pushed.threadId] = pushed.title
                recorded = true
            }
        }
        if (recorded && saveFailure == null) {
            runCatching { titlesStore.write(session.householdId, recordedTitles) }.onFailure { failed ->
                log("sync titles write failed (${failed.javaClass.simpleName})")
            }
        }
        return report.applied
    }

    /**
     * Sends the local set: every turn, tombstones keyed by the deletion time,
     * and a title only when it differs from the record a finished pass or a pull
     * established.
     */
    private fun backlog(device: String, recordedTitles: Map<String, String>): Backlog {
        val turns = mutableListOf<SyncDraft>()
        val threads = mutableListOf<SyncDraft>()
        val titlePushes = mutableMapOf<String, TitlePush>()
        for (thread in chats.allWithDeleted()) {
            for (message in thread.messages) {
                if (message.role !in ROLES || message.text.isBlank()) {
                    continue
                }
                val at = message.timestamp.takeIf { it > 0L } ?: System.currentTimeMillis()
                val payload = buildJsonObject {
                    put("role", message.role)
                    put("text", message.text)
                    put("at", at)
                }
                // One op the codec refuses would fail the whole pass, and the
                // thread stays in allWithDeleted() even when deleted. Keep this
                // turn local and let the rest of the log through.
                if (!fits(payload)) {
                    continue
                }
                turns += SyncDraft(
                    opId = message.id,
                    kind = SyncKind.TURN_APPEND,
                    threadId = thread.id,
                    turnId = message.id,
                    payload = payload,
                    clientAt = at,
                )
            }
            if (thread.deletedAt > 0L) {
                // Tombstones stay keyed by the deletion time and travel every
                // pass; the server dedupes them.
                val payload = buildJsonObject {
                    put("deletedAt", thread.deletedAt)
                    put("clientAt", thread.updatedAt)
                }
                if (fits(payload)) {
                    threads += SyncDraft(
                        opId = SyncBacklog.tombstoneOpId(thread.id, thread.deletedAt, device),
                        kind = SyncKind.THREAD_UPSERT,
                        threadId = thread.id,
                        turnId = null,
                        payload = payload,
                        clientAt = thread.updatedAt,
                    )
                }
            } else if (recordedTitles[thread.id] != thread.title) {
                // Only a new or edited title travels; a message leaves the
                // title record equal, so it cannot republish a stale one.
                val payload = buildJsonObject {
                    put("title", thread.title)
                    put("deletedAt", 0)
                    put("clientAt", thread.updatedAt)
                }
                if (fits(payload)) {
                    val opId = SyncBacklog.titleOpId(thread.id, thread.updatedAt, device)
                    threads += SyncDraft(
                        opId = opId,
                        kind = SyncKind.THREAD_UPSERT,
                        threadId = thread.id,
                        turnId = null,
                        payload = payload,
                        clientAt = thread.updatedAt,
                    )
                    titlePushes[opId] = TitlePush(thread.id, thread.title)
                }
            }
        }
        return Backlog(threads + SyncBacklog.orderTurns(turns), titlePushes)
    }

    private fun fits(payload: JsonObject): Boolean =
        payload.toString().toByteArray(Charsets.UTF_8).size <= MAX_PLAINTEXT_BYTES

    private class Backlog(
        val drafts: List<SyncDraft>,
        /** Title pushes by op id, recorded once the server acks them. */
        val titles: Map<String, TitlePush>,
    )

    private class TitlePush(val threadId: String, val title: String)

    /** The cursor for one pass, written to disk only after it finishes. */
    private class PassCursor(initial: Long) : SyncCursor {
        private var seq = initial

        override fun read(): Long = seq

        override fun write(seq: Long) {
            this.seq = seq
        }
    }

    /**
     * [ChatStore] as [SyncTarget]. One snapshot serves every `hasTurn` in a
     * pass, so a long thread list is not re-read per op; each applied op updates
     * the snapshot so a later op in the same pass sees it.
     */
    private class ChatTarget(
        private val chats: ChatStore,
        private val onRemoteTitle: (threadId: String, title: String) -> Unit,
    ) : SyncTarget {
        private var rows: Map<String, Conversation>? = null
        private val changedIds = linkedSetOf<String>()

        val changed: Set<String> get() = changedIds

        private fun rows(): Map<String, Conversation> =
            rows ?: chats.allWithDeleted().associateBy { it.id }.also { rows = it }

        override suspend fun hasTurn(threadId: String, turnId: String): Boolean =
            rows()[threadId]?.messages?.any { it.id == turnId } == true

        override suspend fun appendTurn(
            threadId: String,
            turnId: String,
            role: String,
            text: String,
            at: Long,
        ) {
            val message = ChatMessage(id = turnId, role = role, text = text, timestamp = at)
            val row = chats.mergeRemote(threadId, null, deletedAt = 0, updatedAt = at, message = message)
                ?: return
            rows = rows() + (threadId to row)
            changedIds += threadId
        }

        override suspend fun applyThread(
            threadId: String,
            title: String?,
            deletedAt: Long,
            clientAt: Long,
        ) {
            val existing = rows()[threadId]
            val row = chats.mergeRemote(threadId, title, deletedAt, clientAt, message = null) ?: return
            rows = rows() + (threadId to row)
            val gone = row.deletedAt > 0L
            if (!gone && !title.isNullOrBlank()) {
                onRemoteTitle(threadId, row.title)
            }
            // A tombstone is final: a later title must not resurrect the thread,
            // and a deleted thread never takes a title.
            val changed = existing == null ||
                row.deletedAt != existing.deletedAt ||
                (!gone && !title.isNullOrBlank() && row.title != existing.title) ||
                clientAt > existing.updatedAt
            if (changed) {
                changedIds += threadId
            }
        }
    }

    private companion object {
        /** Wait this long for the rest of a burst before one pass. */
        const val DEBOUNCE_MS = 250L

        /** The last-synced title per thread, beside the cursor. */
        const val TITLES_FILE = "synced-titles.json"

        /**
         * PayloadCipher's blob is `IV(12) || ciphertext || tag(16)`, so a
         * plaintext may be this much smaller than the codec's ciphertext cap.
         */
        const val SEAL_OVERHEAD_BYTES = 12 + 16

        /** The most plaintext one op may seal; one byte more makes seal() throw. */
        const val MAX_PLAINTEXT_BYTES = SyncCodec.MAX_CIPHERTEXT_BYTES - SEAL_OVERHEAD_BYTES

        val ROLES = setOf("user", "assistant")
    }
}

/**
 * Hides this PC's own ops from the engine: their seq is still applied to the
 * cursor (kind `null` is a recorded skip), but their content is never merged
 * again. Re-applying our own older title on the next pull was how a rename could
 * be undone by its own echo.
 */
private class OwnOpsIgnored(
    private val inner: SyncHttp,
    private val device: String,
) : SyncHttp {
    override suspend fun push(token: String, baseUrl: String, ops: List<SealedOp>): PushAnswer =
        inner.push(token, baseUrl, ops)

    override suspend fun pull(token: String, baseUrl: String, after: Long, limit: Int): PullAnswer {
        val page = inner.pull(token, baseUrl, after, limit)
        if (page.ops.none { it.fromDevice == device }) {
            return page
        }
        return page.copy(
            ops = page.ops.map { op ->
                if (op.fromDevice != device) {
                    op
                } else {
                    RemoteSyncOp(
                        seq = op.seq,
                        opId = op.opId,
                        kind = null,
                        threadId = op.threadId,
                        turnId = op.turnId,
                        fromDevice = op.fromDevice,
                        memberId = op.memberId,
                        clientAt = op.clientAt,
                        at = op.at,
                        ciphertext = op.ciphertext,
                    )
                }
            },
        )
    }
}
