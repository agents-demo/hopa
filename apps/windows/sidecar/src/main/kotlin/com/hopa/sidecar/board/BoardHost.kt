package com.hopa.sidecar.board

import com.hopa.backend.board.client.AppendResult
import com.hopa.backend.board.client.BoardCipher
import com.hopa.backend.board.client.BoardLink
import com.hopa.backend.board.client.GroupDevice
import com.hopa.backend.board.client.GroupMember
import com.hopa.backend.board.client.RemoteOp
import com.hopa.board.board.RejectCode
import com.hopa.board.engine.BoardEngine
import com.hopa.board.engine.Proposed
import com.hopa.board.model.Group
import com.hopa.board.model.LogEntry
import com.hopa.board.model.Member
import com.hopa.board.model.Scope
import com.hopa.board.reminders.LocalSnooze
import com.hopa.board.reminders.QuietHours
import com.hopa.board.time.BoardClock
import java.time.ZoneId
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject

/** The scope's name on the wire (D18). */
val Scope.wire: String get() = if (this == Scope.SHARED) "shared" else "private"

fun scopeOf(wire: String): Scope? = Scope.entries.firstOrNull { it.wire == wire }

/** The reducer's code as the screens read it (`stale`, `forbidden`, ...). */
val RejectCode.wire: String get() = name.lowercase()

/** What the board tells the window. Never carries board content. */
interface BoardEvents {
    /** Something changed: pages refresh. */
    fun changed(seqs: Map<Scope, Long>, updateRequired: Boolean)

    /** An own proposal will never be in the board: the reducer or the server refused it. */
    fun dropped(opId: String, code: String)
}

/** What [BoardHost.propose] did. */
sealed interface ProposeResult {
    data class Queued(val opId: String) : ProposeResult

    /** The reducer's code, or `update_required`, `scope_not_held`, `not_ready`. */
    data class Refused(val code: String) : ProposeResult
}

/** This device's own alert bookkeeping, kept beside the engine (W1.1). */
class LocalBoard(
    var shownAlerts: Set<String> = emptySet(),
    var snoozes: List<LocalSnooze> = emptyList(),
    var quietHours: QuietHours? = null,
)

/**
 * The family board in the sidecar (WD1, WD2): one [BoardEngine] fed from the existing backend link.
 *
 *  - catch-up: pull every held scope after the engine's cursor, open each op with the scope's key
 *    and its D13 place, `engine.receive`, save `board.json`, `putCursor`;
 *  - live: a `board.changed` or a reconnect asks for the same catch-up ([requestSync]); one worker
 *    runs them one at a time, so a burst of changes is one pull;
 *  - propose: mint `opId` and `at` (D10), `engine.propose`, save (the outbox survives a restart),
 *    then seal and append one at a time; the ack is followed by a pull that brings the op back;
 *  - roster: `GET /v1/groups/{id}/members` and `GET /v1/devices` (this device's member), on start,
 *    on reconnect and every [rosterEveryMs];
 *  - private scope: when this member holds `board.private` and the host has loaded its keys, ask for
 *    the wrap ([BoardKeys]), then `holdPrivate()` and pull `private` from seq 0.
 *
 * Log lines carry seqs, counts and codes, never an op body, a title or a key.
 */
@Suppress("TooManyFunctions")
class BoardHost(
    private val link: BoardLink,
    private val groupId: String,
    private val deviceId: String,
    val keys: BoardKeys,
    private val store: BoardFileStore,
    private val events: BoardEvents,
    private val log: (String) -> Unit = {},
    val clock: () -> Long = System::currentTimeMillis,
    private val newId: () -> String = { UUID.randomUUID().toString() },
    private val zone: () -> String = { ZoneId.systemDefault().id },
    private val rosterEveryMs: Long = DEFAULT_ROSTER_EVERY_MS,
) {
    private val lock = Mutex()
    private val wake = Channel<Unit>(Channel.CONFLATED)
    private var engine: BoardEngine? = null
    private val local = LocalBoard()
    private var members: List<GroupMember> = emptyList()
    private var devices: List<GroupDevice> = emptyList()
    private var selfMemberId: String? = null
    private var rosterAt: Long? = null
    private val acked = mutableSetOf<String>()
    private var loadedOnce = false

    /** A newer app wrote `board.json`: this build shows "update required" and never writes. */
    @Volatile
    var blocked: Boolean = false
        private set

    /** Points the link's `board.changed` at the catch-up worker. */
    fun attach() {
        link.onChanged = { _, _ -> requestSync() }
    }

    fun requestSync() {
        wake.trySend(Unit)
    }

    /** The link reconnected: the roster may have changed while it was down. */
    fun reconnected() {
        rosterAt = null
        requestSync()
    }

    /** The worker: one catch-up at a time, failures logged and retried on the next request. */
    fun run(scope: CoroutineScope): Job = scope.launch {
        requestSync()
        while (isActive) {
            wake.receive()
            try {
                sync()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failed: Exception) {
                log("board: sync failed (${failed.javaClass.simpleName})")
            }
        }
    }

    /** One catch-up. Returns false when the board could not start (no roster yet, or blocked). */
    suspend fun sync(): Boolean = lock.withLock {
        val board = ensureEngine() ?: return@withLock false
        if (board.needsRebuild) {
            log("board: this build reads entries it kept aside; rebuilding from seq 0")
            engine = board.rebuilt()
        }
        privateScope()
        keys.wrapSharedForTargets(link, devices)
        val current = engine!!
        for (scope in current.scopes) pullScope(current, scope)
        if (flush(current)) {
            for (scope in current.scopes) pullScope(current, scope)
        }
        save()
        events.changed(current.scopes.associateWith { current.cursor(it) }, current.updateRequired)
        true
    }

    /** Proposes a change from the window. [body] has no `opId`/`at`: they are minted here (D10). */
    suspend fun propose(scope: Scope, body: JsonObject): ProposeResult = lock.withLock {
        if (blocked) return@withLock ProposeResult.Refused(UPDATE_REQUIRED)
        val board = engine ?: return@withLock ProposeResult.Refused(NOT_READY)
        val opId = newId()
        val op = JsonObject(body + mapOf("opId" to JsonPrimitive(opId), "at" to JsonPrimitive(BoardClock.iso(clock()))))
        when (val proposed = board.propose(scope, withItemId(op))) {
            is Proposed.Queued -> {
                save()
                requestSync()
                ProposeResult.Queued(proposed.opId)
            }
            is Proposed.Rejected -> ProposeResult.Refused(proposed.code.wire)
            Proposed.UpdateRequired -> ProposeResult.Refused(UPDATE_REQUIRED)
            Proposed.ScopeNotHeld -> ProposeResult.Refused(SCOPE_NOT_HELD)
        }
    }

    /**
     * Runs [block] on the engine and this device's alert bookkeeping under the board's lock, and
     * saves when [save] is set. Null before the board started.
     */
    suspend fun <T> withBoard(save: Boolean = false, block: (BoardEngine, LocalBoard) -> T): T? = lock.withLock {
        val board = engine ?: return@withLock null
        val result = block(board, local)
        if (save) save()
        result
    }

    /** The roster as the server last listed it (names and permissions, D17). */
    suspend fun roster(): Pair<List<GroupMember>, String?> = lock.withLock {
        members to engine?.snapshot()?.memberId
    }

    suspend fun holdsPrivatePermission(): Boolean = lock.withLock { holder() }

    private fun holder(): Boolean {
        val me = engine?.snapshot()?.memberId ?: return false
        return members.firstOrNull { it.id == me }?.holdsPrivate == true
    }

    /** Loads `board.json`, or starts an empty board once the roster names this device's member. */
    private suspend fun ensureEngine(): BoardEngine? {
        if (blocked) return null
        if (engine == null && !loadedOnce) {
            loadedOnce = true
            when (val loaded = store.load()) {
                is BoardLoad.Loaded -> {
                    engine = BoardEngine(loaded.file.engine)
                    local.shownAlerts = loaded.file.shownAlerts
                    local.snoozes = loaded.file.snoozes
                    local.quietHours = loaded.file.quietHours
                }
                is BoardLoad.Newer -> {
                    blocked = true
                    events.changed(emptyMap(), updateRequired = true)
                    return null
                }
                is BoardLoad.Corrupt -> log("board: starting empty after an unreadable board.json")
                BoardLoad.Empty -> Unit
            }
        }
        refreshRoster()
        return engine
    }

    private suspend fun refreshRoster() {
        val last = rosterAt
        if (engine != null && last != null && clock() - last < rosterEveryMs) return
        val listed = try {
            link.members()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failed: Exception) {
            log("board: roster unavailable (${failed.javaClass.simpleName})")
            return
        }
        members = listed.members
        selfMemberId = listed.selfMemberId
        devices = members.flatMap { member ->
            member.devices.map { device ->
                GroupDevice(
                    id = device.id,
                    memberId = member.id,
                    revoked = false,
                    current = device.id == deviceId,
                    publicKey = device.publicKey,
                )
            }
        }
        rosterAt = clock()
        val me = selfMemberId?.takeIf { it.isNotBlank() }
        val current = engine
        if (current == null) {
            if (me == null) {
                log("board: the server does not name this device's member yet")
                return
            }
            engine = BoardEngine.start(group(null), me, deviceId)
            log("board: started an empty board; pulling from seq 0")
        } else {
            current.updateRoster(group(current.snapshot().confirmed.group))
        }
    }

    /**
     * The roster as the board holds it. The server keeps no group name or zone, so the board keeps
     * the ones it started with: the PC's zone at first start (a gap until the board carries them).
     */
    private fun group(existing: Group?) = Group(
        id = groupId,
        name = existing?.name ?: "",
        timezone = existing?.timezone ?: zone(),
        members = members.map { Member(it.id, it.displayName, permissions = it.permissions, hasAccount = it.hasAccount) },
    )

    private suspend fun privateScope() {
        val board = engine ?: return
        if (!holder() || !keys.loaded) return
        if (!keys.holdsPrivate()) keys.acquire(link)
        if (keys.holdsPrivate()) {
            if (Scope.PRIVATE !in board.scopes) {
                board.holdPrivate()
                log("board: holding the private scope; pulling it from seq 0")
            }
            keys.wrapForTargets(link, members, devices)
        }
    }

    private suspend fun pullScope(board: BoardEngine, scope: Scope) {
        val after = board.cursor(scope)
        val ops = try {
            link.pullAll(scope.wire, after)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failed: Exception) {
            log("board: pull ${scope.wire} after $after failed (${failed.javaClass.simpleName})")
            return
        }
        if (ops.isEmpty()) return
        val entries = mutableListOf<LogEntry>()
        for (op in ops) {
            val key = keyFor(scope, op.keyEpoch)
            if (key == null) {
                // A private op under an epoch this PC holds no key for: stop before it and wait.
                log("board: ${scope.wire} seq ${op.seq} needs key epoch ${op.keyEpoch}; waiting")
                break
            }
            entries += open(scope, op, key) ?: continue
        }
        val update = board.receive(entries)
        update.dropped.forEach { (opId, code) -> events.dropped(opId, code.wire) }
        acked.retainAll(board.outbox().map { it.opId }.toSet())
        if (update.updateRequired) log("board: an op this build cannot read stopped the replay (update required)")
        val cursor = board.cursor(scope)
        if (cursor > after) {
            try {
                link.putCursor(scope.wire, cursor)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failed: Exception) {
                log("board: cursor ${scope.wire} $cursor not stored (${failed.javaClass.simpleName})")
            }
        }
    }

    /** Opens one op at its own place (D13). An op no device can open is skipped, the same on every device. */
    private fun open(scope: Scope, op: RemoteOp, key: ByteArray): LogEntry? {
        val plain = try {
            BoardCipher.open(key, BoardCipher.Place(groupId, scope.wire, op.opId, op.keyEpoch), op.ct)
        } catch (failed: Exception) {
            log("board: ${scope.wire} seq ${op.seq} does not open (${failed.javaClass.simpleName}); skipped")
            return null
        }
        val json = runCatching { Json.parseToJsonElement(plain.toString(Charsets.UTF_8)).jsonObject }.getOrNull()
        if (json == null) {
            log("board: ${scope.wire} seq ${op.seq} is not an op object; skipped")
            return null
        }
        return LogEntry(op.seq, scope, op.memberId, op.fromDevice, op.actorPermissions, json)
    }

    private fun keyFor(scope: Scope, epoch: Int): ByteArray? = when (scope) {
        Scope.SHARED -> keys.groupKey.takeIf { epoch == 0 }
        Scope.PRIVATE -> keys.privateKey(epoch)
    }

    /** Sends the outbox, oldest first, one at a time. Returns true when the server acked any. */
    private suspend fun flush(board: BoardEngine): Boolean {
        var any = false
        for (pending in board.outbox()) {
            if (pending.opId in acked) continue
            val (epoch, key) = when (pending.scope) {
                Scope.SHARED -> 0 to keys.groupKey
                Scope.PRIVATE -> keys.currentPrivate() ?: continue
            }
            val place = BoardCipher.Place(groupId, pending.scope.wire, pending.opId, epoch)
            val ct = BoardCipher.seal(key, place, pending.op.toString().toByteArray(Charsets.UTF_8))
            val result = try {
                link.append(pending.scope.wire, pending.opId, epoch, ct)
            } catch (timeout: TimeoutCancellationException) {
                log("board: no answer to an append (${timeout.javaClass.simpleName}); kept in the outbox")
                break
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failed: Exception) {
                // Timeout or a closed socket: keep it queued, the next catch-up sends it again.
                log("board: append failed (${failed.javaClass.simpleName}); kept in the outbox")
                break
            }
            when (result) {
                is AppendResult.Acked -> {
                    acked += pending.opId
                    any = true
                }
                is AppendResult.Refused -> {
                    if (result.retryable) {
                        log("board: append refused for now (${result.code}); kept in the outbox")
                        break
                    }
                    log("board: append refused (${result.code}); dropped from the outbox")
                    board.refused(pending.opId)
                    events.dropped(pending.opId, result.code)
                }
            }
        }
        return any
    }

    /**
     * New ids are minted here, never by the reducer (D10): a board `create` without `item.id`, and a
     * capability's add (`item.add`, `store.add`, ...: a `v: 2` op with `ns`) without `id`.
     */
    private fun withItemId(op: JsonObject): JsonObject {
        val kind = (op["kind"] as? JsonPrimitive)?.content
        if (op["ns"] != null && kind?.endsWith(".add") == true && op["id"] == null) {
            return JsonObject(op + ("id" to JsonPrimitive(newId())))
        }
        if (kind != "create") return op
        val item = op["item"] as? JsonObject ?: return op
        if (item["id"] != null) return op
        return JsonObject(op + ("item" to JsonObject(item + ("id" to JsonPrimitive(newId())))))
    }

    private fun save() {
        val board = engine ?: return
        if (store.readOnly) return
        try {
            store.save(BoardFile(board.snapshot(), local.shownAlerts, local.snoozes, local.quietHours))
        } catch (failed: Exception) {
            log("board: board.json not saved (${failed.javaClass.simpleName})")
        }
    }

    companion object {
        const val UPDATE_REQUIRED = "update_required"
        const val SCOPE_NOT_HELD = "scope_not_held"
        const val NOT_READY = "not_ready"
        const val DEFAULT_ROSTER_EVERY_MS = 10 * 60 * 1000L
    }
}
