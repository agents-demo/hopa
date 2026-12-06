package com.hopa.backend.groups

import com.hopa.backend.board.BoardGroups
import com.hopa.backend.board.BoardGroups.MANAGER
import com.hopa.backend.board.BoardGroups.MEMBER
import com.hopa.backend.harness.PostgresHarness
import com.hopa.backend.harness.grantPermissions
import com.hopa.backend.members.Permissions
import java.sql.SQLException
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

/**
 * The V12.6 tombstone invariant: removing a member is a tombstone, and the last
 * `group.manage` holder cannot be tombstoned. A group with two managers may
 * lose one of them.
 */
class GroupInvariantsTest {
    private val db = PostgresHarness.appDatabase()

    private fun remove(memberId: String, groupId: String) {
        db.tenant(groupId) { connection ->
            connection.prepareStatement("update members set removed_at = now() where id = ?::uuid").use {
                it.setString(1, memberId)
                it.executeUpdate()
            }
        }
    }

    private fun liveManagers(groupId: String): Int =
        db.tenant(groupId) { connection ->
            connection.prepareStatement(
                """
                select count(distinct m.id)
                from members m
                join member_permissions p
                  on p.group_id = m.group_id and p.member_id = m.id
                where m.group_id = ?::uuid and m.removed_at is null and p.permission = ?
                """.trimIndent(),
            ).use {
                it.setString(1, groupId)
                it.setString(2, Permissions.GROUP_MANAGE)
                it.executeQuery().use { rows -> rows.next(); rows.getInt(1) }
            }
        }

    @Test
    fun `the last group manage holder cannot be removed`() {
        val (manager) = BoardGroups.seed(listOf(MANAGER))

        val refused = assertThrows<SQLException> { remove(manager.memberId, manager.groupId) }

        assertEquals("P0001", refused.sqlState)
        assertEquals(1, liveManagers(manager.groupId))
    }

    @Test
    fun `removing one of two managers is allowed`() {
        val (manager, second) = BoardGroups.seed(listOf(MANAGER, MEMBER))
        grantPermissions(db, manager.groupId, second.memberId, setOf(Permissions.GROUP_MANAGE))
        assertEquals(2, liveManagers(manager.groupId))

        remove(manager.memberId, manager.groupId)

        assertEquals(1, liveManagers(manager.groupId))
    }
}
