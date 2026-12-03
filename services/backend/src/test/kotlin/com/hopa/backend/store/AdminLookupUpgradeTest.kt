package com.hopa.backend.store

import com.hopa.backend.harness.PostgresHarness
import org.flywaydb.core.Flyway
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

/**
 * The admin lookup history across the V12 rename.
 *
 * A deployed console already has admin V5/V6 applied against the pre-V12 tenant.
 * Core V12 then renames the schema, and admin V7/V8 recreate the functions. This
 * test rehearses that order on a scratch database instead of the fresh
 * baseline-at-6 path.
 */
class AdminLookupUpgradeTest {
    @Test
    fun `admin V6 to V8 replaces the household lookups with the group lookups`() {
        val name = PostgresHarness.scratchDatabase()

        PostgresHarness.scratchConnect(name, "hopa_owner").use { owner ->
            migrateCore(owner, "11")
        }
        PostgresHarness.scratchConnect(name, "postgres").use { admin ->
            migrateAdmin(admin, "6")
            val old = admin.dataSource.connection.use { connection ->
                connection.createStatement().use { statement ->
                    statement.executeQuery(
                        "select count(*) from pg_proc where proname = 'admin_resolve_household'",
                    ).use { rows -> rows.next(); rows.getInt(1) }
                }
            }
            assertEquals(1, old, "admin V5/V6 must create the old household lookup first")
        }

        PostgresHarness.scratchConnect(name, "hopa_owner").use { owner ->
            migrateCore(owner, null)
        }
        PostgresHarness.scratchConnect(name, "postgres").use { admin ->
            admin.applyAdminLookups()

            val functions = admin.dataSource.connection.use { connection ->
                connection.createStatement().use { statement ->
                    statement.executeQuery(
                        "select p.proname || ':' || pg_get_userbyid(p.proowner) || ':' || p.prosecdef || ':' || " +
                            "has_function_privilege('hopa_app', p.oid, 'execute') " +
                            "from pg_proc p join pg_namespace n on n.oid = p.pronamespace " +
                            "where n.nspname = 'public' and p.proname in (" +
                            "'admin_resolve_member','admin_resolve_phone','admin_resolve_group'," +
                            "'admin_list_devices','admin_list_all_devices','admin_list_groups'," +
                            "'admin_resolve_household') " +
                            "order by p.proname",
                    ).use { rows ->
                        buildList { while (rows.next()) add(rows.getString(1)) }
                    }
                }
            }

            assertEquals(
                listOf(
                    "admin_list_all_devices:hopa_admin:true:true",
                    "admin_list_devices:hopa_admin:true:true",
                    "admin_list_groups:hopa_admin:true:true",
                    "admin_resolve_group:hopa_admin:true:true",
                    "admin_resolve_member:hopa_admin:true:true",
                    "admin_resolve_phone:hopa_admin:true:true",
                ),
                functions,
            )
            assertFalse(functions.any { it.startsWith("admin_resolve_household") })
        }
    }

    @Test
    fun `an admin history stopped at V5 refuses V6 after core V12 with a repair message`() {
        val name = PostgresHarness.scratchDatabase()

        PostgresHarness.scratchConnect(name, "hopa_owner").use { owner ->
            migrateCore(owner, "11")
        }
        PostgresHarness.scratchConnect(name, "postgres").use { admin ->
            migrateAdmin(admin, "5")
        }
        PostgresHarness.scratchConnect(name, "hopa_owner").use { owner ->
            migrateCore(owner, null)
        }

        PostgresHarness.scratchConnect(name, "postgres").use { admin ->
            val failure = assertThrows<IllegalStateException> { admin.applyAdminLookups() }
            val message = failure.message.orEmpty()
            assertTrue(message.contains("V5"), message)
            assertTrue(message.contains("V6"), message)
            assertTrue(message.contains("pre-V12 dump"), message)
        }
    }

    private fun migrateCore(database: Database, target: String?) {
        Flyway.configure()
            .dataSource(database.dataSource)
            .locations("classpath:db/migration")
            .apply { if (target != null) target(target) }
            .load()
            .migrate()
    }

    /** A prior deployment's history: baseline 0, then V5/V6 (or only V5). */
    private fun migrateAdmin(database: Database, target: String) {
        Flyway.configure()
            .dataSource(database.dataSource)
            .locations("classpath:db/admin")
            .table("hopa_admin_schema_history")
            .baselineOnMigrate(true)
            .baselineVersion("0")
            .target(target)
            .load()
            .migrate()
    }
}
