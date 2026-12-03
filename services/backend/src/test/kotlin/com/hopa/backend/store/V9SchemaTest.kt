package com.hopa.backend.store

import com.hopa.backend.harness.PostgresHarness
import com.hopa.backend.harness.preRenameTenant
import java.sql.Connection
import java.util.UUID
import org.flywaydb.core.Flyway
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/**
 * Schema v9: every board op carries its author's permissions (C5, ADR-0033
 * Amendment 3). The upgrade runs as the non-superuser deploy role on a database
 * that already holds ops, and fills them from the authors' current permissions.
 */
class V9SchemaTest {
    @Test
    fun `the upgrade fills each stored op with its author's permissions and keeps row level security forced`() {
        val name = PostgresHarness.scratchDatabase()
        val group = UUID.randomUUID().toString()
        val holder = UUID.randomUUID().toString()
        val member = UUID.randomUUID().toString()
        val holderDevice = UUID.randomUUID().toString()
        val memberDevice = UUID.randomUUID().toString()
        PostgresHarness.scratchConnect(name, "hopa_owner").use { owner ->
            migrate(owner, "8")
            preRenameTenant(owner, group) { connection ->
                connection.createStatement().use { statement ->
                    statement.execute("insert into households(id, name) values ('$group', 'home')")
                    statement.execute(
                        "insert into members(id, household_id, role, display_name) values " +
                            "('$holder', '$group', 'owner', 'A'), ('$member', '$group', 'member', 'B')",
                    )
                    statement.execute(
                        "insert into member_permissions(household_id, member_id, permission) values " +
                            "('$group', '$holder', 'group.manage'), ('$group', '$holder', 'board.private')",
                    )
                    statement.execute(
                        "insert into devices(id, household_id, member_id, platform, name) values " +
                            "('$holderDevice', '$group', '$holder', 'android', 'P'), " +
                            "('$memberDevice', '$group', '$member', 'android', 'Q')",
                    )
                    statement.execute("insert into board_heads(household_id, last_seq) values ('$group', 2)")
                    statement.execute(
                        """
                        insert into board_ops(household_id, seq, scope, op_id, from_device, member_id, key_epoch,
                                              body, body_hash, size) values
                          ('$group', 1, 'shared', '${UUID.randomUUID()}', '$holderDevice', '$holder', 0,
                           decode('00', 'hex'), decode(repeat('00', 32), 'hex'), 1),
                          ('$group', 2, 'shared', '${UUID.randomUUID()}', '$memberDevice', '$member', 0,
                           decode('00', 'hex'), decode(repeat('00', 32), 'hex'), 1)
                        """.trimIndent(),
                    )
                }
            }

            migrate(owner, null)

            owner.tenant(group) { connection ->
                assertEquals(
                    listOf("{board.private,group.manage}", "{}"),
                    connection.strings("select actor_permissions::text from board_ops order by seq"),
                )
            }
        }
        PostgresHarness.scratchConnect(name, "postgres").use { admin ->
            val flags = admin.dataSource.connection.use { connection ->
                connection.strings(
                    "select relname || ':' || relforcerowsecurity from pg_class " +
                        "where relname in ('board_ops', 'member_permissions') order by relname",
                )
            }
            assertEquals(listOf("board_ops:true", "member_permissions:true"), flags)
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
