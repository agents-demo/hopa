package com.hopa.backend.console

import com.hopa.backend.admin.AccountRemoval
import com.hopa.backend.gateway.DeviceRegistry
import com.hopa.backend.harness.PostgresHarness
import com.hopa.backend.harness.newDevice
import com.hopa.backend.harness.newGroup
import com.hopa.backend.log.EventLog
import com.hopa.backend.store.PgDevices
import java.util.UUID
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** AccountRemoval against a DigitalMate-backed account (null phone/password + account_identities row). */
class AccountRemovalIdentityTest {
    private val db = PostgresHarness.appDatabase()
    private val registry = DeviceRegistry()
    private val removal = AccountRemoval(db, PgDevices(db), registry::kick, EventLog.None)
    private val adminId = UUID.randomUUID().toString()

    private data class Fixture(
        val groupId: String,
        val memberId: String,
        val accountId: String,
        val deviceId: String,
        val issuer: String,
        val subject: String,
    )

    private fun seedDigitalMateAccount(): Fixture {
        val groupId = newGroup()
        val memberId = UUID.randomUUID().toString()
        val accountId = UUID.randomUUID().toString()
        val deviceId = newDevice()
        val issuer = "http://127.0.0.1:18094"
        val subject = "dm-" + UUID.randomUUID().toString().replace("-", "")
        db.read { connection ->
            connection.prepareStatement(
                "insert into accounts(id, phone, password_hash) values (?::uuid, null, null)",
            ).use {
                it.setString(1, accountId)
                it.executeUpdate()
            }
            connection.prepareStatement(
                "insert into account_identities(account_id, issuer, subject) values (?::uuid, ?, ?)",
            ).use {
                it.setString(1, accountId)
                it.setString(2, issuer)
                it.setString(3, subject)
                it.executeUpdate()
            }
        }
        db.tenant(groupId) { connection ->
            connection.prepareStatement(
                "insert into groups(id, name, kind, type, owner_account_id) " +
                    "values (?::uuid, 'Me', 'personal', null, ?::uuid)",
            ).use {
                it.setString(1, groupId)
                it.setString(2, accountId)
                it.executeUpdate()
            }
            connection.prepareStatement(
                "insert into members(id, group_id, role, display_name, account_id, kind) " +
                    "values (?::uuid, ?::uuid, 'owner', 'Alice', ?::uuid, 'person')",
            ).use {
                it.setString(1, memberId)
                it.setString(2, groupId)
                it.setString(3, accountId)
                it.executeUpdate()
            }
            connection.prepareStatement(
                "insert into devices(id, group_id, member_id, platform, name) " +
                    "values (?::uuid, ?::uuid, ?::uuid, 'android', 'Pixel')",
            ).use {
                it.setString(1, deviceId)
                it.setString(2, groupId)
                it.setString(3, memberId)
                it.executeUpdate()
            }
        }
        return Fixture(groupId, memberId, accountId, deviceId, issuer, subject)
    }

    private fun accountExists(accountId: String): Boolean = db.read { connection ->
        connection.prepareStatement("select count(*) from accounts where id = ?::uuid").use {
            it.setString(1, accountId)
            it.executeQuery().use { rows -> rows.next(); rows.getInt(1) > 0 }
        }
    }

    private fun identityCount(accountId: String): Int = db.read { connection ->
        connection.prepareStatement("select count(*) from account_identities where account_id = ?::uuid").use {
            it.setString(1, accountId)
            it.executeQuery().use { rows -> rows.next(); rows.getInt(1) }
        }
    }

    private fun groupExists(groupId: String): Boolean = db.tenant(groupId) { connection ->
        connection.createStatement().use { statement ->
            statement.executeQuery("select count(*) from groups").use { rows -> rows.next(); rows.getInt(1) > 0 }
        }
    }

    private fun deviceExists(groupId: String, deviceId: String): Boolean =
        db.tenant(groupId) { connection ->
            connection.prepareStatement("select count(*) from devices where id = ?::uuid").use {
                it.setString(1, deviceId)
                it.executeQuery().use { rows -> rows.next(); rows.getInt(1) > 0 }
            }
        }

    @Test
    fun `removing a DigitalMate account erases the identity, group, devices and account`() {
        val fixture = seedDigitalMateAccount()

        val outcome = removal.remove(adminId, fixture.groupId, fixture.memberId)

        assertTrue(outcome is AccountRemoval.Outcome.Removed, outcome.toString())
        assertFalse(accountExists(fixture.accountId), "the account row must be gone")
        assertEquals(0, identityCount(fixture.accountId), "the identity row must be gone")
        assertFalse(groupExists(fixture.groupId), "the group must be gone")
        assertFalse(deviceExists(fixture.groupId, fixture.deviceId), "the device must be gone")
    }

    @Test
    fun `a shared-group conflict rolls back the identity deletion and keeps everything`() {
        val fixture = seedDigitalMateAccount()
        val otherGroup = newGroup()
        db.tenant(otherGroup) { connection ->
            connection.prepareStatement(
                "insert into groups(id, name, kind, type) values (?::uuid, 'Other', 'shared', 'family')",
            ).use {
                it.setString(1, otherGroup)
                it.executeUpdate()
            }
            connection.prepareStatement(
                "insert into members(id, group_id, role, display_name, account_id) " +
                    "values (?::uuid, ?::uuid, 'member', 'Bob', ?::uuid)",
            ).use {
                it.setString(1, UUID.randomUUID().toString())
                it.setString(2, otherGroup)
                it.setString(3, fixture.accountId)
                it.executeUpdate()
            }
        }

        val outcome = removal.remove(adminId, fixture.groupId, fixture.memberId)

        assertTrue(outcome is AccountRemoval.Outcome.Refused, outcome.toString())
        assertEquals("E_CONFLICT", (outcome as AccountRemoval.Outcome.Refused).code)
        assertTrue(accountExists(fixture.accountId), "the account must survive")
        assertEquals(1, identityCount(fixture.accountId), "the identity deletion must roll back")
        assertTrue(groupExists(fixture.groupId), "the group must survive")
        assertTrue(deviceExists(fixture.groupId, fixture.deviceId), "the device must survive")
    }
}
