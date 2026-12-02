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
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Three successful deliveries without an ack close the task at the fourth
 * attempt: the row is failed, one `undeliverable` event joins the three
 * `deliver` events, and the sender hears `task.error` with `E_UNDELIVERABLE`.
 */
class TaskRetryTest {
    private val phone = DeviceIdentity("dev-phone", "hh-1", "mem-1")
    private val pc = DeviceIdentity("dev-pc", "hh-1", "mem-1")
    private val devices = MapDirectory(mapOf("dev-phone" to phone, "dev-pc" to pc))

    private fun create(): Envelope = Envelope(
        v = 1,
        id = UUID.randomUUID().toString(),
        type = "task.create",
        ts = 1,
        to = "dev-pc",
        body = buildJsonObject { put("goal", "open the settings app") },
    )

    @Test
    fun `three deliveries then the fourth fails as undeliverable and tells the sender`() {
        val store = InMemoryTaskStore()
        val registry = DeviceRegistry()
        val now = 1_000_000L
        val router = TaskRouter(store, registry, devices, now = { now })
        val taskId = (router.route(phone, create()) as RouteResult.Accepted).task.id

        // Three fresh sessions each carry the frame once; none acks.
        repeat(3) {
            registry.join(DeviceRegistry.Session(pc, Channel(Channel.UNLIMITED)))
            router.deliverPending("dev-pc", "hh-1")
        }
        assertEquals(3, store.deliveryCount(taskId, "hh-1"))
        assertEquals("delivered", store.find(taskId, "hh-1")!!.state)

        // The fourth attempt must not send: the sender (online) is told instead.
        val senderFrames = Channel<String>(Channel.UNLIMITED)
        registry.join(DeviceRegistry.Session(phone, senderFrames))
        registry.join(DeviceRegistry.Session(pc, Channel(Channel.UNLIMITED)))
        router.deliverPending("dev-pc", "hh-1")

        assertEquals("failed", store.find(taskId, "hh-1")!!.state)
        assertEquals(3, store.deliveryCount(taskId, "hh-1"), "no fourth deliver event is written")
        assertEquals(3, store.eventKinds(taskId).count { it == "deliver" })
        assertEquals(1, store.eventKinds(taskId).count { it == "undeliverable" })

        val frame = senderFrames.tryReceive().getOrNull()
        assertNotNull(frame, "the online sender must hear about the undeliverable task")
        val decoded = (GatewayCodec.decode(frame!!) as DecodeResult.Ok).envelope
        assertEquals("task.error", decoded.type)
        assertEquals("E_UNDELIVERABLE", decoded.body["code"]!!.jsonPrimitive.content)
        assertEquals(taskId, decoded.task)
    }
}
