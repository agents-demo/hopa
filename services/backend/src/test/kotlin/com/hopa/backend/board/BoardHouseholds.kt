package com.hopa.backend.board

import com.hopa.backend.auth.DeviceIdentity
import com.hopa.backend.harness.PostgresHarness
import com.hopa.backend.harness.grantPermissions
import com.hopa.backend.harness.newDevice
import com.hopa.backend.harness.newHousehold
import com.hopa.backend.harness.seedHousehold
import com.hopa.backend.harness.seedMember
import com.hopa.backend.members.Permissions
import java.util.UUID

/** Seeds board households in Postgres through the harness. */
object BoardHouseholds {
    /** Holds `board.private`: may read and write the private scope. */
    val HOLDER: Set<String> = setOf(Permissions.BOARD_PRIVATE)

    /** Holds `board.private` and manages the group, as a household founder does. */
    val MANAGER: Set<String> = Permissions.FOUNDER

    /** A member with no permission. */
    val MEMBER: Set<String> = emptySet()

    /** A new household with one device per entry of [members], each of its own member with those permissions. */
    fun seed(members: List<Set<String>>): List<DeviceIdentity> {
        val db = PostgresHarness.appDatabase()
        val household = newHousehold()
        return members.mapIndexed { index, permissions ->
            val device = newDevice()
            val member = UUID.randomUUID().toString()
            if (index == 0) {
                seedHousehold(db, household, device, member)
                grantPermissions(db, household, member, permissions)
            } else {
                seedMember(db, household, member, device, permissions)
            }
            DeviceIdentity(device, household, member)
        }
    }

    /**
     * Gives the device's member a verified account, as sign-up does: the board plans reminders only
     * for members with an account (`hasAccount` in `GET /v1/members`).
     */
    fun linkAccount(device: DeviceIdentity) {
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
        db.tenant(device.householdId) { connection ->
            connection.prepareStatement("update members set account_id = ?::uuid where id = ?::uuid").use {
                it.setString(1, accountId)
                it.setString(2, device.memberId)
                it.executeUpdate()
            }
        }
    }

    /** Sets the display name of the device's member (the harness seeds every member as "Test"). */
    fun rename(device: DeviceIdentity, name: String) {
        PostgresHarness.appDatabase().tenant(device.householdId) { connection ->
            connection.prepareStatement("update members set display_name = ? where id = ?::uuid").use {
                it.setString(1, name)
                it.setString(2, device.memberId)
                it.executeUpdate()
            }
        }
    }

    /** Stores a device's raw X25519 public key, as a claim does. */
    fun setPublicKey(device: DeviceIdentity, publicKey: ByteArray) {
        PostgresHarness.appDatabase().tenant(device.householdId) { connection ->
            connection.prepareStatement("update devices set public_key = ?, alg = 'x25519' where id = ?::uuid").use {
                it.setBytes(1, publicKey)
                it.setString(2, device.deviceId)
                it.executeUpdate()
            }
        }
    }
}
