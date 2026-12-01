package com.hopa.backend.sync

import com.hopa.backend.auth.DeviceIdentity
import java.util.UUID
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

/**
 * What every [SyncStore] must do, run against Postgres. A subclass supplies the
 * store and seeds households with real devices.
 */
abstract class SyncStoreContract {
    protected abstract val store: SyncStore

    /** A store over the same data, as after a reconnect or a server restart. */
    protected abstract fun reopened(): SyncStore

    /** A new household with [devices] devices, each of its own member. */
    protected abstract fun household(devices: Int): List<DeviceIdentity>

    private fun op(
        kind: String = SyncService.KIND_TURN_APPEND,
        threadId: String = "c-1",
        turnId: String? = "m-" + UUID.randomUUID(),
        opId: String = UUID.randomUUID().toString(),
        body: ByteArray = ByteArray(40) { 5 },
        clientAt: Long = 1_733_000_000_000L,
    ) = NewSyncOp(opId, kind, threadId, turnId, body, clientAt)

    private fun append(device: DeviceIdentity, op: NewSyncOp = op()): SyncAck =
        store.append(device.householdId, device.memberId, device.deviceId, op)

    @Test
    fun `appends get consecutive seqs and the head follows them`() {
        val device = household(1).single()

        val first = append(device)
        val second = append(device)
        val third = append(device)

        assertEquals(listOf(1L, 2L, 3L), listOf(first.seq, second.seq, third.seq))
        assertEquals(3L, store.head(device.householdId))
    }

    @Test
    fun `each household counts its own seqs and a fresh one is at zero`() {
        val home = household(1).single()
        val other = household(1).single()
        assertEquals(0L, store.head(home.householdId))

        append(home)
        append(home)
        val elsewhere = append(other)
        val again = append(home)

        assertEquals(1L, elsewhere.seq)
        assertEquals(3L, again.seq)
        assertEquals(3L, store.head(home.householdId))
        assertEquals(1L, store.head(other.householdId))
    }

    @Test
    fun `the same op id with the same body is a duplicate and burns no seq`() {
        val device = household(1).single()
        val sent = op()
        append(device, sent)

        val again = reopened().append(device.householdId, device.memberId, device.deviceId, sent)

        assertEquals(SyncAck(sent.opId, 1, duplicate = true), again)
        assertEquals(1L, store.head(device.householdId))
        assertEquals(1, store.opsAfter(device.householdId, device.memberId, 0, 500).size)
        assertEquals(2L, append(device).seq)
    }

    @Test
    fun `the same op id naming the same op is a duplicate even with a resealed body`() {
        val device = household(1).single()
        val sent = op(opId = "op-reseal", threadId = "c-1", turnId = "m-1", body = ByteArray(40) { 5 })
        append(device, sent)

        // The client reseals every op with a fresh IV on each pass, so the
        // bytes differ while the op it names does not.
        val resealed = op(opId = "op-reseal", threadId = "c-1", turnId = "m-1", body = ByteArray(40) { 6 })
        val again = reopened().append(device.householdId, device.memberId, device.deviceId, resealed)

        assertEquals(SyncAck("op-reseal", 1, duplicate = true), again)
        assertEquals(1L, store.head(device.householdId))
        val stored = store.opsAfter(device.householdId, device.memberId, 0, 500)
        assertEquals(1, stored.size, "the stored op is kept once")
        assertTrue(sent.body.contentEquals(stored.single().body), "the first body is the stored one")
        assertEquals(2L, append(device).seq)
    }

    @Test
    fun `the same op id with another turn is a conflict and burns no seq`() {
        val device = household(1).single()
        val sent = op(opId = "op-turn", threadId = "c-1", turnId = "m-1")
        append(device, sent)

        assertThrows<SyncConflict> {
            append(device, op(opId = "op-turn", threadId = "c-1", turnId = "m-2"))
        }
        assertEquals(1L, store.head(device.householdId))
        assertEquals(2L, append(device).seq)
    }

    @Test
    fun `the same op id with another kind is a conflict and burns no seq`() {
        val device = household(1).single()
        val sent = op(opId = "op-kind", threadId = "c-1", turnId = "m-1")
        append(device, sent)

        assertThrows<SyncConflict> {
            append(
                device,
                op(opId = "op-kind", kind = SyncService.KIND_THREAD_UPSERT, threadId = "c-1", turnId = null),
            )
        }
        assertEquals(1L, store.head(device.householdId))
        assertEquals(2L, append(device).seq)
    }

    @Test
    fun `a turn is stored once per thread whatever its op id`() {
        val device = household(1).single()
        append(device, op(threadId = "c-1", turnId = "m-1"))

        assertThrows<SyncConflict> {
            append(device, op(threadId = "c-1", turnId = "m-1"))
        }
        assertEquals(1L, store.head(device.householdId))
        // An upsert of the same thread supersedes; only turns are unique.
        val upsert = op(kind = SyncService.KIND_THREAD_UPSERT, threadId = "c-1", turnId = null)
        assertEquals(2L, append(device, upsert).seq)
        assertEquals(3L, append(device, op(threadId = "c-2", turnId = "m-1")).seq)
        assertEquals(4L, append(device, op(threadId = "c-1", turnId = "m-2")).seq)
    }

    @Test
    fun `two members of one household may each store the same turn`() {
        val (ana, ben) = household(2)

        assertEquals(1L, append(ana, op(threadId = "c-1", turnId = "m-1")).seq)
        assertEquals(2L, append(ben, op(threadId = "c-1", turnId = "m-1")).seq)
        assertEquals(2L, store.head(ana.householdId), "the household seq is shared")
    }

    @Test
    fun `ops after a seq are this member's in order and up to the limit`() {
        val (ana, ben) = household(2)
        repeat(3) { append(ana) }
        append(ben)

        val mine = store.opsAfter(ana.householdId, ana.memberId, 0, 500)
        val theirs = store.opsAfter(ben.householdId, ben.memberId, 0, 500)
        val page = store.opsAfter(ana.householdId, ana.memberId, 1, 1)

        assertEquals(listOf(1L, 2L, 3L), mine.map { it.seq })
        assertEquals(listOf(4L), theirs.map { it.seq })
        assertEquals(listOf(2L), page.map { it.seq })
        assertEquals(4L, store.head(ana.householdId))
    }

    @Test
    fun `an op keeps the attested actor and the body verbatim`() {
        val device = household(1).single()
        val body = ByteArray(64) { it.toByte() }
        val sent = op(opId = "op-1", threadId = "c-9", turnId = "m-9", body = body, clientAt = 1_700_000_000_123L)
        append(device, sent)

        val read = store.opsAfter(device.householdId, device.memberId, 0, 10).single()

        assertEquals(1L, read.seq)
        assertEquals("op-1", read.opId)
        assertEquals(SyncService.KIND_TURN_APPEND, read.kind)
        assertEquals("c-9", read.threadId)
        assertEquals("m-9", read.turnId)
        assertEquals(device.deviceId, read.fromDevice)
        assertEquals(device.memberId, read.memberId)
        assertEquals(sent.clientAt, read.clientAt)
        assertTrue(body.contentEquals(read.body))
    }

    @Test
    fun `a batch is acked in order and a replay is all duplicates`() {
        val device = household(1).single()
        val sent = listOf(op(turnId = "m-1"), op(turnId = "m-2"))

        val acks = store.appendBatch(device.householdId, device.memberId, device.deviceId, sent)
        val replay = store.appendBatch(device.householdId, device.memberId, device.deviceId, sent)

        assertEquals(listOf(1L, 2L), acks.map { it.seq })
        assertTrue(acks.none { it.duplicate })
        assertEquals(listOf(1L, 2L), replay.map { it.seq })
        assertTrue(replay.all { it.duplicate })
        assertEquals(2L, store.head(device.householdId))
    }

    @Test
    fun `a batch over the cap or outside the body bounds writes nothing`() {
        val device = household(1).single()
        val tooMany = (1..SyncService.MAX_OPS_PER_PUSH + 1).map { op(turnId = "m-$it") }

        assertThrows<IllegalArgumentException> {
            store.appendBatch(device.householdId, device.memberId, device.deviceId, tooMany)
        }
        assertThrows<IllegalArgumentException> {
            store.appendBatch(
                device.householdId,
                device.memberId,
                device.deviceId,
                listOf(op(body = ByteArray(SyncService.MIN_OP_BYTES - 1))),
            )
        }
        assertEquals(0L, store.head(device.householdId))
        val accepted = store.appendBatch(device.householdId, device.memberId, device.deviceId, listOf(op(), op()))
        assertEquals(2L, accepted.last().seq)
    }
}
