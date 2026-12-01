package com.hopa.backend.sync

import com.hopa.backend.ServerConfig
import com.hopa.backend.auth.DeviceIdentity
import com.hopa.backend.board.BoardFrames.online
import com.hopa.backend.harness.MapAuth
import com.hopa.backend.harness.bodyString
import com.hopa.backend.module
import com.hopa.backend.protocol.Envelope
import com.hopa.backend.trace.TraceRecorder
import io.ktor.client.HttpClient
import io.ktor.client.plugins.websocket.WebSockets
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.server.testing.testApplication
import java.util.Base64
import java.util.UUID
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/**
 * `sync.changed` after a push (M2): the sender's other devices of the same
 * household **and member** hear that a seq exists, once per push, and nobody
 * else does. The push goes through the real HTTP route; the peers are real
 * gateway sockets.
 */
class SyncGatewayTest {
    private val householdId = UUID.randomUUID().toString()
    private val memberId = UUID.randomUUID().toString()
    private val siblingId = UUID.randomUUID().toString()

    private fun device(member: String = memberId) =
        DeviceIdentity(UUID.randomUUID().toString(), householdId, member)

    private fun config(group: List<DeviceIdentity>, traces: TraceRecorder = TraceRecorder.None) = ServerConfig(
        version = "0.1.0",
        auth = MapAuth(group.associateBy { "tok-${it.deviceId}" }),
        syncStore = InMemorySyncStore(clock = { CLIENT_AT }),
        traces = traces,
    )

    private fun op(turnId: String = "m-" + UUID.randomUUID()): JsonObject = buildJsonObject {
        put("opId", UUID.randomUUID().toString())
        put("kind", SyncService.KIND_TURN_APPEND)
        put("threadId", "c-1")
        put("turnId", turnId)
        put("ct", Base64.getEncoder().encodeToString(ByteArray(40) { 7 }))
        put("clientAt", CLIENT_AT)
    }

    private suspend fun HttpClient.push(sender: DeviceIdentity, vararg ops: JsonObject): HttpResponse =
        post("/v1/sync/ops") {
            header("Authorization", "Bearer tok-${sender.deviceId}")
            contentType(ContentType.Application.Json)
            setBody(buildJsonObject { put("ops", JsonArray(ops.toList())) }.toString())
        }

    @Test
    fun `the sender gets no frame and the peer of the same member gets one sync changed`() = testApplication {
        val (ana, ben) = listOf(device(), device())
        val traces = RecordingTraces()
        application { module(config(listOf(ana, ben), traces)) }
        val http = createClient { install(WebSockets) }
        val anaSocket = online(http, ana.deviceId)
        val benSocket = online(http, ben.deviceId)

        assertEquals(HttpStatusCode.OK, client.push(ana, op()).status)

        val changed = benSocket.expect("sync.changed")
        assertEquals("1", changed.bodyString("seq"))
        assertEquals(ben.deviceId, changed.to)
        anaSocket.expectNothing("sync.changed")
        assertEquals(1, traces.operations.count { it == "sync.fanout" })
    }

    @Test
    fun `a device of another member in the same household gets no frame`() = testApplication {
        val ana = device()
        val ben = device()
        val cai = device(siblingId)
        application { module(config(listOf(ana, ben, cai))) }
        val http = createClient { install(WebSockets) }
        online(http, ana.deviceId)
        val benSocket = online(http, ben.deviceId)
        val caiSocket = online(http, cai.deviceId)

        assertEquals(HttpStatusCode.OK, client.push(ana, op()).status)

        assertEquals("1", benSocket.expect("sync.changed").bodyString("seq"))
        caiSocket.expectNothing("sync.changed")
    }

    @Test
    fun `a duplicate-only push sends no frame`() = testApplication {
        val (ana, ben) = listOf(device(), device())
        application { module(config(listOf(ana, ben))) }
        val http = createClient { install(WebSockets) }
        online(http, ana.deviceId)
        val benSocket = online(http, ben.deviceId)
        val first = op()

        client.push(ana, first)
        assertEquals("1", benSocket.expect("sync.changed").bodyString("seq"))

        assertEquals(HttpStatusCode.OK, client.push(ana, first).status)
        benSocket.expectNothing("sync.changed")

        // The socket is still usable and a genuinely new op still tells the peer.
        client.push(ana, op())
        assertEquals("2", benSocket.expect("sync.changed").bodyString("seq"))
    }

    @Test
    fun `a batch of three new ops sends exactly one frame with the highest seq`() = testApplication {
        val (ana, ben) = listOf(device(), device())
        application { module(config(listOf(ana, ben))) }
        val http = createClient { install(WebSockets) }
        online(http, ana.deviceId)
        val benSocket = online(http, ben.deviceId)

        assertEquals(HttpStatusCode.OK, client.push(ana, op(), op(), op()).status)

        assertEquals("3", benSocket.expect("sync.changed").bodyString("seq"))
        benSocket.expectNothing("sync.changed")
    }

    @Test
    fun `an offline peer costs nothing and the sender still gets no frame`() = testApplication {
        val (ana, ben) = listOf(device(), device())
        application { module(config(listOf(ana, ben))) }
        val http = createClient { install(WebSockets) }
        val anaSocket = online(http, ana.deviceId)

        assertEquals(HttpStatusCode.OK, client.push(ana, op()).status)

        anaSocket.expectNothing("sync.changed")
    }

    @Test
    fun `a device cannot spoof a sync changed frame`() = testApplication {
        val (ana, ben) = listOf(device(), device())
        application { module(config(listOf(ana, ben))) }
        val http = createClient { install(WebSockets) }
        val anaSocket = online(http, ana.deviceId)
        val benSocket = online(http, ben.deviceId)

        anaSocket.send(
            Envelope(
                v = 1,
                id = UUID.randomUUID().toString(),
                type = "sync.changed",
                ts = 1,
                to = ben.deviceId,
                body = buildJsonObject { put("seq", 9) },
            ),
        )

        assertEquals("E_UNSUPPORTED", anaSocket.expect("error").bodyString("code"))
        benSocket.expectNothing("sync.changed")
    }

    private companion object {
        const val CLIENT_AT = 1_733_000_000_000L
    }
}

/** Remembers span operations, so the test can see the fan-out was traced. */
private class RecordingTraces : TraceRecorder {
    val operations = mutableListOf<String>()

    override fun <T> span(
        householdId: String,
        traceId: String,
        operation: String,
        deviceId: String?,
        taskId: String?,
        block: () -> T,
    ): T {
        operations += operation
        return block()
    }
}
