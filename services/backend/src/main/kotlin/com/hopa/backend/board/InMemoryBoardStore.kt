package com.hopa.backend.board

import com.hopa.backend.members.Permissions

/**
 * The board log for protocol tests. One lock per store keeps the seq and the
 * op-id index consistent, as the head row does in Postgres, and serializes
 * wrap writes as the advisory lock does. Devices and their members'
 * permissions exist only once [registerDevice] names them; a server without a
 * database has no permission API, so they never change here.
 */
class InMemoryBoardStore(
    private val clock: () -> Long = System::currentTimeMillis,
) : BoardStore {
    private class StoredOp(val op: BoardOp, val bodyHash: ByteArray)

    private class Wrap(
        val scope: String,
        val keyEpoch: Int,
        val deviceId: String,
        val wrappedKey: ByteArray,
        val wrapperDeviceId: String?,
    )

    private class Device(val groupId: String, val memberId: String, val publicKey: ByteArray?)

    private val lock = Any()
    private val ops = mutableMapOf<String, MutableList<StoredOp>>()
    private val byOpId = mutableMapOf<String, StoredOp>()
    private val cursors = mutableMapOf<String, MutableMap<String, Long>>()
    private val wraps = mutableMapOf<String, MutableList<Wrap>>()
    private val devices = mutableMapOf<String, Device>()
    private val permissions = mutableMapOf<String, Set<String>>()

    /** Makes a device and its member's permissions known to the wrap rules. */
    fun registerDevice(
        groupId: String,
        deviceId: String,
        memberId: String,
        memberPermissions: Set<String>,
        publicKey: ByteArray? = null,
    ) {
        synchronized(lock) {
            devices[deviceId] = Device(groupId, memberId, publicKey)
            permissions["$groupId/$memberId"] = memberPermissions
        }
    }

    override fun append(groupId: String, op: NewBoardOp): AppendOutcome = synchronized(lock) {
        val key = "$groupId/${op.opId}"
        byOpId[key]?.let { stored ->
            return@synchronized if (stored.op.scope == op.scope && stored.bodyHash.contentEquals(op.bodyHash)) {
                AppendOutcome.Stored(stored.op.seq, duplicate = true)
            } else {
                AppendOutcome.Conflict
            }
        }
        val log = ops.getOrPut(groupId) { mutableListOf() }
        val seq = log.size + 1L
        val stored = StoredOp(
            BoardOp(
                seq, op.scope, op.opId, op.fromDevice, op.memberId, op.keyEpoch, op.body.copyOf(), clock(),
                actorPermissions = permissions["$groupId/${op.memberId}"].orEmpty().sorted(),
            ),
            op.bodyHash,
        )
        log += stored
        byOpId[key] = stored
        AppendOutcome.Stored(seq, duplicate = false)
    }

    override fun opsAfter(groupId: String, scope: String, after: Long, limit: Int): List<BoardOp> =
        synchronized(lock) {
            ops[groupId].orEmpty()
                .asSequence()
                .map { it.op }
                .filter { it.scope == scope && it.seq > after }
                .take(limit)
                .toList()
        }

    override fun head(groupId: String): Map<String, Long> = synchronized(lock) {
        ops[groupId].orEmpty()
            .groupBy({ it.op.scope }, { it.op.seq })
            .mapValues { (_, seqs) -> seqs.max() }
    }

    override fun putCursor(groupId: String, deviceId: String, scope: String, seq: Long) {
        synchronized(lock) { cursors.getOrPut("$groupId/$deviceId") { mutableMapOf() }[scope] = seq }
    }

    override fun cursors(groupId: String, deviceId: String): Map<String, Long> = synchronized(lock) {
        cursors["$groupId/$deviceId"].orEmpty().toMap()
    }

    override fun putWrap(
        groupId: String,
        scope: String,
        keyEpoch: Int,
        deviceId: String,
        wrappedKey: ByteArray,
        wrapperDeviceId: String?,
    ) {
        synchronized(lock) {
            val list = wraps.getOrPut(groupId) { mutableListOf() }
            list.removeAll { it.scope == scope && it.keyEpoch == keyEpoch && it.deviceId == deviceId }
            list += Wrap(scope, keyEpoch, deviceId, wrappedKey.copyOf(), wrapperDeviceId)
        }
    }

    override fun heldEpoch(groupId: String, deviceId: String, scope: String): Int? = synchronized(lock) {
        val inScope = wraps[groupId].orEmpty().filter { it.scope == scope }
        val current = inScope.maxOfOrNull { it.keyEpoch } ?: return@synchronized null
        current.takeIf { inScope.any { it.keyEpoch == current && it.deviceId == deviceId } }
    }

    override fun scopeKeyWrap(groupId: String, deviceId: String, scope: String): ScopeKeyWrap? = synchronized(lock) {
        val current = currentEpoch(groupId, scope) ?: return@synchronized null
        val wrap = wraps[groupId].orEmpty()
            .firstOrNull { it.scope == scope && it.keyEpoch == current && it.deviceId == deviceId }
            ?: return@synchronized null
        ScopeKeyWrap(
            scope,
            wrap.keyEpoch,
            wrap.wrappedKey.copyOf(),
            wrap.wrapperDeviceId,
            wrap.wrapperDeviceId?.let { devices[it]?.publicKey?.copyOf() },
        )
    }

    override fun scopeKeyState(groupId: String, scope: String): ScopeKeyState = synchronized(lock) {
        state(groupId, scope)
    }

    override fun permissions(groupId: String, memberId: String): Set<String> = synchronized(lock) {
        permissions["$groupId/$memberId"].orEmpty()
    }

    override fun writeWrap(groupId: String, request: WrapRequest): WrapOutcome = synchronized(lock) {
        val state = state(groupId, request.scope)
        val current = state.currentEpoch
        val caller = accessOf(groupId, request.callerDeviceId)
        val target = accessOf(groupId, request.targetDeviceId)
        val snapshot = WrapSnapshot(
            callerPrivate = caller?.private == true,
            callerMember = caller?.member == true,
            targetExists = target != null,
            targetPrivate = target?.private == true,
            targetMember = target?.member == true,
            state = state,
            callerHolds = current != null && wraps[groupId].orEmpty().any {
                it.scope == request.scope && it.keyEpoch == current && it.deviceId == request.callerDeviceId
            },
            callerManager = caller?.manager == true,
        )
        val outcome = ScopeKeyRules.decide(request, snapshot)
        if (outcome is WrapOutcome.Stored) {
            putWrap(groupId, request.scope, outcome.keyEpoch, request.targetDeviceId, request.wrappedKey, request.callerDeviceId)
        }
        outcome
    }

    private fun currentEpoch(groupId: String, scope: String): Int? =
        wraps[groupId].orEmpty().filter { it.scope == scope }.maxOfOrNull { it.keyEpoch }

    private fun state(groupId: String, scope: String): ScopeKeyState {
        val current = currentEpoch(groupId, scope)
        val fromOps = ops[groupId].orEmpty().filter { it.op.scope == scope }.maxOfOrNull { it.op.keyEpoch }
        return ScopeKeyState(scope, current, maxOf(current ?: 0, fromOps ?: 0), fromOps)
    }

    private class Access(val member: Boolean, val private: Boolean, val manager: Boolean)

    private fun accessOf(groupId: String, deviceId: String): Access? {
        val device = devices[deviceId]?.takeIf { it.groupId == groupId } ?: return null
        val permissions = permissions["$groupId/${device.memberId}"].orEmpty()
        return Access(
            member = true,
            private = Permissions.BOARD_PRIVATE in permissions,
            manager = Permissions.GROUP_MANAGE in permissions,
        )
    }
}
