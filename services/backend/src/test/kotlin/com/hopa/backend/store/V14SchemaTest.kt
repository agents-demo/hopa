package com.hopa.backend.store

import com.hopa.backend.harness.PostgresHarness
import java.sql.Connection
import org.flywaydb.core.Flyway
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** Schema v14: DigitalMate identity follow-up (account erasure grant and access-path indexes). */
class V14SchemaTest {
    @Test
    fun `flyway migrates v13 to v14 with the indexes and delete grant`() {
        val name = PostgresHarness.scratchDatabase()
        PostgresHarness.scratchConnect(name, "hopa_owner").use { owner ->
            migrate(owner, "13")
            owner.dataSource.connection.use { connection ->
                assertEquals(emptyList<String>(), indexNames(connection, "assertion_uses_expires_at_idx"))
                assertEquals(emptyList<String>(), indexNames(connection, "account_identities_account_id_idx"))
                assertFalse(
                    hasPrivilege(connection, "hopa_app", "account_identities", "DELETE"),
                    "V13 must not yet grant DELETE on account_identities",
                )
            }

            migrate(owner, null)
        }

        PostgresHarness.scratchConnect(name, "postgres").use { admin ->
            admin.dataSource.connection.use { connection ->
                assertEquals(
                    1,
                    singleInt(connection, "select count(*) from flyway_schema_history where version = '14' and success"),
                )
                val sweepIndex = indexDef(connection, "assertion_uses_expires_at_idx")
                assertTrue(sweepIndex.contains("assertion_uses"), sweepIndex)
                assertTrue(sweepIndex.contains("(expires_at)"), sweepIndex)
                val accountIndex = indexDef(connection, "account_identities_account_id_idx")
                assertTrue(accountIndex.contains("account_identities"), accountIndex)
                assertTrue(accountIndex.contains("(account_id)"), accountIndex)
                assertTrue(
                    hasPrivilege(connection, "hopa_app", "account_identities", "DELETE"),
                    "V14 must grant DELETE on account_identities to hopa_app when the role exists",
                )
                assertTrue(
                    hasPrivilege(connection, "hopa_app", "account_identities", "INSERT"),
                    "the existing V13 INSERT grant must remain",
                )
            }
        }
    }

    private fun indexNames(connection: Connection, name: String): List<String> =
        connection.prepareStatement("select indexname from pg_indexes where schemaname = 'public' and indexname = ?").use {
            it.setString(1, name)
            it.executeQuery().use { rows ->
                buildList { while (rows.next()) add(rows.getString(1)) }
            }
        }

    private fun indexDef(connection: Connection, name: String): String =
        connection.prepareStatement("select indexdef from pg_indexes where schemaname = 'public' and indexname = ?").use {
            it.setString(1, name)
            it.executeQuery().use { rows ->
                assertTrue(rows.next(), "missing index $name")
                rows.getString(1)
            }
        }

    private fun hasPrivilege(connection: Connection, role: String, table: String, privilege: String): Boolean =
        connection.prepareStatement("select has_table_privilege(?, ?, ?)").use {
            it.setString(1, role)
            it.setString(2, table)
            it.setString(3, privilege)
            it.executeQuery().use { rows -> rows.next(); rows.getBoolean(1) }
        }

    private fun singleInt(connection: Connection, sql: String): Int =
        connection.createStatement().use { statement ->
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
}
