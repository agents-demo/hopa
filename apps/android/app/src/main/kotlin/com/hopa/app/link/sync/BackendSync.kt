package com.hopa.app.link.sync

import com.hopa.backend.pairing.BackendUrls
import com.hopa.backend.sync.client.SyncBacklog
import com.hopa.backend.sync.client.SyncCodec
import com.hopa.backend.sync.client.SyncCursor
import com.hopa.backend.sync.client.SyncDraft
import com.hopa.backend.sync.client.SyncEngine
import com.hopa.backend.sync.client.SyncHttp
import com.hopa.backend.sync.client.SyncHttpException
import com.hopa.backend.sync.client.SyncKind
import com.hopa.backend.sync.client.SyncTarget
import com.hopa.contracts.chat.ChatMessage
import com.hopa.contracts.chat.Conversation
import com.hopa.contracts.json.HopaJson
import com.hopa.stores.AppSettings
import com.hopa.stores.ConversationStore
import com.hopa.stores.SettingsRepository
import java.util.Base64
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/**
 * The app's half of sync v0: one pull-then-push pass against the household op
 * log, on the same store the chat already uses.
 *
 * A pass is built from one credential generation: the epoch is captured before
 * the identity, token and key reads and checked after them, so a claim or a
 * sign-up that lands mid-pass aborts instead of mixing two households. The
 * engine owns the wire rules; this class only maps [ConversationStore] rows to
 * its target, builds the local backlog and serializes passes.
 *
 * Two local rules matter here:
 * - The titles the last finished pass established are persisted, with the
 *   household they belong to, so a title is pushed only when it differs from
 *   that record. A pulled title is authoritative (server seq decides): it
 *   overwrites a local rename this phone has not pushed yet, and the record
 *   then keeps that rename from being pushed back.
 * - An op this device wrote is inert when it comes back on a later pull (the
 *   engine's `ignore` predicate); the cursor still moves past it.
 */
internal class BackendSync(
    private val settings: SettingsRepository,
    private val store: ConversationStore,
    private val http: SyncHttp,
    private val scope: CoroutineScope,
    private val now: () -> Long = System::currentTimeMillis,
) {
    /** Serializes passes: a trigger that lands mid-pass waits instead of racing. */
    private val pass = Mutex()
    private val triggers = Any()

    private val _changes = MutableSharedFlow<String>(extraBufferCapacity = CHANGES_BUFFER)
    /** Thread ids a pass changed, or `""` when more than one did. */
    val changes: SharedFlow<String> = _changes.asSharedFlow()

    @Volatile
    private var running = false
    private var pending: Job? = null

    /** One pull-then-push pass; waits for a pass already in flight. */
    suspend fun syncNow(): SyncOutcome = withContext(Dispatchers.IO) {
        try {
            pass.withLock { runPass() }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            // A store read, a bad tag or a transport reset: the code is all the
            // caller gets, because a message could quote plaintext.
            SyncOutcome.Failed("E_SYNC")
        }
    }

    /** Begin coalescing local and remote triggers into passes. */
    fun start() {
        running = true
    }

    /** Stop triggering passes. One already in flight is allowed to finish. */
    fun stop() {
        running = false
        synchronized(triggers) {
            pending?.cancel()
            pending = null
        }
    }

    /** A turn was appended locally. */
    fun onLocalTurn(threadId: String) = schedule()

    /** A thread was renamed locally. */
    fun onLocalRename(threadId: String) = schedule()

    /** A thread was deleted locally. */
    fun onLocalDelete(threadId: String) = schedule()

    /** The gateway said a peer wrote up to some seq. */
    fun onRemoteChanged() = schedule()

    /**
     * The backend link entered `Live`: pull whatever a peer wrote while the
     * socket was down. A repeated `Live` is filtered by [LiveSyncTrigger].
     */
    fun onLinkLive() {
        // A live link implies an identity, so arm the triggers even when the
        // settings collector has not run yet.
        start()
        schedule()
    }

    /**
     * Coalesces triggers into one pass: a trigger inside the window replaces
     * the pending one, so a burst of writes costs one pull.
     */
    private fun schedule() {
        if (!running) {
            return
        }
        synchronized(triggers) {
            pending?.cancel()
            pending = scope.launch {
                delay(DEBOUNCE_MS)
                try {
                    syncNow()
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    // A pass reports its own failures; a trigger never crashes the scope.
                }
            }
        }
    }

    private suspend fun runPass(): SyncOutcome {
        // One credential generation for the whole pass. The tuple is written in
        // pieces (tokens, key, identity, in different orders per flow), so two
        // identity reads can agree while the token and key come from different
        // pairings. The epoch is bumped when any part of the tuple lands: if it
        // moved, the three reads below may belong to two households. The check
        // cannot see a pass whose whole read falls inside that write sequence,
        // so a tear is still possible in a window a few store writes wide.
        val current = settings.settings.first()
        val epoch = current.backendCredentialEpoch
        val token = settings.backendAccessToken()
        if (current.backendDeviceId.isBlank() || current.backendUrl.isBlank() || token.isBlank()) {
            return SyncOutcome.SignedOut
        }
        val storedKey = settings.backendContentKey()
        if (storedKey.isBlank()) {
            return SyncOutcome.SignedOut
        }
        val confirmed = settings.settings.first()
        if (confirmed.backendCredentialEpoch != epoch) {
            return SyncOutcome.SignedOut
        }
        // A sign-out clears the epoch back to 0, so the marker alone cannot see
        // it; the identity still can.
        if (confirmed.backendDeviceId != current.backendDeviceId ||
            confirmed.backendHouseholdId != current.backendHouseholdId ||
            confirmed.backendUrl != current.backendUrl
        ) {
            return SyncOutcome.SignedOut
        }
        val key = decodeKey(storedKey) ?: return SyncOutcome.Failed("E_KEY")

        val startedAt: Long
        val storedTitles: String
        val householdId = current.backendHouseholdId
        val deviceId = current.backendDeviceId
        // The cursor and the title record only mean something for the pairing
        // that wrote them. A re-pair leaves another household's seq on top of
        // this one's earliest ops, and its titles are not this household's
        // history, so a mismatched owner starts at 0 with no titles.
        val cursorOwned = current.backendSyncHouseholdId == householdId &&
            current.backendSyncDeviceId == deviceId
        val titlesOwned = current.backendSyncedTitlesHouseholdId == householdId
        if (cursorOwned && titlesOwned) {
            startedAt = current.backendSyncSeq
            storedTitles = current.backendSyncedTitles
        } else {
            startedAt = 0
            storedTitles = ""
            settings.setBackendSyncState(0, householdId, deviceId)
            settings.setBackendSyncedTitles("", householdId)
        }
        val cursor = PassCursor(startedAt)
        val recordedTitles = decodeTitles(storedTitles)
        val target = StoreTarget(store) { threadId, title ->
            // A pulled title is already on the server; record it so the next
            // pass does not echo it back.
            recordedTitles[threadId] = title
        }
        val baseUrl = BackendUrls.httpBase(current.backendUrl)
        val engine = SyncEngine(
            http = http,
            codec = SyncCodec(key),
            target = target,
            cursor = cursor,
            token = { token },
            baseUrl = { baseUrl },
            // This device's own ops come back on a pull. The cursor must move
            // past them, but their content is never merged again: re-applying
            // our own older title was how a rename could undo itself.
            ignore = { op -> op.fromDevice == deviceId },
        )

        val report = try {
            engine.pull()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (refused: SyncHttpException) {
            return SyncOutcome.Failed(failureCode(refused))
        } catch (_: Exception) {
            return SyncOutcome.Failed("E_SYNC")
        }

        // The pull is done: persist its cursor and announce what it applied even
        // when the push below fails, or the next pass would see duplicates and
        // never announce those turns. A quiet pass still records the owner once,
        // so the next pass knows whose seq this is.
        if (cursor.read() != startedAt || !cursorOwned) {
            settings.setBackendSyncState(cursor.read(), householdId, deviceId)
        }
        var persistedTitles = persistTitles(recordedTitles, storedTitles, householdId)
        publish(target.changed)

        val backlog = try {
            backlog(current, recordedTitles)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            return SyncOutcome.Failed("E_SYNC")
        }
        var pushed = 0
        if (backlog.drafts.isNotEmpty()) {
            val answer = try {
                engine.push(backlog.drafts)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (refused: SyncHttpException) {
                return SyncOutcome.Failed(failureCode(refused))
            } catch (_: Exception) {
                return SyncOutcome.Failed("E_SYNC")
            }
            pushed = answer.accepted.count { !it.duplicate }
            // Only an acknowledged op proves the server holds the title. A
            // duplicate ack means it already did.
            for (ack in answer.accepted) {
                backlog.titles[ack.opId]?.let { pushedTitle ->
                    recordedTitles[pushedTitle.threadId] = pushedTitle.title
                }
            }
            persistedTitles = persistTitles(recordedTitles, persistedTitles, householdId)
        }
        return SyncOutcome.Done(
            applied = report.applied,
            pushed = pushed,
            skippedTurns = backlog.skippedTurns,
            skippedRemote = report.skipped.size,
        )
    }

    /**
     * Writes the record only when it changed, so a quiet pass does not touch
     * settings. A failed push leaves the pushed titles absent: the retry sends
     * the same id and the server dedupes it.
     */
    private suspend fun persistTitles(
        titles: Map<String, String>,
        persisted: String,
        householdId: String,
    ): String {
        val encoded = encodeTitles(titles)
        if (encoded != persisted) {
            settings.setBackendSyncedTitles(encoded, householdId)
        }
        return encoded
    }

    private fun decodeTitles(stored: String): MutableMap<String, String> {
        if (stored.isBlank()) {
            return mutableMapOf()
        }
        return runCatching {
            HopaJson.element.parseToJsonElement(stored).jsonObject
                .mapValues { (_, value) -> value.jsonPrimitive.content }
                .toMutableMap()
        }.getOrDefault(mutableMapOf())
    }

    private fun encodeTitles(titles: Map<String, String>): String =
        JsonObject(titles.mapValues { (_, title) -> JsonPrimitive(title) }).toString()

    /**
     * Sends the local set. A title travels only when it differs from the record
     * a finished pass or a pull established; a message bumps `updatedAt` but not
     * the title, so it cannot re-push a stale one.
     */
    private suspend fun backlog(current: AppSettings, recordedTitles: Map<String, String>): Backlog {
        val device = current.backendDeviceId
        val turns = mutableListOf<SyncDraft>()
        val threads = mutableListOf<SyncDraft>()
        val titlePushes = mutableMapOf<String, TitlePush>()
        var skippedTurns = 0
        for (thread in store.allWithDeleted()) {
            for (message in thread.messages) {
                if (message.role !in ROLES || message.text.isBlank()) {
                    continue
                }
                val at = message.timestamp.takeIf { it > 0 } ?: now()
                val payload = buildJsonObject {
                    put("role", message.role)
                    put("text", message.text)
                    put("at", at)
                }
                // One op the codec refuses would fail the whole pass, and the
                // thread stays in allWithDeleted() even when deleted. Keep this
                // turn local and let the rest of the log through.
                if (!fits(payload)) {
                    skippedTurns += 1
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
                // Only a new or edited title travels; a message leaves the title
                // record equal, so it cannot republish a stale one.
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
        return Backlog(
            drafts = threads + SyncBacklog.orderTurns(turns),
            skippedTurns = skippedTurns,
            titles = titlePushes,
        )
    }

    private fun fits(payload: JsonObject): Boolean =
        payload.toString().toByteArray(Charsets.UTF_8).size <= MAX_PLAINTEXT_BYTES

    private fun failureCode(refused: SyncHttpException): String =
        refused.code?.takeIf { it.isNotBlank() }
            ?: if (refused.status == UNAUTHORIZED) "E_AUTH" else "E_SYNC"

    private fun publish(changed: Set<String>) {
        val id = when {
            changed.isEmpty() -> return
            changed.size == 1 -> changed.single()
            else -> ALL_THREADS
        }
        _changes.tryEmit(id)
    }

    private fun decodeKey(stored: String): ByteArray? = runCatching {
        Base64.getDecoder().decode(stored)
    }.getOrNull()?.takeIf { it.size == CONTENT_KEY_BYTES }

    private class Backlog(
        val drafts: List<SyncDraft>,
        val skippedTurns: Int,
        /** Title pushes by op id, recorded once the server acks them. */
        val titles: Map<String, TitlePush>,
    )

    private class TitlePush(val threadId: String, val title: String)

    /** The cursor for one pass, persisted to settings only after it finishes. */
    private class PassCursor(initial: Long) : SyncCursor {
        private var seq = initial

        override fun read(): Long = seq

        override fun write(seq: Long) {
            this.seq = seq
        }
    }

    /**
     * [ConversationStore] as [SyncTarget]. One snapshot serves every `hasTurn`
     * in a pass, so a long thread list is not re-read per op; each applied op
     * updates the snapshot so a later op in the same pass sees it.
     */
    private class StoreTarget(
        private val store: ConversationStore,
        private val onRemoteTitle: (threadId: String, title: String) -> Unit,
    ) : SyncTarget {
        private var rows: Map<String, Conversation>? = null
        private val changedIds = linkedSetOf<String>()

        val changed: Set<String> get() = changedIds

        private suspend fun rows(): Map<String, Conversation> =
            rows ?: store.allWithDeleted().associateBy { it.id }.also { rows = it }

        private suspend fun remember(row: Conversation) {
            rows = rows() + (row.id to row)
        }

        override suspend fun hasTurn(threadId: String, turnId: String): Boolean =
            rows()[threadId]?.messages?.any { it.id == turnId } == true

        override suspend fun appendTurn(
            threadId: String,
            turnId: String,
            role: String,
            text: String,
            at: Long,
        ) {
            val existing = rows()[threadId]
            val message = ChatMessage(turnId, role, text, at)
            // A blank title keeps the stored one (and "New chat" for a fresh row).
            store.adopt(
                Conversation(
                    id = threadId,
                    title = "",
                    messages = listOf(message),
                    updatedAt = at,
                ),
            )
            remember(
                existing?.copy(
                    messages = (existing.messages + message).distinctBy { it.id },
                    updatedAt = maxOf(existing.updatedAt, at),
                ) ?: Conversation(
                    id = threadId,
                    title = NEW_CHAT,
                    messages = listOf(message),
                    updatedAt = at,
                ),
            )
            changedIds += threadId
        }

        override suspend fun applyThread(
            threadId: String,
            title: String?,
            deletedAt: Long,
            clientAt: Long,
        ) {
            val existing = rows()[threadId]
            val gone = maxOf(existing?.deletedAt ?: 0, deletedAt) > 0
            // A tombstone is final: a later title must not resurrect the thread,
            // and a deleted thread never takes a title.
            val nextTitle = if (gone) "" else title.orEmpty()
            store.adopt(
                Conversation(
                    id = threadId,
                    title = nextTitle,
                    updatedAt = clientAt,
                    deletedAt = deletedAt,
                ),
            )
            val row = Conversation(
                id = threadId,
                title = nextTitle.ifBlank { existing?.title ?: NEW_CHAT },
                messages = existing?.messages.orEmpty(),
                updatedAt = maxOf(existing?.updatedAt ?: 0, clientAt),
                deletedAt = maxOf(existing?.deletedAt ?: 0, deletedAt),
                pinned = existing?.pinned ?: false,
                archivedAt = existing?.archivedAt ?: 0,
            )
            remember(row)
            if (!gone && title != null) {
                // The pull already applied it; record it so the next pass does
                // not treat the local title as an unsent edit.
                onRemoteTitle(threadId, row.title)
            }
            val changed = existing == null ||
                row.deletedAt != existing.deletedAt ||
                (!gone && title != null && title != existing.title) ||
                clientAt > existing.updatedAt
            if (changed) {
                changedIds += threadId
            }
        }
    }

    private companion object {
        /** Wait this long for the rest of a burst before one pass. */
        const val DEBOUNCE_MS = 250L

        /** Room for a UI collector that is briefly busy. */
        const val CHANGES_BUFFER = 32

        /** `""` asks a collector to reload everything, not one thread. */
        const val ALL_THREADS = ""

        /**
         * PayloadCipher's blob is `IV(12) || ciphertext || tag(16)`, so a
         * plaintext may be this much smaller than the codec's ciphertext cap.
         */
        const val SEAL_OVERHEAD_BYTES = 12 + 16

        /** The most plaintext one op may seal; one byte more makes seal() throw. */
        const val MAX_PLAINTEXT_BYTES = SyncCodec.MAX_CIPHERTEXT_BYTES - SEAL_OVERHEAD_BYTES

        const val CONTENT_KEY_BYTES = 32
        const val UNAUTHORIZED = 401
        const val NEW_CHAT = "New chat"

        val ROLES = setOf("user", "assistant")
    }
}
