package com.hopa.backend.store

import com.hopa.backend.harness.PostgresHarness
import com.hopa.backend.harness.newDevice
import com.hopa.backend.harness.newGroup
import com.hopa.backend.harness.seedGroup
import com.hopa.backend.harness.seedMember
import java.sql.Connection
import java.sql.SQLException
import java.util.UUID
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

/**
 * Schema v12.5: the permission catalogue, `approve.for` subjects, same-group
 * composite foreign keys, and `members.kind`.
 */
class V12_5SchemaTest {
    private val db = PostgresHarness.appDatabase()

    @Test
    fun `member permissions gain a surrogate key and a subject`() {
        val columns = PostgresHarness.adminDatabase().dataSource.connection.use { connection ->
            connection.strings(
                "select column_name || ':' || data_type || ':' || is_nullable " +
                    "from information_schema.columns where table_name = 'member_permissions' " +
                    "order by ordinal_position",
            )
        }
        assertTrue(columns.contains("id:uuid:NO"), columns.joinToString())
        assertTrue(columns.contains("subject_member_id:uuid:YES"), columns.joinToString())

        val indexes = PostgresHarness.adminDatabase().dataSource.connection.use { connection ->
            connection.strings(
                "select indexname from pg_indexes where tablename = 'member_permissions' order by indexname",
            )
        }
        assertTrue(indexes.contains("member_permissions_without_subject_idx"), indexes.joinToString())
        assertTrue(indexes.contains("member_permissions_subject_idx"), indexes.joinToString())

        val kind = PostgresHarness.adminDatabase().dataSource.connection.use { connection ->
            connection.strings(
                "select column_default from information_schema.columns " +
                    "where table_name = 'members' and column_name = 'kind'",
            ).single()
        }
        assertTrue(kind.contains("person"), kind)
    }

    @Test
    fun `a grant names a subject only for approve for and stays in one group`() {
        val group = newGroup()
        val founder = UUID.randomUUID().toString()
        val child = UUID.randomUUID().toString()
        val other = UUID.randomUUID().toString()
        val otherGroup = newGroup()
        seedGroup(db, group, newDevice(), founder)
        seedMember(db, group, child, newDevice())
        seedGroup(db, otherGroup, newDevice(), other)

        db.tenant(group) { connection -> insert(connection, group, founder, "approve.for", child) }
        assertRejected(group, founder, "approve.for", child)
        assertRejected(group, founder, "approve.for", null)
        assertRejected(group, founder, "board.write", child)
        assertRejected(group, founder, "approve.for", other)
        assertEquals(
            1,
            db.tenant(group) { connection ->
                connection.createStatement().use { statement ->
                    statement.executeQuery(
                        "select count(*) from member_permissions where permission = 'approve.for'",
                    ).use { rows -> rows.next(); rows.getInt(1) }
                }
            },
        )
    }

    private fun assertRejected(group: String, member: String, permission: String, subject: String?) {
        assertThrows<SQLException> { db.tenant(group) { connection -> insert(connection, group, member, permission, subject) } }
    }

    private fun insert(connection: Connection, group: String, member: String, permission: String, subject: String?) {
        connection.prepareStatement(
            "insert into member_permissions(group_id, member_id, permission, subject_member_id) " +
                "values (?::uuid, ?::uuid, ?, ?::uuid)",
        ).use {
            it.setString(1, group)
            it.setString(2, member)
            it.setString(3, permission)
            it.setString(4, subject)
            it.executeUpdate()
        }
    }

    private fun Connection.strings(sql: String): List<String> =
        createStatement().use { statement ->
            statement.executeQuery(sql).use { rows ->
                buildList { while (rows.next()) add(rows.getString(1)) }
            }
        }
}
