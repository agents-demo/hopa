package com.hopa.backend.store

import com.hopa.backend.harness.PostgresHarness
import com.hopa.backend.harness.preRenameTenant
import java.sql.Connection
import java.sql.SQLException
import java.util.UUID
import org.flywaydb.core.Flyway
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

/**
 * Schema v8: the board scopes get group-neutral names (B5, ADR-0033 Amendment 2).
 * The upgrade runs as the non-superuser deploy role on a database that already
 * holds board rows under the old names.
 */
class V8SchemaTest {
    @Test
    fun `the upgrade renames every board row's scope and keeps row level security forced`() {
        val name = PostgresHarness.scratchDatabase()
        val group = UUID.randomUUID().toString()
        val member = UUID.randomUUID().toString()
        val device = UUID.randomUUID().toString()
        PostgresHarness.scratchConnect(name, "hopa_owner").use { owner ->
            migrate(owner, "7")
            preRenameTenant(owner, group) { connection ->
                connection.createStatement().use { statement ->
                    statement.execute("insert into households(id, name) values ('$group', 'home')")
                    statement.execute(
                        "insert into members(id, household_id, role, display_name) values ('$member', '$group', 'owner', 'A')",
                    )
                    statement.execute(
                        "insert into devices(id, household_id, member_id, platform, name) " +
                            "values ('$device', '$group', '$member', 'android', 'P')",
                    )
                    statement.execute("insert into board_heads(household_id, last_seq) values ('$group', 2)")
                    statement.execute(
                        """
                        insert into board_ops(household_id, seq, scope, op_id, from_device, member_id, key_epoch,
                                              body, body_hash, size) values
                          ('$group', 1, 'family', '${UUID.randomUUID()}', '$device', '$member', 0,
                           decode('00', 'hex'), decode(repeat('00', 32), 'hex'), 1),
                          ('$group', 2, 'parents', '${UUID.randomUUID()}', '$device', '$member', 1,
                           decode('00', 'hex'), decode(repeat('00', 32), 'hex'), 1)
                        """.trimIndent(),
                    )
                    statement.execute(
                        "insert into board_cursors(household_id, device_id, scope, last_seq) values " +
                            "('$group', '$device', 'family', 1), ('$group', '$device', 'parents', 2)",
                    )
                    statement.execute(
                        "insert into scope_key_wraps(household_id, scope, key_epoch, device_id, wrapped_key) " +
                            "values ('$group', 'parents', 1, '$device', decode(repeat('00', 60), 'hex'))",
                    )
                }
            }

            migrate(owner, null)

            owner.tenant(group) { connection ->
                assertEquals(listOf("shared", "private"), connection.strings("select scope from board_ops order by seq"))
                assertEquals(listOf("private", "shared"), connection.strings("select scope from board_cursors order by scope"))
                assertEquals(listOf("private"), connection.strings("select scope from scope_key_wraps"))
            }
            assertThrows<SQLException> {
                owner.tenant(group) { connection ->
                    connection.createStatement().use { it.execute("update board_cursors set scope = 'family'") }
                }
            }
        }
        PostgresHarness.scratchConnect(name, "postgres").use { admin ->
            val flags = admin.dataSource.connection.use { connection ->
                connection.strings(
                    "select relname || ':' || relforcerowsecurity from pg_class " +
                        "where relname in ('board_ops', 'board_cursors', 'scope_key_wraps') order by relname",
                )
            }
            assertEquals(listOf("board_cursors:true", "board_ops:true", "scope_key_wraps:true"), flags)
        }
    }

    private fun migrate(database: Database, target: String?) {
        Flyway.configure()
            .dataSource(database.dataSource)
            .locations("classpath:db/migration")
            .apply { if (target != null) target(target) }
            .load()
            .migrate()
    }

    private fun Connection.strings(sql: String): List<String> =
        createStatement().use { statement ->
            statement.executeQuery(sql).use { rows ->
                buildList { while (rows.next()) add(rows.getString(1)) }
            }
        }
}
