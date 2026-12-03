package com.hopa.backend.store

import com.hopa.backend.harness.PostgresHarness
import com.hopa.backend.harness.newDevice
import com.hopa.backend.harness.newGroup
import com.hopa.backend.harness.seedGroup
import java.sql.Connection
import java.sql.SQLException
import java.util.UUID
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

/**
 * Schema v6: the board tables (ADR-0033). Every new table is group
 * scoped with RLS enabled and forced, so a connection with no tenant setting
 * sees nothing, as on every V1 table.
 */
class V6SchemaTest {
    private val db = PostgresHarness.appDatabase()

    private val boardTables = listOf("board_cursors", "board_heads", "board_ops", "scope_key_wraps")

    @Test
    fun `v6 creates the board tables and re-applies cleanly`() {
        val owner = PostgresHarness.ownerDatabase()

        assertEquals(0, owner.migrate())
        assertEquals(0, owner.migrate())

        val present = PostgresHarness.adminDatabase().dataSource.connection.use { connection ->
            connection.strings(
                "select table_name from information_schema.tables " +
                    "where table_schema = 'public' and table_name in " +
                    "('board_heads', 'board_ops', 'board_cursors', 'scope_key_wraps') " +
                    "order by table_name",
            )
        }

        assertEquals(boardTables, present)
    }

    @Test
    fun `every board table has row level security enabled and forced`() {
        val flags = PostgresHarness.adminDatabase().dataSource.connection.use { connection ->
            connection.strings(
                "select relname || ':' || relrowsecurity || ':' || relforcerowsecurity " +
                    "from pg_class where relname in " +
                    "('board_heads', 'board_ops', 'board_cursors', 'scope_key_wraps') " +
                    "order by relname",
            )
        }

        assertEquals(boardTables.map { "$it:true:true" }, flags)
    }

    @Test
    fun `board rows are invisible without a tenant`() {
        val home = newGroup()
        val other = newGroup()
        val device = newDevice()
        val member = UUID.randomUUID().toString()
        seedGroup(db, home, device, member)
        seedGroup(db, other, newDevice(), UUID.randomUUID().toString())
        db.tenant(home) { connection -> seedBoardRows(connection, home, device, member) }

        val withoutTenant = db.dataSource.connection.use { connection ->
            boardTables.map { connection.count("select count(*) from $it") }
        }
        val ownTenant = db.tenant(home) { connection ->
            boardTables.map { connection.count("select count(*) from $it") }
        }
        val otherTenant = db.tenant(other) { connection ->
            boardTables.map { connection.count("select count(*) from $it") }
        }

        assertEquals(listOf(0, 0, 0, 0), withoutTenant)
        assertEquals(listOf(1, 1, 1, 1), ownTenant)
        assertEquals(listOf(0, 0, 0, 0), otherTenant)
    }

    @Test
    fun `the owner role is forced through the board policies`() {
        val owner = PostgresHarness.ownerDatabase()
        val group = newGroup()
        val device = newDevice()
        val member = UUID.randomUUID().toString()
        seedGroup(owner, group, device, member)
        owner.tenant(group) { connection -> seedBoardRows(connection, group, device, member) }

        val visible = owner.dataSource.connection.use { connection ->
            boardTables.map { connection.count("select count(*) from $it") }
        }

        assertEquals(listOf(0, 0, 0, 0), visible)
    }

    @Test
    fun `scope is limited to shared and private`() {
        val group = newGroup()
        val device = newDevice()
        val member = UUID.randomUUID().toString()
        seedGroup(db, group, device, member)

        assertThrows<SQLException> {
            db.tenant(group) { connection ->
                insertOp(connection, group, 1, "friends", device, member)
            }
        }
        // V12.2 adds `shared` (the family group key); a third name is still refused.
        db.tenant(group) { connection -> insertWrap(connection, group, "shared", device) }
        assertThrows<SQLException> {
            db.tenant(group) { connection ->
                insertWrap(connection, group, "friends", device)
            }
        }
    }

    @Test
    fun `an op id is unique per group and a seq is unique per group`() {
        val group = newGroup()
        val device = newDevice()
        val member = UUID.randomUUID().toString()
        seedGroup(db, group, device, member)
        val opId = UUID.randomUUID().toString()
        db.tenant(group) { connection ->
            insertOp(connection, group, 1, "shared", device, member, opId)
        }

        assertThrows<SQLException> {
            db.tenant(group) { connection ->
                insertOp(connection, group, 2, "shared", device, member, opId)
            }
        }
        assertThrows<SQLException> {
            db.tenant(group) { connection ->
                insertOp(connection, group, 1, "shared", device, member)
            }
        }
    }

    @Test
    fun `a device delete would cascade its cursors and wraps but never its ops`() {
        val definitions = PostgresHarness.adminDatabase().dataSource.connection.use { connection ->
            connection.strings(
                "select conname || ' ' || pg_get_constraintdef(oid) from pg_constraint " +
                    "where conname in ('board_cursors_device_id_fkey', " +
                    "'scope_key_wraps_device_id_fkey', 'scope_key_wraps_wrapper_device_id_fkey', " +
                    "'board_ops_from_device_fkey') order by conname",
            )
        }

        assertEquals(4, definitions.size, definitions.toString())
        assertTrue(definitions[0].startsWith("board_cursors") && definitions[0].contains("ON DELETE CASCADE"))
        assertTrue(definitions[1].startsWith("board_ops") && !definitions[1].contains("ON DELETE"))
        assertTrue(definitions[2].contains("device_id_fkey") && definitions[2].contains("ON DELETE CASCADE"))
        assertTrue(definitions[3].contains("wrapper") && definitions[3].contains("ON DELETE SET NULL"))
    }

    private fun seedBoardRows(connection: Connection, group: String, device: String, member: String) {
        connection.prepareStatement(
            "insert into board_heads(group_id, last_seq) values (?::uuid, 1)",
        ).use {
            it.setString(1, group)
            it.executeUpdate()
        }
        insertOp(connection, group, 1, "shared", device, member)
        connection.prepareStatement(
            "insert into board_cursors(group_id, device_id, scope, last_seq) " +
                "values (?::uuid, ?::uuid, 'shared', 1)",
        ).use {
            it.setString(1, group)
            it.setString(2, device)
            it.executeUpdate()
        }
        insertWrap(connection, group, "private", device)
    }

    private fun insertOp(
        connection: Connection,
        group: String,
        seq: Long,
        scope: String,
        device: String,
        member: String,
        opId: String = UUID.randomUUID().toString(),
    ) {
        connection.prepareStatement(
            """
            insert into board_ops(group_id, seq, scope, op_id, from_device, member_id,
                                  key_epoch, body, body_hash, size)
            values (?::uuid, ?, ?, ?::uuid, ?::uuid, ?::uuid, 0, ?, ?, 4)
            """.trimIndent(),
        ).use {
            it.setString(1, group)
            it.setLong(2, seq)
            it.setString(3, scope)
            it.setString(4, opId)
            it.setString(5, device)
            it.setString(6, member)
            it.setBytes(7, ByteArray(4) { 1 })
            it.setBytes(8, ByteArray(32) { 2 })
            it.executeUpdate()
        }
    }

    private fun insertWrap(connection: Connection, group: String, scope: String, device: String) {
        connection.prepareStatement(
            "insert into scope_key_wraps(group_id, scope, key_epoch, device_id, wrapped_key, " +
                "wrapper_device_id) values (?::uuid, ?, 0, ?::uuid, ?, ?::uuid)",
        ).use {
            it.setString(1, group)
            it.setString(2, scope)
            it.setString(3, device)
            it.setBytes(4, ByteArray(60) { 5 })
            it.setString(5, device)
            it.executeUpdate()
        }
    }

    private fun Connection.count(sql: String): Int =
        createStatement().use { statement ->
            statement.executeQuery(sql).use { rows ->
                rows.next()
                rows.getInt(1)
            }
        }

    private fun Connection.strings(sql: String): List<String> =
        createStatement().use { statement ->
            statement.executeQuery(sql).use { rows ->
                buildList { while (rows.next()) add(rows.getString(1)) }
            }
        }
}
