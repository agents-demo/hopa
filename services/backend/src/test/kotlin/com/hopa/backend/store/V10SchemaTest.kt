package com.hopa.backend.store

import com.hopa.backend.harness.PostgresHarness
import java.sql.Connection
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Schema v10: the sync op log. Every table is household scoped with RLS enabled
 * and forced, the ids are text because they are client ids (`c-…`, `m-…`), and a
 * turn is stored once per thread by a partial unique index.
 */
class V10SchemaTest {
    private val tables = listOf("sync_heads", "sync_ops")

    @Test
    fun `v10 creates the sync tables and re-applies cleanly`() {
        val owner = PostgresHarness.ownerDatabase()

        assertEquals(0, owner.migrate())
        assertEquals(0, owner.migrate())

        val present = PostgresHarness.adminDatabase().dataSource.connection.use { connection ->
            connection.strings(
                "select table_name from information_schema.tables " +
                    "where table_schema = 'public' and table_name in ('sync_heads', 'sync_ops') " +
                    "order by table_name",
            )
        }

        assertEquals(tables, present)
    }

    @Test
    fun `every sync table has row level security enabled and forced`() {
        val flags = PostgresHarness.adminDatabase().dataSource.connection.use { connection ->
            connection.strings(
                "select relname || ':' || relrowsecurity || ':' || relforcerowsecurity " +
                    "from pg_class where relname in ('sync_heads', 'sync_ops') order by relname",
            )
        }
        val policies = PostgresHarness.adminDatabase().dataSource.connection.use { connection ->
            connection.strings(
                "select tablename || ':' || policyname from pg_policies " +
                    "where tablename in ('sync_heads', 'sync_ops') order by tablename",
            )
        }

        assertEquals(tables.map { "$it:true:true" }, flags)
        assertEquals(listOf("sync_heads:sync_heads_own", "sync_ops:sync_ops_own"), policies)
    }

    @Test
    fun `the op log keeps ids as text and bodies as bytea`() {
        val columns = PostgresHarness.adminDatabase().dataSource.connection.use { connection ->
            connection.strings(
                "select column_name || ':' || data_type || ':' || is_nullable " +
                    "from information_schema.columns where table_schema = 'public' and table_name = 'sync_ops' " +
                    "order by ordinal_position",
            )
        }
        val heads = PostgresHarness.adminDatabase().dataSource.connection.use { connection ->
            connection.strings(
                "select column_name || ':' || data_type || ':' || is_nullable " +
                    "from information_schema.columns where table_schema = 'public' and table_name = 'sync_heads' " +
                    "order by ordinal_position",
            )
        }

        assertEquals(
            listOf(
                "household_id:uuid:NO",
                "seq:bigint:NO",
                "op_id:text:NO",
                "kind:text:NO",
                "thread_id:text:NO",
                "turn_id:text:YES",
                "from_device:uuid:NO",
                "member_id:uuid:NO",
                "body:bytea:NO",
                "body_hash:bytea:NO",
                "size:integer:NO",
                "client_at:bigint:NO",
                "created_at:timestamp with time zone:NO",
            ),
            columns,
        )
        assertEquals(listOf("household_id:uuid:NO", "last_seq:bigint:NO"), heads)
    }

    @Test
    fun `the pull index and the partial turn index are present`() {
        val indexes = PostgresHarness.adminDatabase().dataSource.connection.use { connection ->
            connection.strings(
                "select indexname || ' ' || indexdef from pg_indexes " +
                    "where tablename = 'sync_ops' order by indexname",
            )
        }

        val turn = indexes.single { it.startsWith("sync_ops_turn_idx ") }
        val pull = indexes.single { it.startsWith("sync_ops_pull_idx ") }
        assertTrue(turn.contains("UNIQUE"), turn)
        assertTrue(turn.contains("(household_id, member_id, thread_id, turn_id)"), turn)
        assertTrue(turn.contains("WHERE ((kind = 'turn.append'::text) AND (turn_id IS NOT NULL))"), turn)
        assertTrue(pull.contains("(household_id, member_id, seq)"), pull)
        assertTrue(indexes.any { it.contains("(household_id, op_id)") && it.contains("UNIQUE") })
    }

    private fun Connection.strings(sql: String): List<String> =
        createStatement().use { statement ->
            statement.executeQuery(sql).use { rows ->
                buildList { while (rows.next()) add(rows.getString(1)) }
            }
        }
}
