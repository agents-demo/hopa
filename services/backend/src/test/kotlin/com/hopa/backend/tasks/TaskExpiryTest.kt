package com.hopa.backend.tasks

import com.hopa.backend.auth.DeviceIdentity
import com.hopa.backend.gateway.DeviceRegistry
import com.hopa.backend.harness.MapDirectory
import com.hopa.backend.protocol.DecodeResult
import com.hopa.backend.protocol.Envelope
import com.hopa.backend.protocol.GatewayCodec
import java.util.UUID
import kotlinx.coroutines.channels.Channel
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** A task past its deadline closes to failed and its sender is told, on hello. */
class TaskExpiryTest {
    private val phone = DeviceIdentity("dev-phone", "hh-1", "mem-1")
    private val pc = DeviceIdentity("dev-pc", "hh-1", "mem-1")
    private val devices = MapDirectory(mapOf("dev-phone" to phone, "dev-pc" to pc))
    private val deadlineMs = 10 * 60 * 1000L

    private fun create(): Envelope = Envelope(
        v = 1,
        id = UUID.randomUUID().toString(),
        type = "task.create",
        ts = 1,
        to = "dev-pc",
        body = buildJsonObject { put("goal", "open the settings app") },
    )

    @Test
    fun `a task past its deadline closes to failed with an expired event`() {
        val store = InMemoryTaskStore()
        var now = 1_000_000L
        val router = TaskRouter(store, DeviceRegistry(), devices, now = { now })
        val taskId = (router.route(phone, create()) as RouteResult.Accepted).task.id

        now += deadlineMs + 1
        router.expireDue("hh-1")

        assertEquals("failed", store.find(taskId, "hh-1")!!.state)
        assertTrue(store.eventKinds(taskId).contains("expired"), store.eventKinds(taskId).toString())
    }

    @Test
    fun `a live task is untouched by expiry`() {
        val store = InMemoryTaskStore()
        var now = 1_000_000L
        val router = TaskRouter(store, DeviceRegistry(), devices, now = { now })
        val taskId = (router.route(phone, create()) as RouteResult.Accepted).task.id

        router.expireDue("hh-1")

        assertEquals("queued", store.find(taskId, "hh-1")!!.state)
        assertFalse(store.eventKinds(taskId).contains("expired"))
    }

    @Test
    fun `an online sender receives task error E_DEADLINE for an expired task`() {
        val store = InMemoryTaskStore()
        val registry = DeviceRegistry()
        val frames = Channel<String>(Channel.UNLIMITED)
        registry.join(DeviceRegistry.Session(phone, frames))
        var now = 1_000_000L
        val router = TaskRouter(store, registry, devices, now = { now })
        val taskId = (router.route(phone, create()) as RouteResult.Accepted).task.id

        now += deadlineMs + 1
        router.expireDue("hh-1")

        assertEquals("failed", store.find(taskId, "hh-1")!!.state)
        val frame = frames.tryReceive().getOrNull()
        assertNotNull(frame, "the online sender must hear about the expiry")
        val decoded = (GatewayCodec.decode(frame!!) as DecodeResult.Ok).envelope
        assertEquals("task.error", decoded.type)
        assertEquals("E_DEADLINE", decoded.body["code"]!!.jsonPrimitive.content)
        assertEquals(taskId, decoded.task)
    }
}
