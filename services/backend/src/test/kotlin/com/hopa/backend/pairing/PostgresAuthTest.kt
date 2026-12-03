package com.hopa.backend.pairing

import com.hopa.backend.harness.PostgresHarness
import com.hopa.backend.harness.newDevice
import com.hopa.backend.harness.newGroup
import com.hopa.backend.harness.seedGroup
import com.hopa.backend.store.PgDevices
import java.sql.Timestamp
import java.time.Instant
import java.util.UUID
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class PostgresAuthTest {
    private val db = PostgresHarness.appDatabase()

    private fun seedToken(group: String, device: String, member: String, token: String, expiresAt: Long) {
        seedGroup(db, group, device, member)
        db.tenant(group) { connection ->
            connection.prepareStatement(
                "insert into access_tokens(id, device_id, group_id, token_hash, expires_at) " +
                    "values (gen_random_uuid(), ?::uuid, ?::uuid, ?, ?)",
            ).use {
                it.setString(1, device)
                it.setString(2, group)
                it.setBytes(3, Tokens.hash(token))
                it.setTimestamp(4, Timestamp.from(Instant.ofEpochMilli(expiresAt)))
                it.executeUpdate()
            }
        }
    }

    @Test
    fun `a live access token resolves to its device and group`() {
        val group = newGroup()
        val device = newDevice()
        val token = Tokens.mint()
        seedToken(group, device, UUID.randomUUID().toString(), token, System.currentTimeMillis() + 60_000)

        val identity = PgAuth(db).deviceFor(token)

        assertEquals(device, identity!!.deviceId)
        assertEquals(group, identity.groupId)
    }

    @Test
    fun `an expired token resolves to nothing`() {
        val group = newGroup()
        val token = Tokens.mint()
        seedToken(group, newDevice(), UUID.randomUUID().toString(), token, System.currentTimeMillis() - 1)

        assertNull(PgAuth(db).deviceFor(token))
    }

    @Test
    fun `a revoked or unknown token resolves to nothing`() {
        val group = newGroup()
        val device = newDevice()
        val token = Tokens.mint()
        seedToken(group, device, UUID.randomUUID().toString(), token, System.currentTimeMillis() + 60_000)

        val auth = PgAuth(db)
        assertEquals(device, auth.deviceFor(token)!!.deviceId)
        db.tenant(group) { connection ->
            connection.createStatement().use { it.executeUpdate("delete from access_tokens") }
        }
        auth.revoke(device)

        assertNull(auth.deviceFor(token))
        assertNull(auth.deviceFor("not-a-token"))
    }

    @Test
    fun `the five second cache still resolves after the row disappears, then expires`() {
        val group = newGroup()
        val device = newDevice()
        val token = Tokens.mint()
        seedToken(group, device, UUID.randomUUID().toString(), token, System.currentTimeMillis() + 60_000)
        var now = 1_763_212_800_000L
        val auth = PgAuth(db, clock = { now }, cacheTtlMs = 5_000)

        assertEquals(device, auth.deviceFor(token)!!.deviceId)
        db.tenant(group) { connection ->
            connection.createStatement().use { it.executeUpdate("delete from access_tokens") }
        }
        assertEquals(device, auth.deviceFor(token)!!.deviceId, "still cached")

        now += 5_001
        assertNull(auth.deviceFor(token))
    }

    @Test
    fun `an access token resolves the member's account, and a member without one stays null`() {
        val group = newGroup()
        val device = newDevice()
        val member = UUID.randomUUID().toString()
        val accountId = UUID.randomUUID().toString()
        val token = Tokens.mint()
        seedToken(group, device, member, token, System.currentTimeMillis() + 60_000)
        db.read { connection ->
            connection.prepareStatement(
                "insert into accounts(id, phone, password_hash) values (?::uuid, ?, 'hash')",
            ).use {
                it.setString(1, accountId)
                it.setString(2, "+9725" + accountId.filter(Char::isDigit).padEnd(8, '0').take(8))
                it.executeUpdate()
            }
        }
        db.tenant(group) { connection ->
            connection.prepareStatement("update members set account_id = ?::uuid where id = ?::uuid").use {
                it.setString(1, accountId)
                it.setString(2, member)
                it.executeUpdate()
            }
        }

        val identity = PgAuth(db).deviceFor(token)!!

        assertEquals(accountId, identity.accountId)
        assertEquals(accountId, PgDevices(db).lookup(device, group)!!.accountId)

        val pairlessGroup = newGroup()
        val pairlessDevice = newDevice()
        val pairlessToken = Tokens.mint()
        seedToken(pairlessGroup, pairlessDevice, UUID.randomUUID().toString(), pairlessToken, System.currentTimeMillis() + 60_000)

        assertNull(PgAuth(db).deviceFor(pairlessToken)!!.accountId)
        assertNull(PgDevices(db).lookup(pairlessDevice, pairlessGroup)!!.accountId)
    }

    @Test
    fun `the directory refuses a device from another group`() {
        val home = newGroup()
        val other = newGroup()
        val foreign = newDevice()
        seedGroup(db, home, newDevice(), UUID.randomUUID().toString())
        seedGroup(db, other, foreign, UUID.randomUUID().toString())

        val directory = PgDevices(db)

        assertEquals(foreign, directory.lookup(foreign, other)?.deviceId)
        assertNull(directory.lookup(foreign, home))
    }
}
