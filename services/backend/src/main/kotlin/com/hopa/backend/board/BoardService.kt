package com.hopa.backend.board

import com.hopa.backend.auth.DeviceIdentity
import com.hopa.backend.members.Permissions
import com.hopa.backend.protocol.GatewayError
import java.util.UUID

/**
 * The board's rules on top of [BoardStore] (ADR-0033, ADR-0034).
 *
 * The scope rule lives here, not in RLS: a device reads or writes `private`
 * only while it holds a `scope_key_wraps` row for `private` at the current
 * epoch; otherwise the call is `E_SCOPE`. `shared` is open to every member to
 * read, and to write only while the member holds `board.write` and the device
 * holds the current `shared` epoch (the group key, which starts at 0). The
 * caller's group, device and member always come from [DeviceIdentity], never
 * from the request.
 *
 * Key epochs: an op carries the current epoch of its scope, the one the device
 * holds. The server does not know the key, only which device was given a wrap.
 */
class BoardService(
    private val store: BoardStore,
    private val maxCiphertextBytes: Int = MAX_CIPHERTEXT_BYTES,
    private val maxPage: Int = MAX_PAGE,
) {
    fun append(
        caller: DeviceIdentity,
        opId: String,
        scope: String,
        keyEpoch: Int,
        ciphertext: ByteArray,
    ): BoardResult<BoardAck> {
        unknownScope(scope)?.let { return it }
        if (!isUuid(opId)) return schema("op id must be a UUID")
        if (ciphertext.size < MIN_CIPHERTEXT_BYTES) return schema("ciphertext is shorter than IV and tag")
        if (ciphertext.size > maxCiphertextBytes) return schema("ciphertext is larger than $maxCiphertextBytes bytes")
        if (scope == BoardScopes.SHARED && Permissions.BOARD_WRITE !in store.permissions(caller.groupId, caller.memberId)) {
            return BoardResult.Failed(GatewayError("E_SCOPE", "this member may not append to the shared board"))
        }
        val expectedEpoch = store.heldEpoch(caller.groupId, caller.deviceId, scope) ?: return refused(scope)
        if (keyEpoch != expectedEpoch) return refused(scope)
        val op = NewBoardOp(opId, scope, caller.deviceId, caller.memberId, keyEpoch, ciphertext)
        return when (val outcome = store.append(caller.groupId, op)) {
            is AppendOutcome.Stored -> BoardResult.Ok(BoardAck(scope, outcome.seq, outcome.duplicate))
            AppendOutcome.Conflict -> BoardResult.Failed(
                GatewayError("E_CONFLICT", "op id already stored with another body or scope"),
            )
        }
    }

    fun opsAfter(caller: DeviceIdentity, scope: String, after: Long, limit: Int? = null): BoardResult<BoardPage> {
        unknownScope(scope)?.let { return it }
        if (after < 0) return schema("after must not be negative")
        if (limit != null && limit < 1) return schema("limit must be positive")
        if (!mayRead(caller, scope)) return refused(scope)
        val pageSize = minOf(limit ?: maxPage, maxPage)
        val fetched = store.opsAfter(caller.groupId, scope, after, pageSize + 1)
        return BoardResult.Ok(BoardPage(fetched.take(pageSize), hasMore = fetched.size > pageSize))
    }

    /** The latest seq of every scope this device may read; 0 for a scope with no op yet. */
    fun head(caller: DeviceIdentity): Map<String, Long> {
        val latest = store.head(caller.groupId)
        return BoardScopes.ALL
            .filter { mayRead(caller, it) }
            .associateWith { latest[it] ?: 0L }
    }

    /** Records what this device has applied in [scope]. */
    fun putCursor(caller: DeviceIdentity, scope: String, seq: Long): BoardResult<Unit> {
        unknownScope(scope)?.let { return it }
        if (seq < 0) return schema("seq must not be negative")
        if (!mayRead(caller, scope)) return refused(scope)
        store.putCursor(caller.groupId, caller.deviceId, scope, seq)
        return BoardResult.Ok(Unit)
    }

    /** True when [caller] may read and write [scope] now. */
    fun mayRead(caller: DeviceIdentity, scope: String): Boolean = when (scope) {
        BoardScopes.SHARED -> true
        BoardScopes.PRIVATE -> store.heldEpoch(caller.groupId, caller.deviceId, scope) != null
        else -> false
    }

    private fun unknownScope(scope: String): BoardResult.Failed? =
        if (scope in BoardScopes.ALL) null else schema("unknown scope")

    private fun schema(message: String) = BoardResult.Failed(GatewayError("E_SCHEMA", message))

    private fun refused(scope: String) =
        BoardResult.Failed(GatewayError("E_SCOPE", "this device holds no current key for scope $scope"))

    private fun isUuid(value: String): Boolean =
        runCatching { UUID.fromString(value).toString() == value.lowercase() }.getOrDefault(false)

    companion object {
        /** Raw ciphertext cap, so a `board.op` frame stays under the 64 KiB frame cap. */
        const val MAX_CIPHERTEXT_BYTES = 44 * 1024

        /** IV (12) and GCM tag (16): the shortest well-formed ciphertext. */
        const val MIN_CIPHERTEXT_BYTES = 28

        const val MAX_PAGE = 500
    }
}
