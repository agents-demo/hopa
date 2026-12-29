package com.hopa.backend.store

import com.hopa.backend.harness.PostgresHarness
import com.hopa.backend.harness.newDevice
import com.hopa.backend.harness.newGroup
import com.hopa.backend.harness.seedGroup
import java.sql.Connection
import java.sql.SQLException
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger
import org.flywaydb.core.Flyway
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

/**
 * Schema v13: the DigitalMate identity tables, the widened device platform
 * checks, and the deferred guard that keeps phone and password required for a
 * standalone account while letting an identity-provisioned account skip both.
 */
class V13SchemaTest {
    private val db = PostgresHarness.appDatabase()

    @Test
    fun `flyway migrates v12_6 to v13 and preserves data`() {
        val name = PostgresHarness.scratchDatabase()
        val group = UUID.randomUUID().toString()
        val member = UUID.randomUUID().toString()
        val device = UUID.randomUUID().toString()
        val account = UUID.randomUUID().toString()
        val pending = UUID.randomUUID().toString()
        val codeHash = ByteArray(32) { 11 }

        PostgresHarness.scratchConnect(name, "hopa_owner").use { owner ->
            migrate(owner, "12.6")

            // The platform checks keep their default generated names; V13 drops
            // and re-adds them by name, so confirm the names it must use.
            assertEquals("devices_platform_check", platformCheck(owner, "devices"))
            assertEquals("pending_pairings_platform_check", platformCheck(owner, "pending_pairings"))

            owner.read { connection -> insertAccount(connection, account, "+972500000000", "hash") }
            owner.tenant(group) { connection ->
                connection.createStatement().use { statement ->
                    statement.execute("insert into groups(id, name, kind, type) values ('$group', 'Home', 'shared', 'family')")
                    statement.execute(
                        "insert into members(id, group_id, role, display_name) " +
                            "values ('$member', '$group', 'owner', 'Ana')",
                    )
                    statement.execute(
                        "insert into devices(id, group_id, member_id, platform, name) " +
                            "values ('$device', '$group', '$member', 'android', 'Pixel')",
                    )
                }
            }
            owner.token(hex(codeHash)) { connection -> insertPendingPairing(connection, pending, codeHash, "windows") }

            migrate(owner, null)
        }

        PostgresHarness.scratchConnect(name, "postgres").use { admin ->
            admin.dataSource.connection.use { connection ->
                assertEquals(
                    1,
                    connection.singleInt("select count(*) from flyway_schema_history where version = '13' and success"),
                )

                // Existing rows survive the upgrade.
                assertEquals(1, connection.singleInt("select count(*) from accounts where id = '$account'"))
                assertEquals(1, connection.singleInt("select count(*) from devices where id = '$device'"))
                assertEquals(1, connection.singleInt("select count(*) from pending_pairings where id = '$pending'"))

                // The new tables and their shapes.
                val tables = connection.strings(
                    "select table_name from information_schema.tables " +
                        "where table_schema = 'public' and table_name in ('account_identities', 'assertion_uses') " +
                        "order by table_name",
                )
                assertEquals(listOf("account_identities", "assertion_uses"), tables)

                val identityColumns = connection.strings(
                    "select column_name || ':' || data_type || ':' || is_nullable " +
                        "from information_schema.columns where table_name = 'account_identities' order by ordinal_position",
                )
                assertEquals(
                    listOf(
                        "account_id:uuid:NO",
                        "issuer:text:NO",
                        "subject:text:NO",
                        "created_at:timestamp with time zone:NO",
                    ),
                    identityColumns,
                )

                val identityPk = connection.strings(
                    "select pg_get_constraintdef(oid) from pg_constraint " +
                        "where conrelid = 'account_identities'::regclass and contype = 'p'",
                ).single()
                assertEquals("PRIMARY KEY (issuer, subject)", identityPk)

                val assertionColumns = connection.strings(
                    "select column_name || ':' || data_type || ':' || is_nullable " +
                        "from information_schema.columns where table_name = 'assertion_uses' order by ordinal_position",
                )
                assertEquals(
                    listOf("jti:text:NO", "expires_at:timestamp with time zone:NO"),
                    assertionColumns,
                )

                // accounts.phone and password_hash become nullable.
                val accountNullables = connection.strings(
                    "select column_name || ':' || is_nullable from information_schema.columns " +
                        "where table_name = 'accounts' and column_name in ('phone', 'password_hash') order by column_name",
                )
                assertEquals(listOf("password_hash:YES", "phone:YES"), accountNullables)

                // The widened platform checks.
                val deviceCheck = checkDef(connection, "devices", "devices_platform_check")
                assertTrue(deviceCheck.contains("digitalmate-server"), deviceCheck)
                assertFalse(deviceCheck.contains("harmony"), deviceCheck)

                val pendingCheck = checkDef(connection, "pending_pairings", "pending_pairings_platform_check")
                assertTrue(pendingCheck.contains("digitalmate-server"), pendingCheck)
                assertFalse(pendingCheck.contains("harmony"), pendingCheck)
            }
        }
    }

    @Test
    fun `a standalone account still needs phone and password`() {
        val db = PostgresHarness.appDatabase()

        // Both present and no identity: accepted.
        val okId = UUID.randomUUID().toString()
        db.read { connection -> insertAccount(connection, okId, uniquePhone(), "hash") }
        assertEquals(1, db.read { it.singleInt("select count(*) from accounts where id = '$okId'") })

        // Null phone, no identity: rejected at commit by the deferred guard.
        val nullPhone = assertThrows<SQLException> {
            db.read { connection -> insertAccount(connection, UUID.randomUUID().toString(), null, "hash") }
        }
        assertEquals("23514", nullPhone.sqlState)

        // Null password, no identity: rejected.
        val nullPassword = assertThrows<SQLException> {
            db.read { connection -> insertAccount(connection, UUID.randomUUID().toString(), uniquePhone(), null) }
        }
        assertEquals("23514", nullPassword.sqlState)

        // Both null, no identity: rejected.
        val bothNull = assertThrows<SQLException> {
            db.read { connection -> insertAccount(connection, UUID.randomUUID().toString(), null, null) }
        }
        assertEquals("23514", bothNull.sqlState)

        // Updating a standalone account to a null phone is rejected too.
        val updateId = UUID.randomUUID().toString()
        db.read { connection -> insertAccount(connection, updateId, uniquePhone(), "hash") }
        val nullUpdate = assertThrows<SQLException> {
            db.read { connection -> updatePhone(connection, updateId, null) }
        }
        assertEquals("23514", nullUpdate.sqlState)

        // Updating a standalone account to a null password is rejected too.
        val updatePasswordId = UUID.randomUUID().toString()
        db.read { connection -> insertAccount(connection, updatePasswordId, uniquePhone(), "hash") }
        val nullPasswordUpdate = assertThrows<SQLException> {
            db.read { connection -> updatePassword(connection, updatePasswordId, null) }
        }
        assertEquals("23514", nullPasswordUpdate.sqlState)
    }

    @Test
    fun `an account with an identity in the same transaction may skip phone and password`() {
        val db = PostgresHarness.appDatabase()
        val accountId = UUID.randomUUID().toString()

        db.read { connection ->
            insertAccount(connection, accountId, null, null)
            insertIdentity(connection, accountId, "issuer", UUID.randomUUID().toString())
        }

        assertEquals(1, db.read { it.singleInt("select count(*) from accounts where id = '$accountId'") })
        assertEquals(1, db.read { it.singleInt("select count(*) from account_identities where account_id = '$accountId'") })
    }

    @Test
    fun `a device accepts digitalmate-server and rejects unknown platforms`() {
        val db = PostgresHarness.appDatabase()
        val group = newGroup()
        val member = UUID.randomUUID().toString()
        seedGroup(db, group, newDevice(), member)

        db.tenant(group) { connection -> insertDevice(connection, newDevice(), group, member, "windows") }
        db.tenant(group) { connection -> insertDevice(connection, newDevice(), group, member, "digitalmate-server") }

        assertThrows<SQLException> {
            db.tenant(group) { connection -> insertDevice(connection, newDevice(), group, member, "harmony") }
        }
        assertThrows<SQLException> {
            db.tenant(group) { connection -> insertDevice(connection, newDevice(), group, member, "unknown") }
        }
    }

    @Test
    fun `a pending pairing accepts digitalmate-server and rejects unknown platforms`() {
        val db = PostgresHarness.appDatabase()

        db.token(hex(ByteArray(32) { 31 })) { connection ->
            insertPendingPairing(connection, UUID.randomUUID().toString(), ByteArray(32) { 31 }, "digitalmate-server")
        }
        db.token(hex(ByteArray(32) { 32 })) { connection ->
            insertPendingPairing(connection, UUID.randomUUID().toString(), ByteArray(32) { 32 }, "windows")
        }

        assertThrows<SQLException> {
            db.token(hex(ByteArray(32) { 33 })) { connection ->
                insertPendingPairing(connection, UUID.randomUUID().toString(), ByteArray(32) { 33 }, "harmony")
            }
        }
        assertThrows<SQLException> {
            db.token(hex(ByteArray(32) { 34 })) { connection ->
                insertPendingPairing(connection, UUID.randomUUID().toString(), ByteArray(32) { 34 }, "unknown")
            }
        }
    }

    @Test
    fun `a standalone account may null and restore its credentials in one transaction`() {
        val db = PostgresHarness.appDatabase()
        val id = UUID.randomUUID().toString()
        val phone = uniquePhone()

        db.read { connection ->
            insertAccount(connection, id, phone, "hash")
            updatePhone(connection, id, null)
            updatePhone(connection, id, phone)
        }

        assertEquals(1, db.read { it.singleInt("select count(*) from accounts where id = '$id' and phone = '$phone'") })
    }

    @Test
    fun `an account inserted without credentials and deleted in one transaction commits`() {
        val db = PostgresHarness.appDatabase()
        val id = UUID.randomUUID().toString()

        db.read { connection ->
            insertAccount(connection, id, null, null)
            deleteAccount(connection, id)
        }

        assertEquals(0, db.read { it.singleInt("select count(*) from accounts where id = '$id'") })
    }

    @Test
    fun `an identity account may null its credentials via update`() {
        val db = PostgresHarness.appDatabase()
        val id = UUID.randomUUID().toString()

        db.read { connection ->
            insertAccount(connection, id, uniquePhone(), "hash")
            insertIdentity(connection, id, "issuer", UUID.randomUUID().toString())
        }
        db.read { connection -> updateCredentials(connection, id, null, null) }

        assertEquals(
            1,
            db.read {
                it.singleInt("select count(*) from accounts where id = '$id' and phone is null and password_hash is null")
            },
        )
    }

    @Test
    fun `deleting the last identity of a credential-less account is refused`() {
        val db = PostgresHarness.appDatabase()
        val id = UUID.randomUUID().toString()

        db.read { connection ->
            insertAccount(connection, id, null, null)
            insertIdentity(connection, id, "issuer", UUID.randomUUID().toString())
        }

        val ex = assertThrows<SQLException> { db.read { connection -> deleteIdentity(connection, id) } }
        assertEquals("23514", ex.sqlState)
    }

    @Test
    fun `the guard triggers are deferrable and initially deferred`() {
        val db = PostgresHarness.appDatabase()

        val flags = db.read { connection ->
            connection.strings(
                "select tgname || ':' || tgdeferrable || ':' || tginitdeferred from pg_trigger " +
                    "where tgname in ('account_phone_password_guard', 'account_identity_delete_guard') " +
                    "and not tgisinternal order by tgname",
            )
        }

        assertEquals(
            listOf(
                "account_identity_delete_guard:true:true",
                "account_phone_password_guard:true:true",
            ),
            flags,
        )
    }

    private fun insertAccount(connection: Connection, id: String, phone: String?, passwordHash: String?) {
        connection.prepareStatement("insert into accounts(id, phone, password_hash) values (?::uuid, ?, ?)").use {
            it.setString(1, id)
            it.setString(2, phone)
            it.setString(3, passwordHash)
            it.executeUpdate()
        }
    }

    private fun insertIdentity(connection: Connection, accountId: String, issuer: String, subject: String) {
        connection.prepareStatement(
            "insert into account_identities(account_id, issuer, subject) values (?::uuid, ?, ?)",
        ).use {
            it.setString(1, accountId)
            it.setString(2, issuer)
            it.setString(3, subject)
            it.executeUpdate()
        }
    }

    private fun updatePhone(connection: Connection, id: String, phone: String?) {
        connection.prepareStatement("update accounts set phone = ? where id = ?::uuid").use {
            it.setString(1, phone)
            it.setString(2, id)
            it.executeUpdate()
        }
    }

    private fun updatePassword(connection: Connection, id: String, passwordHash: String?) {
        connection.prepareStatement("update accounts set password_hash = ? where id = ?::uuid").use {
            it.setString(1, passwordHash)
            it.setString(2, id)
            it.executeUpdate()
        }
    }

    private fun updateCredentials(connection: Connection, id: String, phone: String?, passwordHash: String?) {
        connection.prepareStatement("update accounts set phone = ?, password_hash = ? where id = ?::uuid").use {
            it.setString(1, phone)
            it.setString(2, passwordHash)
            it.setString(3, id)
            it.executeUpdate()
        }
    }

    private fun deleteAccount(connection: Connection, id: String) {
        connection.prepareStatement("delete from accounts where id = ?::uuid").use {
            it.setString(1, id)
            it.executeUpdate()
        }
    }

    private fun deleteIdentity(connection: Connection, accountId: String) {
        connection.prepareStatement("delete from account_identities where account_id = ?::uuid").use {
            it.setString(1, accountId)
            it.executeUpdate()
        }
    }

    private fun insertDevice(connection: Connection, id: String, group: String, member: String, platform: String) {
        connection.prepareStatement(
            "insert into devices(id, group_id, member_id, platform, name) " +
                "values (?::uuid, ?::uuid, ?::uuid, ?, 'Pixel')",
        ).use {
            it.setString(1, id)
            it.setString(2, group)
            it.setString(3, member)
            it.setString(4, platform)
            it.executeUpdate()
        }
    }

    private fun insertPendingPairing(connection: Connection, id: String, codeHash: ByteArray, platform: String) {
        connection.prepareStatement(
            "insert into pending_pairings(id, code_hash, platform, name, public_key, alg, expires_at) " +
                "values (?::uuid, ?, ?, 'PC', ?, 'x25519', now() + interval '1 day')",
        ).use {
            it.setString(1, id)
            it.setBytes(2, codeHash)
            it.setString(3, platform)
            it.setBytes(4, ByteArray(32) { 5 })
            it.executeUpdate()
        }
    }

    private fun platformCheck(db: Database, table: String): String =
        db.dataSource.connection.use { connection ->
            connection.createStatement().use { statement ->
                statement.executeQuery(
                    "select conname from pg_constraint where conrelid = '$table'::regclass and contype = 'c' " +
                        "and pg_get_constraintdef(oid) like '%platform%'",
                ).use { rows -> rows.next(); rows.getString(1) }
            }
        }

    private fun checkDef(connection: Connection, table: String, name: String): String =
        connection.createStatement().use { statement ->
            statement.executeQuery(
                "select pg_get_constraintdef(oid) from pg_constraint " +
                    "where conrelid = '$table'::regclass and conname = '$name'",
            ).use { rows -> rows.next(); rows.getString(1) }
        }

    private fun Connection.strings(sql: String): List<String> =
        createStatement().use { statement ->
            statement.executeQuery(sql).use { rows ->
                buildList { while (rows.next()) add(rows.getString(1)) }
            }
        }

    private fun Connection.singleInt(sql: String): Int =
        createStatement().use { statement ->
            statement.executeQuery(sql).use { rows -> rows.next(); rows.getInt(1) }
        }

    private fun migrate(database: Database, target: String?) {
        Flyway.configure()
            .dataSource(database.dataSource)
            .locations("classpath:db/migration")
            .apply { if (target != null) target(target) }
            .load()
            .migrate()
    }

    private fun hex(bytes: ByteArray): String = bytes.joinToString("") { "%02x".format(it) }

    companion object {
        private val PHONE_COUNTER = AtomicInteger(0)

        private fun uniquePhone(): String {
            val n = PHONE_COUNTER.incrementAndGet()
            return "+972" + n.toString().padStart(9, '0')
        }
    }
}
