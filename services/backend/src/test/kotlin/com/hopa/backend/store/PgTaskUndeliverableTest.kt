package com.hopa.backend.store

import com.hopa.backend.harness.PostgresHarness
import com.hopa.backend.harness.newDevice
import com.hopa.backend.harness.newHousehold
import com.hopa.backend.harness.seedHousehold
import com.hopa.backend.tasks.TaskRecord
import java.util.UUID
import java.util.concurrent.atomic.AtomicLong
import kotlinx.serialization.json.JsonObject
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** The row update and its `undeliverable` event commit together, scoped by RLS. */
class PgTaskUndeliverableTest {
    private val db = PostgresHarness.appDatabase()
    private val clock = AtomicLong(1_763_212_800_000)
    private val store = PgTaskStore(db, clock::get)

    private fun task(
        household: String,
        member: String,
        device: String,
        state: String = "delivered",
    ) = TaskRecord(
        id = UUID.randomUUID().toString(),
        householdId = household,
        memberId = member,
        from = device,
        to = device,
        messageId = UUID.randomUUID().toString(),
        trace = "a".repeat(32),
        ts = clock.get(),
        body = JsonObject(emptyMap()),
        state = state,
        deadlineAt = clock.get() + 600_000,
    )

    private fun eventCount(taskId: String, household: String, kind: String): Int =
        db.tenant(household) { connection ->
            connection.prepareStatement(
                "select count(*) from task_events where task_id = ?::uuid and kind = ?",
            ).use {
                it.setString(1, taskId)
                it.setString(2, kind)
                it.executeQuery().use { rows -> rows.next(); rows.getInt(1) }
            }
        }

    @Test
    fun `a retry-exhausted row and its undeliverable event land together and another household is untouched`() {
        val home = newHousehold()
        val other = newHousehold()
        val homeDevice = newDevice()
        val otherDevice = newDevice()
        val homeMember = UUID.randomUUID().toString()
        val otherMember = UUID.randomUUID().toString()
        seedHousehold(db, home, homeDevice, homeMember)
        seedHousehold(db, other, otherDevice, otherMember)

        val exhausted = task(home, homeMember, homeDevice)
        val otherExhausted = task(other, otherMember, otherDevice)
        assertTrue(store.remember(home, exhausted.messageId, exhausted))
        assertTrue(store.remember(other, otherExhausted.messageId, otherExhausted))

        val failed = store.failUndeliverable(exhausted.id, home, clock.get())

        assertEquals(exhausted.id, failed!!.id)
        assertEquals("failed", failed.state)
        assertEquals("failed", store.find(exhausted.id, home)!!.state)
        assertEquals(1, eventCount(exhausted.id, home, "undeliverable"))
        assertEquals(0, eventCount(exhausted.id, home, "expired"))

        // Another household's exhausted row is untouched.
        assertEquals("delivered", store.find(otherExhausted.id, other)!!.state)
        assertEquals(0, eventCount(otherExhausted.id, other, "undeliverable"))
    }

    @Test
    fun `an already-terminal task is not failed again`() {
        val home = newHousehold()
        val device = newDevice()
        val member = UUID.randomUUID().toString()
        seedHousehold(db, home, device, member)
        val done = task(home, member, device, state = "done")
        assertTrue(store.remember(home, done.messageId, done))

        assertNull(store.failUndeliverable(done.id, home, clock.get()))
        assertEquals("done", store.find(done.id, home)!!.state)
        assertEquals(0, eventCount(done.id, home, "undeliverable"))
    }
}
