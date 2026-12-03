package com.hopa.backend.store

import com.hopa.backend.harness.PostgresHarness
import com.hopa.backend.harness.preRenameTenant
import java.sql.Connection
import java.sql.SQLException
import java.util.UUID
import org.flywaydb.core.Flyway
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

/**
 * Schema v12: the tenant becomes a group.
 *
 * The old tenant table is gone; `groups` holds the same ids with `kind`, `type` and an
 * optional owner account. Every tenant column is `group_id`, every policy reads
 * `hopa.group_id`, and the tenant tables keep their FORCE RLS posture.
 */
class V12SchemaTest {
    private val db = PostgresHarness.appDatabase()

    @Test
    fun `v12 creates groups with its columns, checks and the one person index`() {
        val columns = PostgresHarness.adminDatabase().dataSource.connection.use { connection ->
            connection.strings(
                "select column_name || ':' || data_type || ':' || is_nullable " +
                    "from information_schema.columns where table_schema = 'public' and table_name = 'groups' " +
                    "order by ordinal_position",
            )
        }
        assertEquals(
            listOf(
                "id:uuid:NO",
                "name:text:NO",
                "created_at:timestamp with time zone:NO",
                "kind:text:NO",
                "type:text:YES",
                "owner_account_id:uuid:YES",
            ),
            columns,
        )

        val checks = PostgresHarness.adminDatabase().dataSource.connection.use { connection ->
            connection.strings(
                "select conname from pg_constraint " +
                    "where conrelid = 'groups'::regclass and contype = 'c' order by conname",
            )
        }
        assertEquals(
            listOf("groups_kind_check", "groups_type_check", "groups_type_kind_check"),
            checks,
        )

        val index = PostgresHarness.adminDatabase().dataSource.connection.use { connection ->
            connection.strings(
                "select indexdef from pg_indexes where tablename = 'groups' and indexname = 'groups_one_personal_idx'",
            ).single()
        }
        assertTrue(index.contains("UNIQUE"), index)
        assertTrue(index.contains("(owner_account_id)"), index)
        assertTrue(index.contains("WHERE (kind = 'personal'::text)"), index)
    }

    @Test
    fun `the old tenant table is gone and every former tenant column is group_id`() {
        val oldTenants = PostgresHarness.adminDatabase().dataSource.connection.use { connection ->
            connection.strings(
                "select table_name from information_schema.tables " +
                    "where table_schema = 'public' and table_name = 'households'",
            )
        }
        assertEquals(emptyList<String>(), oldTenants)

        val oldColumns = PostgresHarness.adminDatabase().dataSource.connection.use { connection ->
            connection.strings(
                "select table_name || '.' || column_name from information_schema.columns " +
                    "where table_schema = 'public' and column_name = 'household_id' order by table_name",
            )
        }
        assertEquals(emptyList<String>(), oldColumns)

        val expected = listOf(
            "access_tokens",
            "board_cursors",
            "board_heads",
            "board_ops",
            "devices",
            "file_blobs",
            "household_key_wraps",
            "idempotency_keys",
            "member_permissions",
            "members",
            "pairing_sessions",
            "pending_pairings",
            "refresh_tokens",
            "scope_key_wraps",
            "sync_heads",
            "sync_ops",
            "task_events",
            "tasks",
            "trace_spans",
        )
        val grouped = PostgresHarness.adminDatabase().dataSource.connection.use { connection ->
            connection.strings(
                "select table_name from information_schema.columns " +
                    "where table_schema = 'public' and column_name = 'group_id' order by table_name",
            )
        }
        assertEquals(expected, grouped)
    }

    @Test
    fun `every policy reads hopa group id and force row level security stays on`() {
        val leaked = PostgresHarness.adminDatabase().dataSource.connection.use { connection ->
            connection.strings(
                "select tablename || ':' || policyname from pg_policies " +
                    "where coalesce(qual, '') ~ 'household' or coalesce(with_check, '') ~ 'household' " +
                    "order by tablename, policyname",
            )
        }
        assertEquals(emptyList<String>(), leaked)

        val groupPolicies = PostgresHarness.adminDatabase().dataSource.connection.use { connection ->
            connection.strings(
                "select tablename || ':' || policyname from pg_policies " +
                    "where qual like '%hopa.group_id%' or with_check like '%hopa.group_id%' " +
                    "order by tablename, policyname",
            )
        }
        assertTrue(groupPolicies.contains("groups:groups_own"), groupPolicies.joinToString())
        assertTrue(groupPolicies.contains("household_key_wraps:household_key_wraps_own"), groupPolicies.joinToString())
        assertTrue(groupPolicies.contains("file_blobs:file_blobs_select"), groupPolicies.joinToString())

        val flags = PostgresHarness.adminDatabase().dataSource.connection.use { connection ->
            connection.strings(
                "select relname || ':' || relrowsecurity || ':' || relforcerowsecurity " +
                    "from pg_class where relname = 'groups' or relname in (" +
                    "'access_tokens','board_cursors','board_heads','board_ops','devices','file_blobs'," +
                    "'household_key_wraps','idempotency_keys','member_permissions','members'," +
                    "'pairing_sessions','pending_pairings','refresh_tokens','scope_key_wraps'," +
                    "'sync_heads','sync_ops','task_events','tasks','trace_spans') order by relname",
            )
        }
        assertEquals(20, flags.size, flags.joinToString())
        assertTrue(flags.all { it.endsWith(":true:true") }, flags.joinToString())
    }

    @Test
    fun `only the surviving table name appears in schema object names`() {
        val constraints = PostgresHarness.adminDatabase().dataSource.connection.use { connection ->
            connection.strings(
                "select conname from pg_constraint where conname ilike '%household%' " +
                    "and conname not like 'household\\_key\\_wraps%' order by conname",
            )
        }
        assertEquals(emptyList<String>(), constraints)

        val indexes = PostgresHarness.adminDatabase().dataSource.connection.use { connection ->
            connection.strings(
                "select indexname from pg_indexes where schemaname = 'public' " +
                    "and indexname ilike '%household%' and indexname not like 'household\\_key\\_wraps%' " +
                    "order by indexname",
            )
        }
        assertEquals(emptyList<String>(), indexes)
    }

    @Test
    fun `members gains a tombstone and keeps the account index`() {
        val columns = PostgresHarness.adminDatabase().dataSource.connection.use { connection ->
            connection.strings(
                "select column_name || ':' || data_type || ':' || is_nullable " +
                    "from information_schema.columns where table_schema = 'public' and table_name = 'members' " +
                    "and column_name = 'removed_at'",
            )
        }
        assertEquals(listOf("removed_at:timestamp with time zone:YES"), columns)

        val index = PostgresHarness.adminDatabase().dataSource.connection.use { connection ->
            connection.strings(
                "select indexdef from pg_indexes where tablename = 'members' and indexname = 'members_account_idx'",
            )
        }
        assertEquals(1, index.size)
        assertTrue(index.single().contains("(account_id)"), index.single())
    }

    @Test
    fun `the upgrade keeps every old tenant id as a shared family group and its founder`() {
        val name = PostgresHarness.scratchDatabase()
        val group = UUID.randomUUID().toString()
        val founder = UUID.randomUUID().toString()
        val plain = UUID.randomUUID().toString()
        val account = UUID.randomUUID().toString()
        val device = UUID.randomUUID().toString()
        val task = UUID.randomUUID().toString()

        PostgresHarness.scratchConnect(name, "hopa_owner").use { owner ->
            migrate(owner, "11")
            preRenameTenant(owner, group) { connection ->
                connection.createStatement().use { statement ->
                    statement.execute(
                        "insert into accounts(id, phone, password_hash) values ('$account', '+972500001234', 'hash')",
                    )
                    statement.execute("insert into households(id, name) values ('$group', 'Home')")
                    statement.execute(
                        "insert into members(id, household_id, role, display_name, account_id, created_at) values " +
                            "('$founder', '$group', 'owner', 'Founder', '$account', now() - interval '1 day'), " +
                            "('$plain', '$group', 'member', 'Plain', null, now())",
                    )
                    statement.execute(
                        "insert into devices(id, household_id, member_id, platform, name) " +
                            "values ('$device', '$group', '$founder', 'android', 'Pixel')",
                    )
                    statement.execute(
                        "insert into tasks(id, household_id, member_id, from_device, to_device, message_id, " +
                            "state, trace_id, body, deadline_at) values ('$task', '$group', '$founder', " +
                            "'$device', '$device', '${UUID.randomUUID()}', 'queued', 'trace', decode('00','hex'), now())",
                    )
                }
            }

            migrate(owner, null)
        }

        PostgresHarness.scratchConnect(name, "postgres").use { admin ->
            val row = admin.dataSource.connection.use { connection ->
                connection.createStatement().use { statement ->
                    statement.executeQuery(
                        "select id::text || ':' || name || ':' || kind || ':' || type || ':' || " +
                            "coalesce(owner_account_id::text, 'null') from groups",
                    ).use { rows ->
                        rows.next()
                        val value = rows.getString(1)
                        assertFalse(rows.next())
                        value
                    }
                }
            }
            assertEquals("$group:Home:shared:family:$account", row)

            val tenant = admin.dataSource.connection.use { connection ->
                connection.createStatement().use { statement ->
                    statement.executeQuery(
                        "select (select group_id::text from members where id = '$founder'), " +
                            "(select group_id::text from devices where id = '$device'), " +
                            "(select group_id::text from tasks where id = '$task')",
                    ).use { rows ->
                        rows.next()
                        listOf(rows.getString(1), rows.getString(2), rows.getString(3))
                    }
                }
            }
            assertEquals(listOf(group, group, group), tenant)
        }
    }

    @Test
    fun `a shared group may have no owner account but a personal group names one`() {
        val id = UUID.randomUUID().toString()
        PostgresHarness.adminDatabase().dataSource.connection.use { connection ->
            connection.prepareStatement(
                "insert into groups(id, name, kind, type, owner_account_id) values (?::uuid, 'Pair', 'shared', 'family', null)",
            ).use {
                it.setString(1, id)
                assertEquals(1, it.executeUpdate())
            }
        }
        val personal = UUID.randomUUID().toString()
        val account = UUID.randomUUID().toString()
        db.read { connection ->
            connection.prepareStatement(
                "insert into accounts(id, phone, password_hash) values (?::uuid, ?, 'hash')",
            ).use {
                it.setString(1, account)
                it.setString(2, "+9725" + account.filter(Char::isDigit).padEnd(8, '0').take(8))
                it.executeUpdate()
            }
        }
        PostgresHarness.adminDatabase().dataSource.connection.use { connection ->
            connection.prepareStatement(
                "insert into groups(id, name, kind, type, owner_account_id) values (?::uuid, 'Me', 'personal', null, ?::uuid)",
            ).use {
                it.setString(1, personal)
                it.setString(2, account)
                it.executeUpdate()
            }
        }
        val kinds = PostgresHarness.adminDatabase().dataSource.connection.use { connection ->
            connection.strings(
                "select kind || ':' || coalesce(type, 'null') from groups " +
                    "where id in ('$id', '$personal') order by kind",
            )
        }
        assertEquals(listOf("personal:null", "shared:family"), kinds)
    }

    @Test
    fun `groups checks refuse bad kind and type combinations and a second personal group`() {
        val account = UUID.randomUUID().toString()
        PostgresHarness.adminDatabase().dataSource.connection.use { connection ->
            connection.prepareStatement(
                "insert into accounts(id, phone, password_hash) values (?::uuid, ?, 'hash')",
            ).use {
                it.setString(1, account)
                it.setString(2, "+9725" + account.filter(Char::isDigit).padEnd(8, '0').take(8))
                it.executeUpdate()
            }
        }

        assertThrows<SQLException> { insertGroup(UUID.randomUUID().toString(), "personal", "family", account) }
        assertThrows<SQLException> { insertGroup(UUID.randomUUID().toString(), "shared", null, null) }
        assertThrows<SQLException> { insertGroup(UUID.randomUUID().toString(), "other", null, null) }

        val personal = UUID.randomUUID().toString()
        insertGroup(personal, "personal", null, account)
        assertThrows<SQLException> { insertGroup(UUID.randomUUID().toString(), "personal", null, account) }
    }

    @Test
    fun `a founder without an account keeps the owner null even when a later owner has one`() {
        val name = PostgresHarness.scratchDatabase()
        val group = UUID.randomUUID().toString()
        val founder = UUID.randomUUID().toString()
        val laterOwner = UUID.randomUUID().toString()
        val account = UUID.randomUUID().toString()

        PostgresHarness.scratchConnect(name, "hopa_owner").use { owner ->
            migrate(owner, "11")
            preRenameTenant(owner, group) { connection ->
                connection.createStatement().use { statement ->
                    statement.execute(
                        "insert into accounts(id, phone, password_hash) values ('$account', '+972500009876', 'hash')",
                    )
                    statement.execute("insert into households(id, name) values ('$group', 'Pair')")
                    statement.execute(
                        "insert into members(id, household_id, role, display_name, account_id, created_at) values " +
                            "('$founder', '$group', 'owner', 'Founder', null, now() - interval '2 days'), " +
                            "('$laterOwner', '$group', 'owner', 'Later', '$account', now() - interval '1 day')",
                    )
                }
            }

            migrate(owner, null)
        }

        PostgresHarness.scratchConnect(name, "postgres").use { admin ->
            val owner = admin.dataSource.connection.use { connection ->
                connection.createStatement().use { statement ->
                    statement.executeQuery(
                        "select coalesce(owner_account_id::text, 'null') from groups where id = '$group'",
                    ).use { rows ->
                        rows.next()
                        rows.getString(1)
                    }
                }
            }
            assertEquals("null", owner)
        }
    }

    private fun insertGroup(id: String, kind: String, type: String?, owner: String?) {
        PostgresHarness.adminDatabase().dataSource.connection.use { connection ->
            connection.prepareStatement(
                "insert into groups(id, name, kind, type, owner_account_id) " +
                    "values (?::uuid, 'Test', ?, ?, ?::uuid)",
            ).use {
                it.setString(1, id)
                it.setString(2, kind)
                it.setString(3, type)
                it.setString(4, owner)
                it.executeUpdate()
            }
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
