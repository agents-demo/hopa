package com.hopa.backend.board

import com.hopa.backend.auth.DeviceIdentity
import com.hopa.backend.harness.PostgresHarness
import com.hopa.backend.harness.grantPermissions
import com.hopa.backend.harness.newDevice
import com.hopa.backend.harness.newGroup
import com.hopa.backend.harness.seedGroup
import com.hopa.backend.harness.seedMember
import com.hopa.backend.members.Permissions
import java.util.UUID

/** Seeds board groups in Postgres through the harness. */
object BoardGroups {
    /** Holds `board.private` and writes the shared board, as a parent does. */
    val HOLDER: Set<String> = setOf(Permissions.BOARD_PRIVATE, Permissions.BOARD_WRITE)

    /** Holds the shared-group template's creator set. */
    val MANAGER: Set<String> = Permissions.TEMPLATE_CREATOR

    /** Every template member: may append to the shared board, nothing else. */
    val MEMBER: Set<String> = Permissions.TEMPLATE_MEMBER

    /** A member with no permission at all (a reader, or a stripped member). */
    val READER: Set<String> = emptySet()

    /**
     * A new group with one device per entry of [members], each of its own member
     * with those permissions. [groupId] is fixed only by a fixture replay that
     * must name the same group in its vectors.
     *
     * Each device also gets the `shared` epoch-0 wrap V12.2 backfills, as a
     * family group created before this release would: the board then opens
     * without the test having to seed a key by hand.
     */
    fun seed(members: List<Set<String>>, groupId: String = newGroup()): List<DeviceIdentity> {
        val db = PostgresHarness.appDatabase()
        val group = groupId
        return members.mapIndexed { index, permissions ->
            val device = newDevice()
            val member = UUID.randomUUID().toString()
            if (index == 0) {
                seedGroup(db, group, device, member)
                grantPermissions(db, group, member, permissions)
            } else {
                seedMember(db, group, member, device, permissions)
            }
            seedSharedWrap(db, group, device)
            DeviceIdentity(device, group, member)
        }
    }

    /** The `shared` epoch-0 wrap every backfilled device has; the wrapper is unknown, as V12.2 copies it. */
    fun seedSharedWrap(db: com.hopa.backend.store.Database, group: String, device: String) {
        db.tenant(group) { connection ->
            connection.prepareStatement(
                "insert into scope_key_wraps(group_id, scope, key_epoch, device_id, wrapped_key) " +
                    "values (?::uuid, 'shared', 0, ?::uuid, ?) on conflict do nothing",
            ).use {
                it.setString(1, group)
                it.setString(2, device)
                it.setBytes(3, ByteArray(60) { 7 })
                it.executeUpdate()
            }
        }
    }

    /**
     * Gives the device's member a verified account, as sign-up does: the board plans reminders only
     * for members with an account (`hasAccount` in `GET /v1/groups/{id}/members`).
     */
    fun linkAccount(device: DeviceIdentity): String {
        val db = PostgresHarness.appDatabase()
        val accountId = UUID.randomUUID().toString()
        db.read { connection ->
            connection.prepareStatement(
                "insert into accounts(id, phone, password_hash, verified_at) values (?::uuid, ?, 'hash', now())",
            ).use {
                it.setString(1, accountId)
                it.setString(2, "+9725" + accountId.filter(Char::isDigit).padEnd(8, '0').take(8))
                it.executeUpdate()
            }
        }
        db.tenant(device.groupId) { connection ->
            connection.prepareStatement("update members set account_id = ?::uuid where id = ?::uuid").use {
                it.setString(1, accountId)
                it.setString(2, device.memberId)
                it.executeUpdate()
            }
        }
        return accountId
    }

    /** Sets the display name of the device's member (the harness seeds every member as "Test"). */
    fun rename(device: DeviceIdentity, name: String) {
        PostgresHarness.appDatabase().tenant(device.groupId) { connection ->
            connection.prepareStatement("update members set display_name = ? where id = ?::uuid").use {
                it.setString(1, name)
                it.setString(2, device.memberId)
                it.executeUpdate()
            }
        }
    }

    /** Stores a device's raw X25519 public key, as a claim does. */
    fun setPublicKey(device: DeviceIdentity, publicKey: ByteArray) {
        PostgresHarness.appDatabase().tenant(device.groupId) { connection ->
            connection.prepareStatement("update devices set public_key = ?, alg = 'x25519' where id = ?::uuid").use {
                it.setBytes(1, publicKey)
                it.setString(2, device.deviceId)
                it.executeUpdate()
            }
        }
    }
}
