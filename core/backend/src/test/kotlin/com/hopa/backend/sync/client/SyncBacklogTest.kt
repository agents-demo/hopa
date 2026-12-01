package com.hopa.backend.sync.client

import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Test

class SyncBacklogTest {
    private fun turn(opId: String, threadId: String, at: Long): SyncDraft = SyncDraft(
        opId = opId,
        kind = SyncKind.TURN_APPEND,
        threadId = threadId,
        turnId = opId,
        payload = buildJsonObject {
            put("role", "user")
            put("text", "text-$opId")
            put("at", at)
        },
        clientAt = at,
    )

    @Test
    fun `turns are ordered by at and tie broken by turn id`() {
        val late = turn("m-b", "c-1", 5)
        val early = turn("m-c", "c-1", 3)
        val sameTime = turn("m-a", "c-1", 5)

        val ordered = SyncBacklog.orderTurns(listOf(late, early, sameTime))

        assertEquals(listOf("m-c", "m-a", "m-b"), ordered.map { it.turnId })
    }

    @Test
    fun `turns stay grouped per thread`() {
        val secondThread = turn("m-9", "c-2", 1)
        val firstThreadLate = turn("m-2", "c-1", 20)
        val firstThreadEarly = turn("m-1", "c-1", 10)

        val ordered = SyncBacklog.orderTurns(listOf(secondThread, firstThreadLate, firstThreadEarly))

        assertEquals(
            listOf("c-1" to "m-1", "c-1" to "m-2", "c-2" to "m-9"),
            ordered.map { it.threadId to it.turnId },
        )
    }

    @Test
    fun `a title op id names the thread, its revision and the device`() {
        assertEquals("c-1:1733000000000:phone", SyncBacklog.titleOpId("c-1", 1733000000000, "phone"))
    }

    @Test
    fun `a rename back to an earlier title gets a new id`() {
        // A→B→A: the third edit has a newer revision, so the server cannot
        // dedupe it against the first push.
        assertNotEquals(
            SyncBacklog.titleOpId("c-1", 1733000000000, "phone"),
            SyncBacklog.titleOpId("c-1", 1733000000002, "phone"),
        )
    }

    @Test
    fun `two devices renaming in the same millisecond get different ids`() {
        assertNotEquals(
            SyncBacklog.titleOpId("c-1", 1733000000000, "phone"),
            SyncBacklog.titleOpId("c-1", 1733000000000, "laptop"),
        )
    }

    @Test
    fun `a tombstone id is keyed by the deletion time`() {
        assertEquals("c-1:deleted:99:phone", SyncBacklog.tombstoneOpId("c-1", 99, "phone"))
        assertNotEquals(
            SyncBacklog.tombstoneOpId("c-1", 99, "phone"),
            SyncBacklog.tombstoneOpId("c-1", 100, "phone"),
        )
    }
}
