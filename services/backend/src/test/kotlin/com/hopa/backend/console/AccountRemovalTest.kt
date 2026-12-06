package com.hopa.backend.console

import com.hopa.backend.admin.AccountRemoval
import com.hopa.backend.auth.DeviceIdentity
import com.hopa.backend.gateway.DeviceRegistry
import com.hopa.backend.harness.PostgresHarness
import com.hopa.backend.harness.newDevice
import com.hopa.backend.harness.newGroup
import com.hopa.backend.log.EventLog
import com.hopa.backend.store.PgDevices
import java.security.SecureRandom
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.channels.Channel
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test

/** The console's account eraser: what it removes, what it refuses, what it cuts. */
class AccountRemovalTest {
    private val db = PostgresHarness.appDatabase()
    private val events = CopyOnWriteArrayList<Pair<String, Map<String, String>>>()
    private val log = EventLog { name, fields -> events += name to fields }
    private val registry = DeviceRegistry()
    private val removal = AccountRemoval(db, PgDevices(db), registry::kick, log)
    private val random = SecureRandom()
    private val adminId = UUID.randomUUID().toString()

    private data class Fixture(
        val groupId: String,
        val memberId: String,
        val accountId: String,
        val phone: String,
        val deviceId: String,
    )

    @BeforeEach
    fun setUp() {
        events.clear()
    }

    private fun uniquePhone(): String =
        "+9725" + (1..4).joinToString("") { random.nextInt(10).toString() } + "4567"

    private fun seedAccountGroup(withAccount: Boolean = true): Fixture {
        val groupId = newGroup()
        val memberId = UUID.randomUUID().toString()
        val accountId = UUID.randomUUID().toString()
        val phone = uniquePhone()
        val deviceId = newDevice()
        if (withAccount) {
            db.read { connection ->
                connection.prepareStatement(
                    "insert into accounts(id, phone, password_hash, verified_at) " +
                        "values (?::uuid, ?, 'hash', now())",
                ).use {
                    it.setString(1, accountId)
                    it.setString(2, phone)
                    it.executeUpdate()
                }
            }
        }
        db.tenant(groupId) { connection ->
            if (withAccount) {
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
            } else {
                connection.prepareStatement(
                    "insert into groups(id, name, kind, type) values (?::uuid, 'Home', 'shared', 'family')",
                ).use {
                    it.setString(1, groupId)
                    it.executeUpdate()
                }
                connection.prepareStatement(
                    "insert into members(id, group_id, role, display_name) " +
                        "values (?::uuid, ?::uuid, 'owner', 'Alice')",
                ).use {
                    it.setString(1, memberId)
                    it.setString(2, groupId)
                    it.executeUpdate()
                }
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
        return Fixture(groupId, memberId, accountId, phone, deviceId)
    }

    private fun groupExists(groupId: String): Boolean = db.tenant(groupId) { connection ->
        connection.createStatement().use { statement ->
            statement.executeQuery("select count(*) from groups").use { rows ->
                rows.next()
                rows.getInt(1) > 0
            }
        }
    }

    private fun deviceExists(groupId: String, deviceId: String): Boolean =
        db.tenant(groupId) { connection ->
            connection.prepareStatement("select count(*) from devices where id = ?::uuid").use {
                it.setString(1, deviceId)
                it.executeQuery().use { rows ->
                    rows.next()
                    rows.getInt(1) > 0
                }
            }
        }

    private fun accountExists(accountId: String): Boolean = db.read { connection ->
        connection.prepareStatement("select count(*) from accounts where id = ?::uuid").use {
            it.setString(1, accountId)
            it.executeQuery().use { rows ->
                rows.next()
                rows.getInt(1) > 0
            }
        }
    }

    @Test
    fun `removing an account erases its group, devices and account row`() {
        val fixture = seedAccountGroup()

        val outcome = removal.remove(adminId, fixture.groupId, fixture.memberId)

        assertTrue(outcome is AccountRemoval.Outcome.Removed, outcome.toString())
        assertEquals(1, (outcome as AccountRemoval.Outcome.Removed).devices)
        assertFalse(groupExists(fixture.groupId), "the group must be gone")
        assertFalse(accountExists(fixture.accountId), "the account row must be gone")
        assertFalse(deviceExists(fixture.groupId, fixture.deviceId), "the device must be gone")
        val audited = events.single { it.first == "admin.account.remove" }
        assertEquals(adminId, audited.second["admin_id"])
        assertEquals(fixture.groupId, audited.second["group_id"])
        assertFalse(audited.second.containsKey("phone"), "the phone must not be logged")
    }

    @Test
    fun `a member with no account is refused and nothing is deleted`() {
        val fixture = seedAccountGroup(withAccount = false)

        val outcome = removal.remove(adminId, fixture.groupId, fixture.memberId)

        assertTrue(outcome is AccountRemoval.Outcome.Refused, outcome.toString())
        assertTrue(groupExists(fixture.groupId), "the group must survive")
        assertTrue(deviceExists(fixture.groupId, fixture.deviceId), "the device must survive")
        assertTrue(events.none { it.first == "admin.account.remove" })
    }

    @Test
    fun `an unknown group is refused`() {
        val outcome = removal.remove(adminId, newGroup(), UUID.randomUUID().toString())

        assertTrue(outcome is AccountRemoval.Outcome.Refused, outcome.toString())
    }

    @Test
    fun `an account still used by another group is not half-erased`() {
        val fixture = seedAccountGroup()
        // A second group whose member points at the same account: a shared
        // membership the week-4 eraser cannot leave. The FK on members.account_id
        // has no cascade, so deleting the account must fail.
        val otherGroup = newGroup()
        db.tenant(otherGroup) { connection ->
            connection.prepareStatement("insert into groups(id, name, kind, type) values (?::uuid, 'Other', 'shared', 'family')").use {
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
        val refused = outcome as AccountRemoval.Outcome.Refused
        assertEquals("E_CONFLICT", refused.code)
        assertTrue(refused.message.contains("week 5"), refused.message)
        assertTrue(refused.message.contains("shared group"), refused.message)
        assertTrue(groupExists(fixture.groupId), "the group must survive a failed erase")
        assertTrue(deviceExists(fixture.groupId, fixture.deviceId))
        assertTrue(accountExists(fixture.accountId))
        assertTrue(events.none { it.first == "admin.account.remove" })
    }

    @Test
    fun `removal tells the device's live socket to close`() {
        val fixture = seedAccountGroup()
        val session = DeviceRegistry.Session(
            DeviceIdentity(fixture.deviceId, fixture.groupId, fixture.memberId),
            Channel(Channel.UNLIMITED),
        )
        registry.join(session)
        assertTrue(registry.online(fixture.deviceId))

        removal.remove(adminId, fixture.groupId, fixture.memberId)

        assertTrue(session.closed.isCompleted, "the live socket must be told to close")
    }
}
