package com.hopa.backend.tasks

import com.hopa.backend.auth.DeviceIdentity
import com.hopa.backend.gateway.DeviceRegistry
import com.hopa.backend.harness.MapDirectory
import com.hopa.backend.protocol.Envelope
import java.util.UUID
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * A terminal task (done, failed, cancelled) never moves again: every relayed
 * frame is recorded, the state is untouched, and a late cancel is legible as
 * `cancel.ignored`.
 */
class TaskTerminalTest {
    private val phone = DeviceIdentity("dev-phone", "hh-1", "mem-1")
    private val pc = DeviceIdentity("dev-pc", "hh-1", "mem-1")
    private val devices = MapDirectory(mapOf("dev-phone" to phone, "dev-pc" to pc))

    private fun router(store: InMemoryTaskStore = InMemoryTaskStore()) =
        TaskRouter(store, DeviceRegistry(), devices)

    private fun create(): Envelope = Envelope(
        v = 1,
        id = UUID.randomUUID().toString(),
        type = "task.create",
        ts = 1,
        to = "dev-pc",
        body = buildJsonObject { put("goal", "open the settings app") },
    )

    private fun frame(type: String, taskId: String, body: JsonObject = JsonObject(emptyMap())) = Envelope(
        v = 1,
        id = UUID.randomUUID().toString(),
        type = type,
        ts = 2,
        to = "dev-phone",
        task = taskId,
        body = body,
    )

    private fun routeCreate(store: InMemoryTaskStore, router: TaskRouter): String =
        (router.route(phone, create()) as RouteResult.Accepted).task.id

    @Test
    fun `a cancel after done records cancel-ignored and leaves the task done`() {
        val store = InMemoryTaskStore()
        val router = router(store)
        val taskId = routeCreate(store, router)
        router.route(pc, frame("task.result", taskId, buildJsonObject { put("summary", "done") }))
        assertEquals("done", store.find(taskId, "hh-1")!!.state)

        val late = router.route(phone, frame("task.cancel", taskId))

        assertTrue(late is RouteResult.Accepted)
        assertEquals("done", store.find(taskId, "hh-1")!!.state)
        assertTrue(store.eventKinds(taskId).contains("cancel.ignored"), store.eventKinds(taskId).toString())
        assertFalse(store.eventKinds(taskId).contains("task.cancel"))
    }

    @Test
    fun `a cancel after failed records cancel-ignored and leaves the task failed`() {
        val store = InMemoryTaskStore()
        val router = router(store)
        val taskId = routeCreate(store, router)
        router.route(pc, frame("task.error", taskId))
        assertEquals("failed", store.find(taskId, "hh-1")!!.state)

        router.route(phone, frame("task.cancel", taskId))

        assertEquals("failed", store.find(taskId, "hh-1")!!.state)
        assertTrue(store.eventKinds(taskId).contains("cancel.ignored"))
        assertFalse(store.eventKinds(taskId).contains("task.cancel"))
    }

    @Test
    fun `a result after cancelled records the result and leaves the task cancelled`() {
        val store = InMemoryTaskStore()
        val router = router(store)
        val taskId = routeCreate(store, router)
        router.route(phone, frame("task.cancel", taskId))
        assertEquals("cancelled", store.find(taskId, "hh-1")!!.state)

        router.route(pc, frame("task.result", taskId, buildJsonObject { put("summary", "done") }))

        assertEquals("cancelled", store.find(taskId, "hh-1")!!.state)
        assertTrue(store.eventKinds(taskId).contains("task.result"))
    }

    @Test
    fun `an error after done records the error and leaves the task done`() {
        val store = InMemoryTaskStore()
        val router = router(store)
        val taskId = routeCreate(store, router)
        router.route(pc, frame("task.result", taskId, buildJsonObject { put("summary", "done") }))
        assertEquals("done", store.find(taskId, "hh-1")!!.state)

        router.route(pc, frame("task.error", taskId))

        assertEquals("done", store.find(taskId, "hh-1")!!.state)
        assertTrue(store.eventKinds(taskId).contains("task.error"))
    }
}
