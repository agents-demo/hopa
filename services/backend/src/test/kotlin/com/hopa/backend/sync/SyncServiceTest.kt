package com.hopa.backend.sync

import com.hopa.backend.auth.DeviceIdentity
import java.util.UUID
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * The push and pull rules on top of [SyncStore]: the batch cap, the two op
 * shapes, the ciphertext bounds and the page clamp. The in-memory store keeps
 * the test database-free.
 */
class SyncServiceTest {
    private val service = SyncService(InMemorySyncStore(clock = { NOW }))
    private val home = DeviceIdentity("d-ana", "h-1", "m-ana")
    private val other = DeviceIdentity("d-ben", "h-1", "m-ben")

    private fun op(
        opId: String = UUID.randomUUID().toString(),
        kind: String = SyncService.KIND_TURN_APPEND,
        threadId: String = "c-1",
        turnId: String? = "m-" + UUID.randomUUID(),
        body: ByteArray = ByteArray(40) { 3 },
        clientAt: Long = NOW,
    ) = NewSyncOp(opId, kind, threadId, turnId, body, clientAt)

    private fun <T> ok(result: SyncResult<T>): T = (result as SyncResult.Ok<T>).value

    private fun code(result: SyncResult<*>): String = (result as SyncResult.Failed).error.code

    @Test
    fun `an empty batch is refused and writes nothing`() {
        assertEquals("E_SCHEMA", code(service.push(home, emptyList())))
        assertEquals(0L, service.head(home))
    }

    @Test
    fun `a push of more than one hundred ops is refused`() {
        val hundred = (1..100).map { op(turnId = "m-$it") }

        assertEquals("E_SCHEMA", code(service.push(home, hundred + op(turnId = "m-101"))))
        assertEquals(0L, service.head(home), "the refused batch wrote nothing")
        assertEquals(100, ok(service.push(home, hundred)).size)
    }

    @Test
    fun `an unknown kind is refused`() {
        assertEquals("E_SCHEMA", code(service.push(home, listOf(op(kind = "thread.delete")))))
    }

    @Test
    fun `a turn append needs a turn id and an upsert must not have one`() {
        val refused = listOf(
            service.push(home, listOf(op(turnId = null))),
            service.push(home, listOf(op(turnId = "  "))),
            service.push(home, listOf(op(kind = SyncService.KIND_THREAD_UPSERT, turnId = "m-1"))),
        )

        assertEquals(List(refused.size) { "E_SCHEMA" }, refused.map(::code))
        assertEquals(0L, service.head(home))
    }

    @Test
    fun `a blank thread id is refused`() {
        assertEquals("E_SCHEMA", code(service.push(home, listOf(op(threadId = " ")))))
    }

    @Test
    fun `ciphertext outside the sealed bounds is refused and the bounds are accepted`() {
        val refused = listOf(
            service.push(home, listOf(op(body = ByteArray(SyncService.MIN_OP_BYTES - 1)))),
            service.push(home, listOf(op(body = ByteArray(SyncService.MAX_OP_BYTES + 1)))),
        )

        assertEquals(List(refused.size) { "E_SCHEMA" }, refused.map(::code))
        val smallest = ok(service.push(home, listOf(op(body = ByteArray(SyncService.MIN_OP_BYTES)))))
        val largest = ok(service.push(home, listOf(op(body = ByteArray(SyncService.MAX_OP_BYTES)))))
        assertEquals(listOf(1L, 2L), smallest.map { it.seq } + largest.map { it.seq })
    }

    @Test
    fun `a negative client time is refused`() {
        assertEquals("E_SCHEMA", code(service.push(home, listOf(op(clientAt = -1)))))
    }

    @Test
    fun `a replay is a duplicate ack and another turn under the same op id is a conflict`() {
        val sent = op(turnId = "m-1")
        val first = ok(service.push(home, listOf(sent))).single()
        val replay = ok(service.push(home, listOf(sent))).single()
        val conflict = service.push(home, listOf(op(opId = sent.opId, turnId = "m-2", body = ByteArray(41) { 4 })))

        assertEquals(SyncAck(sent.opId, 1, duplicate = false), first)
        assertEquals(SyncAck(sent.opId, 1, duplicate = true), replay)
        assertEquals("E_CONFLICT", code(conflict))
        assertEquals(1L, service.head(home))
    }

    @Test
    fun `pull clamps the page size to one to two hundred`() {
        repeat(3) {
            ok(service.push(home, (1..100).map { n -> op(turnId = "m-${it * 100 + n}") }))
        }
        ok(service.push(home, listOf(op(turnId = "m-301"))))

        val clamped = ok(service.pull(home, 0, limit = 1_000))
        assertEquals(200, clamped.ops.size)
        assertTrue(clamped.hasMore)
        assertEquals(301L, clamped.head)
        assertEquals(200, ok(service.pull(home, 0, limit = 0)).ops.size)
        assertEquals(1, ok(service.pull(home, 0, limit = -5)).ops.size)
        assertEquals(3, ok(service.pull(home, 0, limit = 3)).ops.size)
        assertTrue(ok(service.pull(home, 0, limit = 3)).hasMore)
        assertEquals(1, ok(service.pull(home, 300)).ops.size)
    }

    @Test
    fun `pull refuses a negative after`() {
        assertEquals("E_SCHEMA", code(service.pull(home, -1)))
    }

    @Test
    fun `pull reads only the caller's member log`() {
        ok(service.push(home, listOf(op(turnId = "m-1"), op(turnId = "m-2"))))

        val mine = ok(service.pull(home, 0))
        val theirs = ok(service.pull(other, 0))

        assertEquals(listOf(1L, 2L), mine.ops.map { it.seq })
        assertEquals(2L, mine.head)
        assertTrue(theirs.ops.isEmpty())
        assertEquals(2L, theirs.head, "the household head is shared even when the log is not")
    }

    private companion object {
        const val NOW = 1_733_000_000_000L
    }
}
