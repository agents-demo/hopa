package com.hopa.linkhost.support

import com.hopa.backend.protocol.DecodeResult
import com.hopa.backend.protocol.Envelope
import com.hopa.backend.protocol.GatewayCodec
import io.ktor.client.HttpClient
import io.ktor.client.plugins.websocket.DefaultClientWebSocketSession
import io.ktor.client.plugins.websocket.WebSockets
import io.ktor.client.plugins.websocket.webSocketSession
import io.ktor.client.request.header
import io.ktor.http.HttpHeaders
import io.ktor.websocket.Frame
import io.ktor.websocket.close
import io.ktor.websocket.readText
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.util.UUID

/** A fake phone speaking the real gateway wire format to the real backend. */
class TestPhone(
    val deviceId: String,
    private val token: String,
) : AutoCloseable {
    private val client = HttpClient { install(WebSockets) }
    private lateinit var session: DefaultClientWebSocketSession
    private val pending = mutableListOf<Envelope>()

    suspend fun connect(wsGatewayUrl: String) {
        session = client.webSocketSession(wsGatewayUrl) {
            header(HttpHeaders.Authorization, "Bearer $token")
        }
    }

    suspend fun hello(name: String = "Pixel 8") {
        send(helloFrame(name))
        expect("device.hello.ack")
    }

    private fun helloFrame(name: String): Envelope = Envelope(
        v = 1,
        id = UUID.randomUUID().toString(),
        type = "device.hello",
        ts = System.currentTimeMillis(),
        from = deviceId,
        body = buildJsonObject {
            put("platform", "android")
            put("name", name)
            put("appVersion", "test")
        },
    )

    suspend fun send(envelope: Envelope) {
        session.send(Frame.Text(GatewayCodec.encode(envelope)))
    }

    suspend fun expect(type: String, timeoutMs: Long = 5_000): Envelope {
        take(type)?.let { return it }
        return try {
            withTimeout(timeoutMs) {
                while (true) {
                    val frame = session.incoming.receive()
                    if (frame !is Frame.Text) continue
                    val decoded = GatewayCodec.decode(frame.readText())
                    if (decoded is DecodeResult.Ok) {
                        if (decoded.envelope.type == type) return@withTimeout decoded.envelope
                        pending += decoded.envelope
                    }
                }
                @Suppress("UNREACHABLE_CODE")
                error("socket closed before $type")
            }
        } catch (timeout: TimeoutCancellationException) {
            throw AssertionError("no $type frame within $timeoutMs ms", timeout)
        }
    }

    suspend fun expectNothing(type: String, withinMs: Long = 300) {
        try {
            expect(type, withinMs)
        } catch (_: AssertionError) {
            return
        }
        throw AssertionError("expected no $type frame")
    }

    private fun take(type: String): Envelope? {
        val index = pending.indexOfFirst { it.type == type }
        if (index < 0) return null
        return pending.removeAt(index)
    }

    fun reply(task: Envelope, type: String, body: JsonObject): Envelope = Envelope(
        v = 1,
        id = UUID.randomUUID().toString(),
        type = type,
        ts = System.currentTimeMillis(),
        trace = task.trace,
        from = deviceId,
        to = task.from,
        task = task.task,
        body = body,
    )

    override fun close() {
        runCatching { client.close() }
    }
}
