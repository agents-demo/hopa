package com.hopa.backend.store

import com.hopa.backend.harness.PostgresHarness
import com.hopa.backend.harness.preRenameTenant
import java.sql.Connection
import java.sql.SQLException
import java.util.UUID
import org.flywaydb.core.Flyway
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

/**
 * Schema v12.2: the old household key becomes the board's `shared` scope key.
 *
 * Every `household_key_wraps` row is copied at epoch 0 with no known wrapper
 * (the old table never stored one), the old table stays for the next migration,
 * and a new `shared` wrap is accepted while `friends` is still refused.
 */
class V12_2SchemaTest {
    @Test
    fun `the upgrade copies every household wrap into shared epoch 0`() {
        val name = PostgresHarness.scratchDatabase()
        val group = UUID.randomUUID().toString()
        val member = UUID.randomUUID().toString()
        val device = UUID.randomUUID().toString()
        val wrapped = ByteArray(60) { (it + 1).toByte() }

        PostgresHarness.scratchConnect(name, "hopa_owner").use { owner ->
            migrate(owner, "11")
            preRenameTenant(owner, group) { connection ->
                connection.createStatement().use { statement ->
                    statement.execute("insert into households(id, name) values ('$group', 'Home')")
                    statement.execute(
                        "insert into members(id, household_id, role, display_name) " +
                            "values ('$member', '$group', 'owner', 'A')",
                    )
                    statement.execute(
                        "insert into devices(id, household_id, member_id, platform, name) " +
                            "values ('$device', '$group', '$member', 'android', 'P')",
                    )
                }
                connection.prepareStatement(
                    "insert into household_key_wraps(household_id, device_id, wrapped_key, wrapped_at) " +
                        "values (?::uuid, ?::uuid, ?, '2026-12-01T10:00:00Z')",
                ).use {
                    it.setString(1, group)
                    it.setString(2, device)
                    it.setBytes(3, wrapped)
                    it.executeUpdate()
                }
            }

            migrate(owner, "12.2")
        }

        PostgresHarness.scratchConnect(name, "postgres").use { admin ->
            admin.dataSource.connection.use { connection ->
                val copy = connection.prepareStatement(
                    "select group_id::text, scope, key_epoch, device_id::text, wrapped_key, " +
                        "wrapper_device_id::text, wrapped_at from scope_key_wraps where scope = 'shared'",
                ).use { statement ->
                    statement.executeQuery().use { rows ->
                        check(rows.next())
                        Copy(
                            group = rows.getString(1),
                            scope = rows.getString(2),
                            epoch = rows.getInt(3),
                            device = rows.getString(4),
                            wrapped = rows.getBytes(5),
                            wrapper = rows.getString(6),
                            wrappedAt = rows.getTimestamp(7).toInstant().toString(),
                        )
                    }
                }
                assertEquals(group, copy.group)
                assertEquals("shared", copy.scope)
                assertEquals(0, copy.epoch)
                assertEquals(device, copy.device)
                assertArrayEquals(wrapped, copy.wrapped)
                assertNull(copy.wrapper)
                assertEquals("2026-12-01T10:00:00Z", copy.wrappedAt)

                // The old table stays until the next migration moves the write path.
                val old = connection.createStatement().use { statement ->
                    statement.executeQuery("select count(*) from household_key_wraps").use { rows ->
                        rows.next()
                        rows.getInt(1)
                    }
                }
                assertEquals(1, old)

                val primaryKey = connection.prepareStatement(
                    "select pg_get_constraintdef(oid) from pg_constraint " +
                        "where conrelid = 'scope_key_wraps'::regclass and contype = 'p'",
                ).use { statement ->
                    statement.executeQuery().use { rows ->
                        rows.next()
                        rows.getString(1)
                    }
                }
                assertEquals("PRIMARY KEY (device_id, group_id, scope, key_epoch)", primaryKey)

                // `shared` is accepted now; an unknown scope is still refused.
                connection.createStatement().use {
                    it.execute(
                        "insert into scope_key_wraps(group_id, scope, key_epoch, device_id, wrapped_key) " +
                            "values ('$group', 'shared', 1, '$device', decode(repeat('01', 60), 'hex'))",
                    )
                }

                // The group is part of the key: one device may hold epoch 0 for two groups.
                val second = UUID.randomUUID().toString()
                connection.createStatement().use {
                    it.execute("insert into groups(id, name, kind, type) values ('$second', 'Two', 'shared', 'family')")
                    it.execute(
                        "insert into scope_key_wraps(group_id, scope, key_epoch, device_id, wrapped_key) " +
                            "values ('$second', 'shared', 0, '$device', decode(repeat('03', 60), 'hex'))",
                    )
                }
                val sharedRows = connection.createStatement().use { statement ->
                    statement.executeQuery(
                        "select count(*) from scope_key_wraps where device_id = '$device' and scope = 'shared' " +
                            "and key_epoch = 0",
                    ).use { rows ->
                        rows.next()
                        rows.getInt(1)
                    }
                }
                assertEquals(2, sharedRows)
            }
            assertThrows<SQLException> {
                admin.dataSource.connection.use { connection ->
                    connection.createStatement().use {
                        it.execute(
                            "insert into scope_key_wraps(group_id, scope, key_epoch, device_id, wrapped_key) " +
                                "values ('$group', 'friends', 0, '$device', decode(repeat('02', 60), 'hex'))",
                        )
                    }
                }
            }
        }
    }

    private data class Copy(
        val group: String,
        val scope: String,
        val epoch: Int,
        val device: String,
        val wrapped: ByteArray,
        val wrapper: String?,
        val wrappedAt: String,
    )

    private fun migrate(database: Database, target: String?) {
        Flyway.configure()
            .dataSource(database.dataSource)
            .locations("classpath:db/migration")
            .apply { if (target != null) target(target) }
            .load()
            .migrate()
    }
}
