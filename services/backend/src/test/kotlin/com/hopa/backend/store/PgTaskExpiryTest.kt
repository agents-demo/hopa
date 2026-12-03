package com.hopa.backend.store

import com.hopa.backend.harness.PostgresHarness
import com.hopa.backend.harness.newDevice
import com.hopa.backend.harness.newGroup
import com.hopa.backend.harness.seedGroup
import com.hopa.backend.tasks.TaskRecord
import java.util.UUID
import java.util.concurrent.atomic.AtomicLong
import kotlinx.serialization.json.JsonObject
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** The row update and its `expired` event commit together, scoped by RLS. */
class PgTaskExpiryTest {
    private val db = PostgresHarness.appDatabase()
    private val clock = AtomicLong(1_763_212_800_000)
    private val store = PgTaskStore(db, clock::get)

    private fun task(
        group: String,
        member: String,
        device: String,
        deadlineAt: Long,
        state: String = "queued",
    ) = TaskRecord(
        id = UUID.randomUUID().toString(),
        groupId = group,
        memberId = member,
        from = device,
        to = device,
        messageId = UUID.randomUUID().toString(),
        trace = "a".repeat(32),
        ts = clock.get(),
        body = JsonObject(emptyMap()),
        state = state,
        deadlineAt = deadlineAt,
    )

    private fun eventCount(taskId: String, group: String, kind: String): Int =
        db.tenant(group) { connection ->
            connection.prepareStatement(
                "select count(*) from task_events where task_id = ?::uuid and kind = ?",
            ).use {
                it.setString(1, taskId)
                it.setString(2, kind)
                it.executeQuery().use { rows -> rows.next(); rows.getInt(1) }
            }
        }

    @Test
    fun `a past-deadline row and its expired event land together and another group is untouched`() {
        val home = newGroup()
        val other = newGroup()
        val homeDevice = newDevice()
        val otherDevice = newDevice()
        val homeMember = UUID.randomUUID().toString()
        val otherMember = UUID.randomUUID().toString()
        seedGroup(db, home, homeDevice, homeMember)
        seedGroup(db, other, otherDevice, otherMember)

        val now = clock.get()
        val expired = task(home, homeMember, homeDevice, now - 1)
        val live = task(home, homeMember, homeDevice, now + 600_000)
        val otherExpired = task(other, otherMember, otherDevice, now - 1)
        assertTrue(store.remember(home, expired.messageId, expired))
        assertTrue(store.remember(home, live.messageId, live))
        assertTrue(store.remember(other, otherExpired.messageId, otherExpired))

        val closed = store.expireDue(home, now)

        assertEquals(listOf(expired.id), closed.map { it.id })
        assertEquals("failed", closed.single().state)
        assertEquals("failed", store.find(expired.id, home)!!.state)
        assertEquals(1, eventCount(expired.id, home, "expired"))

        // The live row in the same group and the stale row in another
        // group are both untouched.
        assertEquals("queued", store.find(live.id, home)!!.state)
        assertEquals("queued", store.find(otherExpired.id, other)!!.state)
        assertEquals(0, eventCount(otherExpired.id, other, "expired"))
    }
}
