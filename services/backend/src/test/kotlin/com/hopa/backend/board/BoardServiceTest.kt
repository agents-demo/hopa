package com.hopa.backend.board

import com.hopa.backend.auth.DeviceIdentity
import com.hopa.backend.board.BoardHouseholds.MEMBER
import com.hopa.backend.board.BoardHouseholds.HOLDER
import com.hopa.backend.harness.PostgresHarness
import com.hopa.backend.store.PgBoardStore
import java.util.UUID
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * The scope rule, the epoch rule, the shape checks and paging, on Postgres.
 * Households are seeded with permissions through the harness: two holders of
 * `board.private` and two members without it. Only the holders' devices hold the
 * private key.
 */
class BoardServiceTest {
    private val store = PgBoardStore(PostgresHarness.appDatabase())
    private val service = BoardService(store)

    private class Group(
        val ana: DeviceIdentity,
        val ben: DeviceIdentity,
        val cai: DeviceIdentity,
        val dan: DeviceIdentity,
    )

    private fun group(): Group {
        val (ana, ben, cai, dan) = BoardHouseholds.seed(listOf(HOLDER, HOLDER, MEMBER, MEMBER))
        store.putWrap(ana.householdId, BoardScopes.PRIVATE, 0, ana.deviceId, ByteArray(60) { 1 }, null)
        store.putWrap(ana.householdId, BoardScopes.PRIVATE, 0, ben.deviceId, ByteArray(60) { 2 }, ana.deviceId)
        return Group(ana, ben, cai, dan)
    }

    private fun ct(size: Int = 64) = ByteArray(size) { 3 }

    private fun newOpId() = UUID.randomUUID().toString()

    private fun <T> ok(result: BoardResult<T>): T = (result as BoardResult.Ok<T>).value

    private fun code(result: BoardResult<*>): String = (result as BoardResult.Failed).error.code

    @Test
    fun `a holder appends to both scopes and gets one seq order across them`() {
        val home = group()

        val group = ok(service.append(home.ana, newOpId(), BoardScopes.SHARED, 0, ct()))
        val holders = ok(service.append(home.ben, newOpId(), BoardScopes.PRIVATE, 0, ct()))

        assertEquals(BoardAck(BoardScopes.SHARED, 1, duplicate = false), group)
        assertEquals(BoardAck(BoardScopes.PRIVATE, 2, duplicate = false), holders)
    }

    @Test
    fun `a non-holder cannot append to private and gets nothing from it`() {
        val home = group()
        service.append(home.ana, newOpId(), BoardScopes.PRIVATE, 0, ct())

        val append = service.append(home.cai, newOpId(), BoardScopes.PRIVATE, 0, ct())
        val read = service.opsAfter(home.cai, BoardScopes.PRIVATE, 0)
        val cursor = service.putCursor(home.cai, BoardScopes.PRIVATE, 1)
        val head = service.head(home.cai)

        assertEquals("E_SCOPE", code(append))
        assertEquals("E_SCOPE", code(read))
        assertEquals("E_SCOPE", code(cursor))
        assertEquals(mapOf(BoardScopes.SHARED to 0L), head)
        assertFalse(service.mayRead(home.dan, BoardScopes.PRIVATE))
        // The refused append wrote nothing.
        assertEquals(listOf(1L), ok(service.opsAfter(home.ana, BoardScopes.PRIVATE, 0)).ops.map { it.seq })
    }

    @Test
    fun `every device of the group reads shared and holders see both heads`() {
        val home = group()
        service.append(home.cai, newOpId(), BoardScopes.SHARED, 0, ct())
        service.append(home.ana, newOpId(), BoardScopes.PRIVATE, 0, ct())

        val danReads = ok(service.opsAfter(home.dan, BoardScopes.SHARED, 0)).ops

        assertEquals(listOf(1L), danReads.map { it.seq })
        assertEquals(home.cai.deviceId, danReads.single().fromDevice)
        assertEquals(home.cai.memberId, danReads.single().memberId)
        assertEquals(mapOf(BoardScopes.SHARED to 1L, BoardScopes.PRIVATE to 2L), service.head(home.ben))
    }

    @Test
    fun `a device of another household sees none of this board`() {
        val home = group()
        val stranger = group()
        service.append(home.ana, newOpId(), BoardScopes.SHARED, 0, ct())
        service.append(home.ana, newOpId(), BoardScopes.PRIVATE, 0, ct())

        assertTrue(ok(service.opsAfter(stranger.ana, BoardScopes.SHARED, 0)).ops.isEmpty())
        assertTrue(ok(service.opsAfter(stranger.ana, BoardScopes.PRIVATE, 0)).ops.isEmpty())
        assertEquals(mapOf(BoardScopes.SHARED to 0L, BoardScopes.PRIVATE to 0L), service.head(stranger.ana))
    }

    @Test
    fun `paging returns every op of a scope exactly once`() {
        val home = group()
        // A small page keeps the test fast; the cap logic is the same as for 500.
        val paging = BoardService(store, maxPage = 50)
        val sent = mutableListOf<Long>()
        repeat(123) { n ->
            val scope = if (n % 4 == 0) BoardScopes.PRIVATE else BoardScopes.SHARED
            val ack = ok(paging.append(home.ana, newOpId(), scope, 0, ct()))
            if (scope == BoardScopes.SHARED) sent += ack.seq
        }

        val seen = mutableListOf<Long>()
        var after = 0L
        var pages = 0
        do {
            val page = ok(paging.opsAfter(home.cai, BoardScopes.SHARED, after, limit = 1_000))
            assertTrue(page.ops.size <= 50)
            seen += page.ops.map { it.seq }
            after = page.ops.lastOrNull()?.seq ?: after
            pages++
        } while (page.hasMore)

        assertEquals(sent, seen)
        assertEquals(92, seen.size)
        assertEquals(2, pages)
        val small = ok(paging.opsAfter(home.cai, BoardScopes.SHARED, 0, limit = 3))
        assertEquals(sent.take(3), small.ops.map { it.seq })
        assertTrue(small.hasMore)
        assertEquals(500, BoardService.MAX_PAGE)
    }

    @Test
    fun `a duplicate is acked with its stored seq and a conflict is E_CONFLICT`() {
        val home = group()
        val opId = newOpId()
        val first = ok(service.append(home.cai, opId, BoardScopes.SHARED, 0, ct()))

        val replay = ok(service.append(home.cai, opId, BoardScopes.SHARED, 0, ct()))
        val conflict = service.append(home.cai, opId, BoardScopes.SHARED, 0, ct(65))

        assertEquals(BoardAck(BoardScopes.SHARED, first.seq, duplicate = false), first)
        assertEquals(BoardAck(BoardScopes.SHARED, first.seq, duplicate = true), replay)
        assertEquals("E_CONFLICT", code(conflict))
    }

    @Test
    fun `private ops carry the current epoch and a device left on an old epoch is refused`() {
        val home = group()
        assertEquals("E_SCOPE", code(service.append(home.ana, newOpId(), BoardScopes.PRIVATE, 1, ct())))

        store.putWrap(home.ana.householdId, BoardScopes.PRIVATE, 1, home.ana.deviceId, ByteArray(60), null)

        val current = service.append(home.ana, newOpId(), BoardScopes.PRIVATE, 1, ct())
        assertEquals(BoardAck(BoardScopes.PRIVATE, 1, duplicate = false), ok(current))
        assertEquals("E_SCOPE", code(service.append(home.ana, newOpId(), BoardScopes.PRIVATE, 0, ct())))
        assertEquals("E_SCOPE", code(service.append(home.ben, newOpId(), BoardScopes.PRIVATE, 0, ct())))
        assertEquals("E_SCOPE", code(service.opsAfter(home.ben, BoardScopes.PRIVATE, 0)))
    }

    @Test
    fun `malformed appends are E_SCHEMA and write nothing`() {
        val home = group()

        val refused = listOf(
            service.append(home.ana, newOpId(), "friends", 0, ct()),
            service.append(home.ana, "not-a-uuid", BoardScopes.SHARED, 0, ct()),
            service.append(home.ana, newOpId(), BoardScopes.SHARED, 0, ct(BoardService.MIN_CIPHERTEXT_BYTES - 1)),
            service.append(home.ana, newOpId(), BoardScopes.SHARED, 0, ct(BoardService.MAX_CIPHERTEXT_BYTES + 1)),
            service.append(home.ana, newOpId(), BoardScopes.SHARED, 2, ct()),
            service.opsAfter(home.ana, "friends", 0),
            service.opsAfter(home.ana, BoardScopes.SHARED, -1),
            service.opsAfter(home.ana, BoardScopes.SHARED, 0, limit = 0),
            service.putCursor(home.ana, BoardScopes.SHARED, -1),
        )

        assertEquals(List(refused.size) { "E_SCHEMA" }, refused.map { code(it) })
        assertEquals(mapOf(BoardScopes.SHARED to 0L, BoardScopes.PRIVATE to 0L), service.head(home.ana))
        val largest = service.append(home.ana, newOpId(), BoardScopes.SHARED, 0, ct(BoardService.MAX_CIPHERTEXT_BYTES))
        assertEquals(1L, ok(largest).seq)
    }

    @Test
    fun `a cursor records what the device applied`() {
        val home = group()

        ok(service.putCursor(home.cai, BoardScopes.SHARED, 12))
        ok(service.putCursor(home.ben, BoardScopes.PRIVATE, 4))

        assertEquals(mapOf(BoardScopes.SHARED to 12L), store.cursors(home.cai.householdId, home.cai.deviceId))
        assertEquals(mapOf(BoardScopes.PRIVATE to 4L), store.cursors(home.ben.householdId, home.ben.deviceId))
    }
}
