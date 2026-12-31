package com.hopa.linkhost.support

import com.hopa.backend.protocol.DecodeResult
import com.hopa.backend.protocol.GatewayCodec
import io.ktor.client.HttpClient
import io.ktor.client.plugins.websocket.WebSockets
import io.ktor.client.plugins.websocket.webSocketSession
import io.ktor.client.request.header
import io.ktor.http.HttpHeaders
import io.ktor.server.application.install
import io.ktor.server.engine.embeddedServer
import io.ktor.server.netty.Netty
import io.ktor.server.routing.routing
import io.ktor.server.websocket.webSocket
import io.ktor.websocket.CloseReason
import io.ktor.websocket.Frame
import io.ktor.websocket.close
import io.ktor.websocket.readText
import kotlinx.coroutines.launch
import java.net.ServerSocket
import java.util.concurrent.atomic.AtomicBoolean
import io.ktor.server.websocket.WebSockets as ServerWebSockets

/**
 * A WebSocket proxy in front of the real gateway. Once armed by [dropNextCreate],
 * the next `task.create` is forwarded to the backend, the backend's acceptance
 * ack is swallowed and the client socket is broken, simulating a connection that
 * dies after the frame was written.
 */
class GatewayProxy(backendWsUrl: String) : AutoCloseable {
    private val client = HttpClient { install(WebSockets) }
    private val port = ServerSocket(0).use { it.localPort }
    val wsUrl: String = "ws://127.0.0.1:$port/v1/gateway"
    private val dropArmed = AtomicBoolean(true)
    private val stopEngine: () -> Unit

    init {
        val engine = embeddedServer(Netty, port = port, host = "127.0.0.1") {
            install(ServerWebSockets)
            routing {
                webSocket("/v1/gateway") {
                    val auth = call.request.headers[HttpHeaders.Authorization]
                    val upstream = client.webSocketSession(backendWsUrl) {
                        if (auth != null) header(HttpHeaders.Authorization, auth)
                    }
                    val armed = AtomicBoolean(false)
                    val toClient = launch {
                        try {
                            for (frame in upstream.incoming) {
                                if (frame !is Frame.Text) {
                                    if (frame is Frame.Close) break
                                    continue
                                }
                                val text = frame.readText()
                                if (armed.get() && isAcceptanceAck(text)) {
                                    runCatching {
                                        close(CloseReason(CloseReason.Codes.INTERNAL_ERROR, "proxy drop"))
                                    }
                                    break
                                }
                                send(Frame.Text(text))
                            }
                        } finally {
                            runCatching { upstream.close() }
                        }
                    }
                    try {
                        for (frame in incoming) {
                            if (frame !is Frame.Text) {
                                if (frame is Frame.Close) break
                                continue
                            }
                            val text = frame.readText()
                            if (isTaskCreate(text) && dropArmed.compareAndSet(true, false)) {
                                armed.set(true)
                            }
                            upstream.send(Frame.Text(text))
                        }
                    } finally {
                        toClient.cancel()
                        runCatching { upstream.close() }
                    }
                }
            }
        }.start(wait = false)
        stopEngine = { engine.stop(100, 500) }
    }

    private fun isTaskCreate(text: String): Boolean {
        val decoded = GatewayCodec.decode(text)
        return (decoded as? DecodeResult.Ok)?.envelope?.type == "task.create"
    }

    private fun isAcceptanceAck(text: String): Boolean {
        val decoded = GatewayCodec.decode(text)
        val envelope = (decoded as? DecodeResult.Ok)?.envelope ?: return false
        return envelope.type == "task.ack" && envelope.body.containsKey("task")
    }

    override fun close() {
        stopEngine()
        runCatching { client.close() }
    }
}
