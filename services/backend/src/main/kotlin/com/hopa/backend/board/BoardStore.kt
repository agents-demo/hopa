package com.hopa.backend.board

/**
 * The group's board log. Every call is scoped to one group; the
 * scope rule (who may read `private`) lives in [BoardService], not here.
 */
interface BoardStore {
    /**
     * Appends [op] at the group's next seq. Seqs of one group have no
     * gap and no duplicate. The same op id with the same body hash and scope
     * returns the stored seq as a duplicate and writes nothing; with another
     * body or scope it is a [AppendOutcome.Conflict].
     */
    fun append(groupId: String, op: NewBoardOp): AppendOutcome

    /** Up to [limit] ops of [scope] with a seq above [after], ascending. */
    fun opsAfter(groupId: String, scope: String, after: Long, limit: Int): List<BoardOp>

    /** The latest seq per scope that has any op. */
    fun head(groupId: String): Map<String, Long>

    fun putCursor(groupId: String, deviceId: String, scope: String, seq: Long)

    fun cursors(groupId: String, deviceId: String): Map<String, Long>

    fun putWrap(
        groupId: String,
        scope: String,
        keyEpoch: Int,
        deviceId: String,
        wrappedKey: ByteArray,
        wrapperDeviceId: String?,
    )

    /**
     * The current epoch of [scope] (the highest epoch with any wrap in the
     * group) when [deviceId] holds a wrap at it; null otherwise.
     */
    fun heldEpoch(groupId: String, deviceId: String, scope: String): Int?

    /** [deviceId]'s wrap of [scope] at the current epoch, or null when it holds none. */
    fun scopeKeyWrap(groupId: String, deviceId: String, scope: String): ScopeKeyWrap?

    /** The permission names [memberId] holds in [groupId]. */
    fun permissions(groupId: String, memberId: String): Set<String>

    fun scopeKeyState(groupId: String, scope: String): ScopeKeyState

    /**
     * Stores a wrap when [ScopeKeyRules] allow it. The rules are checked on a
     * snapshot read in the same transaction as the write, serialized per
     * group and scope, so two devices cannot bootstrap two keys. Permission
     * changes take the same lock, so a member losing `board.private` cannot
     * receive a wrap after the drop.
     */
    fun writeWrap(groupId: String, request: WrapRequest): WrapOutcome
}
