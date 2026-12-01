package com.hopa.backend.board

import com.hopa.backend.auth.DeviceIdentity
import java.util.Collections
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * What every [BoardStore] must do, run against Postgres and in memory alike.
 * A subclass supplies the store and seeds households with real devices.
 */
abstract class BoardStoreContract {
    protected abstract val store: BoardStore

    /** A store over the same data, as after a reconnect or a server restart. */
    protected abstract fun reopened(): BoardStore

    /** A new household with [devices] devices, each of its own member. */
    protected abstract fun household(devices: Int): List<DeviceIdentity>

    /** Replaces the permissions of [device]'s member, as `PUT /v1/members/{id}/permissions` does. */
    protected abstract fun setPermissions(device: DeviceIdentity, permissions: Set<String>)

    private fun op(
        device: DeviceIdentity,
        scope: String = BoardScopes.SHARED,
        opId: String = UUID.randomUUID().toString(),
        body: ByteArray = ByteArray(40) { 7 },
        keyEpoch: Int = 0,
    ) = NewBoardOp(opId, scope, device.deviceId, device.memberId, keyEpoch, body)

    private fun inParallel(threads: Int, tasks: List<() -> Unit>) {
        val start = CountDownLatch(1)
        val pool = Executors.newFixedThreadPool(threads)
        val futures = tasks.map { task ->
            pool.submit {
                start.await()
                task()
            }
        }
        start.countDown()
        pool.shutdown()
        assertTrue(pool.awaitTermination(120, TimeUnit.SECONDS))
        futures.forEach { it.get() }
    }

    @Test
    fun `200 concurrent appends from 4 devices get seqs 1 to 200 with no gap or duplicate`() {
        val devices = household(4)
        val household = devices.first().householdId
        val seqs = Collections.synchronizedList(mutableListOf<Long>())

        inParallel(
            4,
            devices.mapIndexed { index, device ->
                {
                    repeat(50) { n ->
                        val scope = if ((index + n) % 3 == 0) BoardScopes.PRIVATE else BoardScopes.SHARED
                        val outcome = store.append(household, op(device, scope))
                        seqs += (outcome as AppendOutcome.Stored).seq
                    }
                }
            },
        )

        assertEquals((1L..200L).toList(), seqs.sorted())
        val stored = store.opsAfter(household, BoardScopes.SHARED, 0, 500) +
            store.opsAfter(household, BoardScopes.PRIVATE, 0, 500)
        assertEquals((1L..200L).toList(), stored.map { it.seq }.sorted())
    }

    @Test
    fun `each household counts its own seqs`() {
        val home = household(1).single()
        val other = household(1).single()

        store.append(home.householdId, op(home))
        store.append(home.householdId, op(home))

        assertEquals(AppendOutcome.Stored(1, duplicate = false), store.append(other.householdId, op(other)))
        assertEquals(AppendOutcome.Stored(3, duplicate = false), store.append(home.householdId, op(home)))
    }

    @Test
    fun `the same op id body and scope returns the stored seq as a duplicate and writes nothing`() {
        val device = household(1).single()
        val household = device.householdId
        val sent = op(device)
        store.append(household, op(device))

        val stored = store.append(household, sent)
        val again = store.append(household, op(device, opId = sent.opId, body = sent.body.copyOf()))

        assertEquals(AppendOutcome.Stored(2, duplicate = false), stored)
        assertEquals(AppendOutcome.Stored(2, duplicate = true), again)
        assertEquals(2, store.opsAfter(household, BoardScopes.SHARED, 0, 500).size)
        // A duplicate burns no seq.
        assertEquals(AppendOutcome.Stored(3, duplicate = false), store.append(household, op(device)))
    }

    @Test
    fun `a replay after a reconnect is a duplicate`() {
        val device = household(1).single()
        val household = device.householdId
        val sent = op(device)
        store.append(household, sent)

        val replay = reopened().append(household, sent)

        assertEquals(AppendOutcome.Stored(1, duplicate = true), replay)
        assertEquals(1, reopened().opsAfter(household, BoardScopes.SHARED, 0, 500).size)
    }

    @Test
    fun `the same op id with another body or scope is a conflict and burns no seq`() {
        val device = household(1).single()
        val household = device.householdId
        val sent = op(device)
        store.append(household, sent)

        val otherBody = store.append(household, op(device, opId = sent.opId, body = ByteArray(40) { 8 }))
        val otherScope = store.append(household, op(device, scope = BoardScopes.PRIVATE, opId = sent.opId))

        assertEquals(AppendOutcome.Conflict, otherBody)
        assertEquals(AppendOutcome.Conflict, otherScope)
        assertEquals(1, store.opsAfter(household, BoardScopes.SHARED, 0, 500).size)
        assertEquals(0, store.opsAfter(household, BoardScopes.PRIVATE, 0, 500).size)
        assertEquals(AppendOutcome.Stored(2, duplicate = false), store.append(household, op(device)))
    }

    @Test
    fun `concurrent replays of one op store it once`() {
        val devices = household(4)
        val household = devices.first().householdId
        val sent = op(devices.first())
        val outcomes = Collections.synchronizedList(mutableListOf<AppendOutcome>())

        inParallel(4, List(8) { { outcomes += store.append(household, sent) } })

        assertEquals(8, outcomes.size)
        assertEquals(1, outcomes.count { it == AppendOutcome.Stored(1, duplicate = false) })
        assertEquals(7, outcomes.count { it == AppendOutcome.Stored(1, duplicate = true) })
        assertEquals(AppendOutcome.Stored(2, duplicate = false), store.append(household, op(devices[1])))
    }

    @Test
    fun `an op keeps its attested actor epoch and ciphertext`() {
        val device = household(1).single()
        val sent = op(device, scope = BoardScopes.PRIVATE, keyEpoch = 3, body = ByteArray(64) { it.toByte() })
        store.append(device.householdId, sent)

        val read = store.opsAfter(device.householdId, BoardScopes.PRIVATE, 0, 10).single()

        assertEquals(1L, read.seq)
        assertEquals(sent.opId, read.opId)
        assertEquals(device.deviceId, read.fromDevice)
        assertEquals(device.memberId, read.memberId)
        assertEquals(3, read.keyEpoch)
        assertTrue(sent.body.contentEquals(read.body))
    }

    @Test
    fun `ops after a seq come in order one scope at a time up to the limit`() {
        val device = household(1).single()
        val household = device.householdId
        repeat(10) { n ->
            store.append(household, op(device, if (n % 2 == 0) BoardScopes.SHARED else BoardScopes.PRIVATE))
        }

        val group = store.opsAfter(household, BoardScopes.SHARED, 3, 2)

        assertEquals(listOf(5L, 7L), group.map { it.seq })
        assertEquals(mapOf(BoardScopes.SHARED to 9L, BoardScopes.PRIVATE to 10L), store.head(household))
        assertEquals(emptyMap<String, Long>(), store.head(household(1).single().householdId))
    }

    @Test
    fun `a cursor is upserted per device and scope`() {
        val (first, second) = household(2)
        val household = first.householdId

        store.putCursor(household, first.deviceId, BoardScopes.SHARED, 4)
        store.putCursor(household, first.deviceId, BoardScopes.SHARED, 9)
        store.putCursor(household, first.deviceId, BoardScopes.PRIVATE, 2)
        store.putCursor(household, second.deviceId, BoardScopes.SHARED, 1)

        assertEquals(
            mapOf(BoardScopes.SHARED to 9L, BoardScopes.PRIVATE to 2L),
            store.cursors(household, first.deviceId),
        )
        assertEquals(mapOf(BoardScopes.SHARED to 1L), store.cursors(household, second.deviceId))
    }

    @Test
    fun `a device holds a scope only at the current epoch`() {
        val (holder, other, cai) = household(3)
        val household = holder.householdId
        assertNull(store.heldEpoch(household, holder.deviceId, BoardScopes.PRIVATE))

        store.putWrap(household, BoardScopes.PRIVATE, 0, holder.deviceId, ByteArray(60), null)
        store.putWrap(household, BoardScopes.PRIVATE, 0, other.deviceId, ByteArray(60), holder.deviceId)
        assertEquals(0, store.heldEpoch(household, holder.deviceId, BoardScopes.PRIVATE))
        assertEquals(0, store.heldEpoch(household, other.deviceId, BoardScopes.PRIVATE))
        assertNull(store.heldEpoch(household, cai.deviceId, BoardScopes.PRIVATE))

        store.putWrap(household, BoardScopes.PRIVATE, 1, other.deviceId, ByteArray(60), null)
        assertNull(store.heldEpoch(household, holder.deviceId, BoardScopes.PRIVATE))
        assertEquals(1, store.heldEpoch(household, other.deviceId, BoardScopes.PRIVATE))
    }

    @Test
    fun `every op keeps its author's permissions from when it was appended`() {
        val (author, other) = household(2)
        val household = author.householdId
        setPermissions(author, setOf("group.manage", "board.private"))
        setPermissions(other, emptySet())
        store.append(household, op(author))
        store.append(household, op(other))

        setPermissions(author, emptySet())
        store.append(household, op(author))

        assertEquals(
            listOf(listOf("board.private", "group.manage"), emptyList(), emptyList()),
            store.opsAfter(household, BoardScopes.SHARED, 0, 10).map { it.actorPermissions },
        )
    }
}
