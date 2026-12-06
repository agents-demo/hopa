package com.hopa.backend.store

import com.hopa.backend.board.AppendOutcome
import com.hopa.backend.board.BoardOp
import com.hopa.backend.board.BoardScopes
import com.hopa.backend.board.BoardStore
import com.hopa.backend.board.NewBoardOp
import com.hopa.backend.board.ScopeKeyRules
import com.hopa.backend.board.ScopeKeyState
import com.hopa.backend.board.ScopeKeyWrap
import com.hopa.backend.board.WrapOutcome
import com.hopa.backend.board.WrapRequest
import com.hopa.backend.board.WrapSnapshot
import java.sql.Connection
import java.sql.Timestamp
import java.time.Instant

/**
 * The board log in Postgres (V6). Every statement runs in a group
 * transaction, so the policies decide what this repository can see.
 *
 * An append first bumps `board_heads` with one upsert. That takes the row lock
 * every other append of the group waits on, so seqs are handed out one at a
 * time and the op-id check that follows sees every op committed before it. A
 * reused op id rolls back to a savepoint taken before the bump, so a duplicate
 * or a conflict never burns a seq.
 */
class PgBoardStore(
    private val db: Database,
    private val clock: () -> Long = System::currentTimeMillis,
) : BoardStore {
    override fun append(groupId: String, op: NewBoardOp): AppendOutcome = db.tenant(groupId) { connection ->
        val beforeBump = connection.setSavepoint()
        val seq = nextSeq(connection, groupId)
        val existing = findByOpId(connection, groupId, op.opId)
        if (existing != null) {
            connection.rollback(beforeBump)
            return@tenant if (existing.scope == op.scope && existing.bodyHash.contentEquals(op.bodyHash)) {
                AppendOutcome.Stored(existing.seq, duplicate = true)
            } else {
                AppendOutcome.Conflict
            }
        }
        connection.prepareStatement(
            """
            insert into board_ops(group_id, seq, scope, op_id, from_device, member_id,
                                  key_epoch, body, body_hash, size, created_at, actor_permissions)
            values (?::uuid, ?, ?, ?::uuid, ?::uuid, ?::uuid, ?, ?, ?, ?, ?,
                    coalesce((select array_agg(p.permission order by p.permission)
                              from member_permissions p
                              where p.group_id = ?::uuid and p.member_id = ?::uuid), '{}'))
            """.trimIndent(),
        ).use {
            it.setString(1, groupId)
            it.setLong(2, seq)
            it.setString(3, op.scope)
            it.setString(4, op.opId)
            it.setString(5, op.fromDevice)
            it.setString(6, op.memberId)
            it.setInt(7, op.keyEpoch)
            it.setBytes(8, op.body)
            it.setBytes(9, op.bodyHash)
            it.setInt(10, op.body.size)
            it.setTimestamp(11, timestamp(clock()))
            it.setString(12, groupId)
            it.setString(13, op.memberId)
            it.executeUpdate()
        }
        AppendOutcome.Stored(seq, duplicate = false)
    }

    override fun opsAfter(groupId: String, scope: String, after: Long, limit: Int): List<BoardOp> =
        db.tenant(groupId) { connection ->
            connection.prepareStatement(
                """
                select seq, scope, op_id, from_device, member_id, key_epoch, body, created_at, actor_permissions
                from board_ops
                where group_id = ?::uuid and scope = ? and seq > ?
                order by seq
                limit ?
                """.trimIndent(),
            ).use {
                it.setString(1, groupId)
                it.setString(2, scope)
                it.setLong(3, after)
                it.setInt(4, limit)
                it.executeQuery().use { rows ->
                    buildList {
                        while (rows.next()) {
                            add(
                                BoardOp(
                                    seq = rows.getLong(1),
                                    scope = rows.getString(2),
                                    opId = rows.getString(3),
                                    fromDevice = rows.getString(4),
                                    memberId = rows.getString(5),
                                    keyEpoch = rows.getInt(6),
                                    body = rows.getBytes(7),
                                    createdAt = rows.getTimestamp(8).time,
                                    actorPermissions = (rows.getArray(9).array as Array<*>).map { it as String },
                                ),
                            )
                        }
                    }
                }
            }
        }

    override fun head(groupId: String): Map<String, Long> = db.tenant(groupId) { connection ->
        connection.prepareStatement(
            "select scope, max(seq) from board_ops where group_id = ?::uuid group by scope",
        ).use {
            it.setString(1, groupId)
            it.executeQuery().use { rows ->
                buildMap { while (rows.next()) put(rows.getString(1), rows.getLong(2)) }
            }
        }
    }

    override fun putCursor(groupId: String, deviceId: String, scope: String, seq: Long) {
        db.tenant(groupId) { connection ->
            connection.prepareStatement(
                """
                insert into board_cursors(group_id, device_id, scope, last_seq, updated_at)
                values (?::uuid, ?::uuid, ?, ?, ?)
                on conflict (device_id, scope) do update
                  set last_seq = excluded.last_seq, updated_at = excluded.updated_at
                """.trimIndent(),
            ).use {
                it.setString(1, groupId)
                it.setString(2, deviceId)
                it.setString(3, scope)
                it.setLong(4, seq)
                it.setTimestamp(5, timestamp(clock()))
                it.executeUpdate()
            }
        }
    }

    override fun cursors(groupId: String, deviceId: String): Map<String, Long> =
        db.tenant(groupId) { connection ->
            connection.prepareStatement(
                "select scope, last_seq from board_cursors where group_id = ?::uuid and device_id = ?::uuid",
            ).use {
                it.setString(1, groupId)
                it.setString(2, deviceId)
                it.executeQuery().use { rows ->
                    buildMap { while (rows.next()) put(rows.getString(1), rows.getLong(2)) }
                }
            }
        }

    override fun putWrap(
        groupId: String,
        scope: String,
        keyEpoch: Int,
        deviceId: String,
        wrappedKey: ByteArray,
        wrapperDeviceId: String?,
    ) {
        db.tenant(groupId) { connection ->
            insertWrap(connection, groupId, scope, keyEpoch, deviceId, wrappedKey, wrapperDeviceId)
        }
    }

    override fun heldEpoch(groupId: String, deviceId: String, scope: String): Int? =
        db.tenant(groupId) { connection ->
            connection.prepareStatement(
                """
                select w.key_epoch
                from scope_key_wraps w
                where w.group_id = ?::uuid and w.scope = ? and w.device_id = ?::uuid
                  and w.key_epoch = (
                    select max(key_epoch) from scope_key_wraps
                    where group_id = ?::uuid and scope = ?
                  )
                """.trimIndent(),
            ).use {
                it.setString(1, groupId)
                it.setString(2, scope)
                it.setString(3, deviceId)
                it.setString(4, groupId)
                it.setString(5, scope)
                it.executeQuery().use { rows -> if (rows.next()) rows.getInt(1) else null }
            }
        }

    override fun scopeKeyWrap(groupId: String, deviceId: String, scope: String): ScopeKeyWrap? {
        val row = db.tenant(groupId) { connection ->
            connection.prepareStatement(
                """
                select w.key_epoch, w.wrapped_key, w.wrapper_device_id, d.public_key
                from scope_key_wraps w
                left join devices d on d.id = w.wrapper_device_id
                where w.group_id = ?::uuid and w.scope = ? and w.device_id = ?::uuid
                  and w.key_epoch = (
                    select max(key_epoch) from scope_key_wraps
                    where group_id = ?::uuid and scope = ?
                  )
                """.trimIndent(),
            ).use {
                it.setString(1, groupId)
                it.setString(2, scope)
                it.setString(3, deviceId)
                it.setString(4, groupId)
                it.setString(5, scope)
                it.executeQuery().use { rows ->
                    if (!rows.next()) {
                        null
                    } else {
                        ScopeKeyRow(
                            epoch = rows.getInt(1),
                            wrappedKey = rows.getBytes(2),
                            wrapperDeviceId = rows.getString(3),
                            wrapperPublicKey = rows.getBytes(4),
                        )
                    }
                }
            }
        } ?: return null

        // After V12.3 a shared wrap's wrapper can be the caller's or a member's
        // device in a personal group. The tenant join above cannot see it; the
        // narrow internal lookup policy names exactly that device (R32).
        val wrapperPublicKey = row.wrapperPublicKey ?: row.wrapperDeviceId?.let { wrapper ->
            db.boardSharedLookup(groupId, listOf(wrapper)) { connection ->
                connection.prepareStatement(
                    "select public_key from devices where id = ?::uuid",
                ).use {
                    it.setString(1, wrapper)
                    it.executeQuery().use { rows -> if (rows.next()) rows.getBytes(1) else null }
                }
            }
        }
        return ScopeKeyWrap(scope, row.epoch, row.wrappedKey, row.wrapperDeviceId, wrapperPublicKey)
    }

    private class ScopeKeyRow(
        val epoch: Int,
        val wrappedKey: ByteArray,
        val wrapperDeviceId: String?,
        val wrapperPublicKey: ByteArray?,
    )

    override fun permissions(groupId: String, memberId: String): Set<String> =
        db.tenant(groupId) { connection ->
            connection.prepareStatement(
                "select permission from member_permissions where group_id = ?::uuid and member_id = ?::uuid",
            ).use {
                it.setString(1, groupId)
                it.setString(2, memberId)
                it.executeQuery().use { rows -> buildSet { while (rows.next()) add(rows.getString(1)) } }
            }
        }

    override fun scopeKeyState(groupId: String, scope: String): ScopeKeyState =
        db.tenant(groupId) { connection -> state(connection, groupId, scope) }

    override fun writeWrap(groupId: String, request: WrapRequest): WrapOutcome {
        // One writer per group and scope until commit: the bootstrap check
        // and the insert that follows cannot interleave with another one, nor
        // with a permission change dropping the target's wraps.
        //
        // Both scopes may target a device that lives in the caller's personal
        // group while the wrap belongs to a shared group (R32/R37). The internal
        // lookup policy names the caller and target devices so the access query
        // can see them; the named group's own rows stay tenant-scoped.
        val write: (Connection) -> WrapOutcome = { connection -> writeWrapIn(connection, groupId, request) }
        return db.boardSharedLookup(
            groupId,
            listOf(request.callerDeviceId, request.targetDeviceId),
            write,
        )
    }

    private fun writeWrapIn(connection: Connection, groupId: String, request: WrapRequest): WrapOutcome {
        AdvisoryLocks.scopeKeyWraps(connection, groupId, request.scope)
        val state = state(connection, groupId, request.scope)
        val caller = accessOf(connection, groupId, request.scope, request.callerDeviceId)
        val target = accessOf(connection, groupId, request.scope, request.targetDeviceId)
        val current = state.currentEpoch
        val callerHolds = current != null && holds(connection, groupId, request.callerDeviceId, request.scope, current)
        val snapshot = WrapSnapshot(
            callerPrivate = caller?.private == true,
            callerMember = caller?.member == true,
            targetExists = target != null,
            targetPrivate = target?.private == true,
            targetMember = target?.member == true,
            state = state,
            callerHolds = callerHolds,
            callerManager = caller?.manager == true,
        )
        val outcome = ScopeKeyRules.decide(request, snapshot)
        if (outcome is WrapOutcome.Stored) {
            insertWrap(
                connection,
                groupId,
                request.scope,
                outcome.keyEpoch,
                request.targetDeviceId,
                request.wrappedKey,
                request.callerDeviceId,
            )
        }
        return outcome
    }

    private fun state(connection: Connection, groupId: String, scope: String): ScopeKeyState =
        connection.prepareStatement(
            """
            select (select max(key_epoch) from scope_key_wraps where group_id = ?::uuid and scope = ?),
                   (select max(key_epoch) from board_ops where group_id = ?::uuid and scope = ?)
            """.trimIndent(),
        ).use {
            it.setString(1, groupId)
            it.setString(2, scope)
            it.setString(3, groupId)
            it.setString(4, scope)
            it.executeQuery().use { rows ->
                rows.next()
                val current = rows.getInt(1).takeUnless { rows.wasNull() }
                val fromOps = rows.getInt(2).takeUnless { rows.wasNull() }
                ScopeKeyState(scope, current, maxOf(current ?: 0, fromOps ?: 0), fromOps)
            }
        }

    /**
     * A live device and what its member may do in this scope's group: for
     * `private`, [member] is true when the device is live in the group and
     * [private] says whether its member holds `board.private`; for `shared`, a
     * device is a member when its member's account has a live member row in the
     * group, or (an account-less founder) when it lives in the group itself
     * (R32, R50). [manager] says the caller's group-member row holds
     * `group.manage`.
     */
    private class DeviceAccess(val member: Boolean, val private: Boolean, val manager: Boolean = false)

    private fun accessOf(connection: Connection, groupId: String, scope: String, deviceId: String): DeviceAccess? =
        if (scope == BoardScopes.SHARED) {
            sharedAccessOf(connection, groupId, deviceId)
        } else {
            privateAccessOf(connection, groupId, deviceId)
        }

    /**
     * `private` follows `board.private`. A device may be a member of the named
     * group because it lives there (an account-less founder, or a legacy shared
     * device) or because its member's account has a live member row there (a
     * personal-space device, R37). The permission is checked on the group member
     * row in either case, never on the device's personal member row.
     */
    private fun privateAccessOf(connection: Connection, groupId: String, deviceId: String): DeviceAccess? =
        connection.prepareStatement(
            """
            with device as (
                select d.id, d.member_id, d.group_id, d.revoked_at, dm.account_id
                from devices d
                join members dm on dm.id = d.member_id and dm.removed_at is null
                where d.id = ?::uuid
            ),
            in_group as (
                select 1 from device
                where device.group_id = ?::uuid and device.revoked_at is null
            ),
            account_member as (
                select gm.id
                from device
                join members gm on gm.account_id = device.account_id
                where device.revoked_at is null
                  and device.account_id is not null
                  and gm.group_id = ?::uuid
                  and gm.removed_at is null
            ),
            holder as (
                select 1
                from device
                join member_permissions p
                  on p.member_id = device.member_id
                 and p.group_id = device.group_id
                 and p.permission = 'board.private'
                where device.group_id = ?::uuid and device.revoked_at is null
                union all
                select 1
                from account_member am
                join member_permissions p on p.member_id = am.id and p.permission = 'board.private'
            )
            select (exists (select 1 from in_group) or exists (select 1 from account_member)),
                   exists (select 1 from holder)
            """.trimIndent(),
        ).use {
            it.setString(1, deviceId)
            it.setString(2, groupId)
            it.setString(3, groupId)
            it.setString(4, groupId)
            it.executeQuery().use { rows ->
                if (!rows.next() || !rows.getBoolean(1)) {
                    null
                } else {
                    DeviceAccess(member = true, private = rows.getBoolean(2))
                }
            }
        }

    /**
     * A live device whose member's account is a live member of [groupId], or -
     * an account-less founder (R50) - whose own member is a live member of the
     * group it lives in. The device may live in a different (personal) group;
     * `boardSharedLookup` makes exactly the named devices and their member rows
     * visible for this query. The second column says the matching group member
     * holds `group.manage`, which a shared bootstrap requires (R6).
     */
    private fun sharedAccessOf(connection: Connection, groupId: String, deviceId: String): DeviceAccess? =
        connection.prepareStatement(
            """
            with device as (
                select d.id, d.member_id, d.group_id, d.revoked_at, dm.account_id
                from devices d
                join members dm on dm.id = d.member_id and dm.removed_at is null
                where d.id = ?::uuid
            ),
            account_member as (
                select gm.id
                from device
                join members gm on gm.account_id = device.account_id
                where device.account_id is not null
                  and device.revoked_at is null
                  and gm.group_id = ?::uuid
                  and gm.removed_at is null
            ),
            own_member as (
                select dm.id
                from device
                join members dm on dm.id = device.member_id
                where device.group_id = ?::uuid
                  and device.revoked_at is null
                  and dm.removed_at is null
            ),
            holder as (
                select 1
                from account_member am
                join member_permissions p
                  on p.member_id = am.id
                 and p.group_id = ?::uuid
                 and p.permission = 'group.manage'
                union all
                select 1
                from own_member om
                join member_permissions p
                  on p.member_id = om.id
                 and p.group_id = ?::uuid
                 and p.permission = 'group.manage'
            )
            select (exists (select 1 from account_member) or exists (select 1 from own_member)),
                   exists (select 1 from holder)
            """.trimIndent(),
        ).use {
            it.setString(1, deviceId)
            it.setString(2, groupId)
            it.setString(3, groupId)
            it.setString(4, groupId)
            it.setString(5, groupId)
            it.executeQuery().use { rows ->
                if (!rows.next() || !rows.getBoolean(1)) {
                    null
                } else {
                    DeviceAccess(member = true, private = false, manager = rows.getBoolean(2))
                }
            }
        }

    private fun holds(connection: Connection, groupId: String, deviceId: String, scope: String, epoch: Int): Boolean =
        connection.prepareStatement(
            "select 1 from scope_key_wraps " +
                "where group_id = ?::uuid and device_id = ?::uuid and scope = ? and key_epoch = ?",
        ).use {
            it.setString(1, groupId)
            it.setString(2, deviceId)
            it.setString(3, scope)
            it.setInt(4, epoch)
            it.executeQuery().use { rows -> rows.next() }
        }

    private fun insertWrap(
        connection: Connection,
        groupId: String,
        scope: String,
        keyEpoch: Int,
        deviceId: String,
        wrappedKey: ByteArray,
        wrapperDeviceId: String?,
    ) {
        connection.prepareStatement(
            """
            insert into scope_key_wraps(group_id, scope, key_epoch, device_id, wrapped_key,
                                        wrapper_device_id, wrapped_at)
            values (?::uuid, ?, ?, ?::uuid, ?, ?::uuid, ?)
            on conflict (device_id, group_id, scope, key_epoch) do update
              set wrapped_key = excluded.wrapped_key,
                  wrapper_device_id = excluded.wrapper_device_id,
                  wrapped_at = excluded.wrapped_at
            """.trimIndent(),
        ).use {
            it.setString(1, groupId)
            it.setString(2, scope)
            it.setInt(3, keyEpoch)
            it.setString(4, deviceId)
            it.setBytes(5, wrappedKey)
            it.setString(6, wrapperDeviceId)
            it.setTimestamp(7, timestamp(clock()))
            it.executeUpdate()
        }
    }

    private class Existing(val seq: Long, val scope: String, val bodyHash: ByteArray)

    private fun nextSeq(connection: Connection, groupId: String): Long =
        connection.prepareStatement(
            """
            insert into board_heads(group_id, last_seq) values (?::uuid, 1)
            on conflict (group_id) do update set last_seq = board_heads.last_seq + 1
            returning last_seq
            """.trimIndent(),
        ).use {
            it.setString(1, groupId)
            it.executeQuery().use { rows ->
                rows.next()
                rows.getLong(1)
            }
        }

    private fun findByOpId(connection: Connection, groupId: String, opId: String): Existing? =
        connection.prepareStatement(
            "select seq, scope, body_hash from board_ops where group_id = ?::uuid and op_id = ?::uuid",
        ).use {
            it.setString(1, groupId)
            it.setString(2, opId)
            it.executeQuery().use { rows ->
                if (rows.next()) Existing(rows.getLong(1), rows.getString(2), rows.getBytes(3)) else null
            }
        }

    private fun timestamp(millis: Long): Timestamp = Timestamp.from(Instant.ofEpochMilli(millis))
}
