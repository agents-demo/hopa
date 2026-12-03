package com.hopa.backend.store

import com.hopa.backend.harness.PostgresHarness
import com.hopa.backend.harness.newDevice
import com.hopa.backend.harness.newGroup
import com.hopa.backend.harness.seedGroup
import java.util.UUID
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class QueueDepthTest {
    private val db = PostgresHarness.appDatabase()

    private fun seedTask(group: String, device: String, member: String, deadline: String) {
        db.tenant(group) { connection ->
            connection.prepareStatement(
                """
                insert into tasks(id, group_id, member_id, from_device, to_device,
                                  message_id, state, trace_id, body, deadline_at)
                values (gen_random_uuid(), ?::uuid, ?::uuid, ?::uuid, ?::uuid,
                        gen_random_uuid(), 'queued', ?, '{}', $deadline)
                """.trimIndent(),
            ).use {
                it.setString(1, group)
                it.setString(2, member)
                it.setString(3, device)
                it.setString(4, device)
                it.setString(5, "a".repeat(32))
                it.executeUpdate()
            }
        }
    }

    @Test
    fun `queue depth counts only tasks that can still be delivered`() {
        val group = newGroup()
        val device = newDevice()
        val member = UUID.randomUUID().toString()
        seedGroup(db, group, device, member)
        seedTask(group, device, member, "now() + interval '5 minutes'")
        seedTask(group, device, member, "now() - interval '1 minute'")

        assertEquals(1, PostgresProbe(db).queueDepth(group))
    }
}
