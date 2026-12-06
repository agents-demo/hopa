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
 * Schema v11: the file blob table. A blob is tenant scoped with RLS enabled and
 * forced, the ids are server UUIDs, and the row stores no name and no plaintext
 * hash. A stored file is immutable: the policies allow select, insert and delete
 * and there is deliberately no update policy.
 */
class V11SchemaTest {
    private val db = PostgresHarness.appDatabase()

    @Test
    fun `v11 creates the file table and re-applies cleanly`() {
        val owner = PostgresHarness.ownerDatabase()

        assertEquals(0, owner.migrate())
        assertEquals(0, owner.migrate())

        val present = PostgresHarness.adminDatabase().dataSource.connection.use { connection ->
            connection.strings(
                "select table_name from information_schema.tables " +
                    "where table_schema = 'public' and table_name = 'file_blobs'",
            )
        }

        assertEquals(listOf("file_blobs"), present)
    }

    @Test
    fun `file blobs have row level security enabled and forced, and no update policy`() {
        val flags = PostgresHarness.adminDatabase().dataSource.connection.use { connection ->
            connection.strings(
                "select relname || ':' || relrowsecurity || ':' || relforcerowsecurity " +
                    "from pg_class where relname = 'file_blobs'",
            )
        }
        val policies = PostgresHarness.adminDatabase().dataSource.connection.use { connection ->
            connection.strings(
                "select tablename || ':' || policyname || ':' || cmd from pg_policies " +
                    "where tablename = 'file_blobs' order by policyname",
            )
        }

        assertEquals(listOf("file_blobs:true:true"), flags)
        assertEquals(
            listOf(
                "file_blobs:file_blobs_delete:DELETE",
                "file_blobs:file_blobs_insert:INSERT",
                "file_blobs:file_blobs_select:SELECT",
            ),
            policies,
        )
        assertTrue(policies.none { it.endsWith(":UPDATE") || it.endsWith(":ALL") }, policies.joinToString())
    }

    @Test
    fun `the row stores id, tenant, member, size, ciphertext and times, and nothing else`() {
        val columns = PostgresHarness.adminDatabase().dataSource.connection.use { connection ->
            connection.strings(
                "select column_name || ':' || data_type || ':' || is_nullable " +
                    "from information_schema.columns where table_schema = 'public' and table_name = 'file_blobs' " +
                    "order by ordinal_position",
            )
        }

        assertEquals(
            listOf(
                "id:uuid:NO",
                "group_id:uuid:NO",
                "member_id:uuid:NO",
                "size_bytes:integer:NO",
                "ciphertext:bytea:NO",
                "created_at:timestamp with time zone:NO",
                "expires_at:timestamp with time zone:NO",
            ),
            columns,
        )
    }

    @Test
    fun `the size check refuses 0 and 26214401`() {
        val group = newGroup()
        val member = UUID.randomUUID().toString()
        seedGroup(db, group, newDevice(), member)

        assertThrows<SQLException> { insertBlob(group, member, 0) }
        assertThrows<SQLException> { insertBlob(group, member, 26_214_401) }
    }

    @Test
    fun `the sweep and console indexes are present`() {
        val indexes = PostgresHarness.adminDatabase().dataSource.connection.use { connection ->
            connection.strings(
                "select indexname || ' ' || indexdef from pg_indexes " +
                    "where tablename = 'file_blobs' order by indexname",
            )
        }

        val expires = indexes.single { it.startsWith("file_blobs_expires_idx ") }
        val group = indexes.single { it.startsWith("file_blobs_group_created_idx ") }
        assertTrue(expires.contains("(expires_at)"), expires)
        assertTrue(group.contains("(group_id, created_at)"), group)
    }

    private fun insertBlob(group: String, member: String, size: Int) {
        db.tenant(group) { connection ->
            connection.prepareStatement(
                "insert into file_blobs(id, group_id, member_id, size_bytes, ciphertext, expires_at) " +
                    "values (?::uuid, ?::uuid, ?::uuid, ?, ?, now() + interval '1 hour')",
            ).use {
                it.setString(1, UUID.randomUUID().toString())
                it.setString(2, group)
                it.setString(3, member)
                it.setInt(4, size)
                it.setBytes(5, byteArrayOf(1))
                it.executeUpdate()
            }
        }
    }

    private fun Connection.strings(sql: String): List<String> =
        createStatement().use { statement ->
            statement.executeQuery(sql).use { rows ->
                buildList { while (rows.next()) add(rows.getString(1)) }
            }
        }
}
