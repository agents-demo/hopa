package com.hopa.backend.members

import com.hopa.backend.auth.DeviceIdentity
import com.hopa.backend.harness.PostgresHarness
import com.hopa.backend.harness.newGroup
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * The membership read and the group gate (week 4, R16/R17).
 *
 * Membership is read through `hopa.account_id`, before any tenant is named:
 * a live member row is the only thing that opens a group, and the device's own
 * group stays open even when its member has no account.
 */
class GroupMembershipTest {
    private val db = PostgresHarness.appDatabase()
    private val membership = PgGroupMembership(db)

    private data class Seeded(
        val groupId: String,
        val memberId: String,
        val accountId: String?,
    )

    private fun account(): String {
        val id = UUID.randomUUID().toString()
        db.read { connection ->
            connection.prepareStatement(
                "insert into accounts(id, phone, password_hash) values (?::uuid, ?, 'hash')",
            ).use {
                it.setString(1, id)
                it.setString(2, "+9725" + phoneCounter.incrementAndGet())
                it.executeUpdate()
            }
        }
        return id
    }

    private fun seed(
        accountId: String?,
        removed: Boolean = false,
        permissions: Set<String> = emptySet(),
    ): Seeded {
        val groupId = newGroup()
        val memberId = UUID.randomUUID().toString()
        db.tenant(groupId) { connection ->
            connection.prepareStatement(
                "insert into groups(id, name, kind, type) values (?::uuid, 'Test', 'shared', 'family')",
            ).use {
                it.setString(1, groupId)
                it.executeUpdate()
            }
            connection.prepareStatement(
                "insert into members(id, group_id, role, display_name, account_id, removed_at) " +
                    "values (?::uuid, ?::uuid, 'owner', 'Test', ?::uuid, " +
                    (if (removed) "now()" else "null") + ")",
            ).use {
                it.setString(1, memberId)
                it.setString(2, groupId)
                it.setString(3, accountId)
                it.executeUpdate()
            }
            connection.prepareStatement(
                "insert into member_permissions(group_id, member_id, permission) values (?::uuid, ?::uuid, ?)",
            ).use {
                for (permission in permissions.sorted()) {
                    it.setString(1, groupId)
                    it.setString(2, memberId)
                    it.setString(3, permission)
                    it.executeUpdate()
                }
            }
        }
        return Seeded(groupId, memberId, accountId)
    }

    @Test
    fun `a live member is found by account and group`() {
        val accountId = account()
        val group = seed(accountId)

        val row = membership.memberOf(accountId, group.groupId)

        assertNotNull(row)
        assertEquals(group.memberId, row!!.id)
        assertEquals(group.groupId, row.groupId)
        assertEquals(accountId, row.accountId)
    }

    @Test
    fun `the account transaction sees only its own member rows`() {
        val mine = account()
        val other = account()
        val myGroup = seed(mine)
        seed(other)

        val rows = db.account(mine) { connection ->
            connection.prepareStatement("select group_id, account_id from members").use {
                it.executeQuery().use { result ->
                    buildList {
                        while (result.next()) {
                            add(result.getString(1) to result.getString(2))
                        }
                    }
                }
            }
        }

        assertEquals(listOf(myGroup.groupId to mine), rows)
    }

    @Test
    fun `an account that is not a member reads nothing`() {
        val member = account()
        val stranger = account()
        val group = seed(member)

        assertNull(membership.memberOf(stranger, group.groupId))
    }

    @Test
    fun `a removed member is not a member`() {
        val accountId = account()
        val group = seed(accountId, removed = true)

        assertNull(membership.memberOf(accountId, group.groupId))
    }

    @Test
    fun `an unknown group reads nothing`() {
        val accountId = account()
        seed(accountId)

        assertNull(membership.memberOf(accountId, newGroup()))
    }

    @Test
    fun `one account in two groups has a separate member row in each`() {
        val accountId = account()
        val first = seed(accountId)
        val second = seed(accountId)

        val rows = listOf(first, second).map { membership.memberOf(accountId, it.groupId) }

        assertTrue(rows.all { it != null })
        assertEquals(first.memberId, rows[0]!!.id)
        assertEquals(second.memberId, rows[1]!!.id)
        assertNotEquals(rows[0]!!.id, rows[1]!!.id, "each group has its own member")
    }

    @Test
    fun `the device's own group opens without an account, a foreign one does not`() {
        val groupId = newGroup()
        val caller = DeviceIdentity("device", groupId, "member", accountId = null)
        val access = GroupAccess(membership)

        val own = access.resolve(caller, null)
        val namedOwn = access.resolve(caller, groupId)
        val foreign = access.resolve(caller, newGroup())

        assertTrue(own is GroupResolution.Allowed)
        assertTrue(namedOwn is GroupResolution.Allowed)
        assertTrue(foreign is GroupResolution.Refused)
        assertEquals("E_TENANT", (foreign as GroupResolution.Refused).error.code)
    }

    @Test
    fun `an account member may enter a second group with that group's member row`() {
        val accountId = account()
        val home = seed(accountId)
        val second = seed(accountId)
        val caller = DeviceIdentity("device", home.groupId, home.memberId, accountId)
        val access = GroupAccess(membership)

        val resolution = access.resolve(caller, second.groupId)

        assertTrue(resolution is GroupResolution.Allowed)
        val grant = (resolution as GroupResolution.Allowed).grant
        assertEquals(second.groupId, grant.groupId)
        assertEquals(second.memberId, grant.memberId)
    }

    @Test
    fun `an unknown group and a foreign group refuse identically`() {
        val accountId = account()
        val home = seed(accountId)
        val other = seed(account())
        val caller = DeviceIdentity("device", home.groupId, home.memberId, accountId)
        val access = GroupAccess(membership)

        val unknown = access.resolve(caller, newGroup()) as GroupResolution.Refused
        val foreign = access.resolve(caller, other.groupId) as GroupResolution.Refused

        assertEquals("E_TENANT", unknown.error.code)
        assertEquals(unknown.error, foreign.error)
    }

    private companion object {
        val phoneCounter = AtomicInteger(10_000_000)
    }
}
