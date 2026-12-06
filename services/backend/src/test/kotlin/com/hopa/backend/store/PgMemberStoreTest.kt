package com.hopa.backend.store

import com.hopa.backend.board.BoardGroups
import com.hopa.backend.board.BoardGroups.MANAGER
import com.hopa.backend.board.BoardGroups.HOLDER
import com.hopa.backend.board.BoardScopes
import com.hopa.backend.board.WrapRequest
import com.hopa.backend.harness.PostgresHarness
import com.hopa.backend.members.MemberGrant
import com.hopa.backend.members.PermissionChange
import com.hopa.backend.members.PermissionOutcome
import com.hopa.backend.members.Permissions
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/** [PgMemberStore] under concurrent writers (B5): the per-group lock holds the rules. */
class PgMemberStoreTest {
    private val db = PostgresHarness.appDatabase()
    private val members = PgMemberStore(db)
    private val board = PgBoardStore(db)

    /** Runs both blocks at once, released by one latch; returns their results in order. */
    private fun <A, B> together(first: () -> A, second: () -> B): Pair<A, B> {
        val pool = Executors.newFixedThreadPool(2)
        try {
            val start = CountDownLatch(1)
            val a = pool.submit<A> { start.await(); first() }
            val b = pool.submit<B> { start.await(); second() }
            start.countDown()
            return a.get(30, TimeUnit.SECONDS) to b.get(30, TimeUnit.SECONDS)
        } finally {
            pool.shutdownNow()
        }
    }

    @Test
    fun `two managers stepping down at once leave exactly one manager`() {
        repeat(10) {
            val (ana, ben) = BoardGroups.seed(listOf(MANAGER, MANAGER))
            val keep = setOf(MemberGrant(Permissions.BOARD_PRIVATE))

            val (a, b) = together(
                { members.change(ana.groupId, PermissionChange(ana.memberId, ana.memberId, keep)) },
                { members.change(ben.groupId, PermissionChange(ben.memberId, ben.memberId, keep)) },
            )

            assertEquals(1, listOf(a, b).count { it is PermissionOutcome.Changed })
            val refused = listOf(a, b).filterIsInstance<PermissionOutcome.Refused>().single()
            assertEquals("E_CONFLICT", refused.error.code)
            val managers = members.list(ana.groupId).count { Permissions.GROUP_MANAGE in it.permissions }
            assertEquals(1, managers)
        }
    }

    @Test
    fun `a wrap racing the loss of board private never outlives it`() {
        repeat(10) {
            val (ana, ben) = BoardGroups.seed(listOf(MANAGER, HOLDER))
            board.putWrap(ana.groupId, BoardScopes.PRIVATE, 1, ana.deviceId, ByteArray(60), ana.deviceId)

            together(
                {
                    board.writeWrap(
                        ana.groupId,
                        WrapRequest(BoardScopes.PRIVATE, ana.deviceId, ben.deviceId, 1, ByteArray(60)),
                    )
                },
                { members.change(ana.groupId, PermissionChange(ana.memberId, ben.memberId, emptySet())) },
            )

            assertEquals(null, board.heldEpoch(ben.groupId, ben.deviceId, BoardScopes.PRIVATE))
        }
    }
}
