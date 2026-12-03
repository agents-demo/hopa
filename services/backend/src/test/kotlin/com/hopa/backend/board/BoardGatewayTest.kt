package com.hopa.backend.board

import com.hopa.backend.ServerConfig
import com.hopa.backend.auth.DeviceIdentity
import com.hopa.backend.board.BoardFrames.online
import com.hopa.backend.board.BoardFrames.op
import com.hopa.backend.board.BoardGroups.MEMBER
import com.hopa.backend.board.BoardGroups.HOLDER
import com.hopa.backend.harness.FakeDevice
import com.hopa.backend.harness.FakeFcm
import com.hopa.backend.harness.MapAuth
import com.hopa.backend.harness.PostgresHarness
import com.hopa.backend.harness.bodyString
import com.hopa.backend.members.GroupMembership
import com.hopa.backend.members.PgGroupMembership
import com.hopa.backend.module
import com.hopa.backend.protocol.DecodeResult
import com.hopa.backend.protocol.Envelope
import com.hopa.backend.protocol.GatewayCodec
import com.hopa.backend.push.PushPort
import com.hopa.backend.store.PgBoardStore
import com.hopa.backend.store.PgDevices
import com.hopa.backend.trace.PgTraceStore
import com.hopa.backend.trace.TraceRecorder
import io.ktor.client.plugins.websocket.WebSockets
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.statement.bodyAsText
import io.ktor.server.testing.testApplication
import java.util.UUID
import java.util.concurrent.atomic.AtomicLong
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * `board.op` through the real gateway, on Postgres (B3.2-B3.5): the ack, the
 * error codes, `board.changed` to the devices that may read the scope, board
 * wakes for the offline ones, and the trace of one op.
 */
class BoardGatewayTest {
    private val db = PostgresHarness.appDatabase()
    private val store = PgBoardStore(db)
    private val devices = PgDevices(db)

    /** Holder, holder, non-holder; both holders hold the private key at epoch 1. */
    private fun group(groupId: String = UUID.randomUUID().toString()): List<DeviceIdentity> {
        val group = BoardGroups.seed(listOf(HOLDER, HOLDER, MEMBER), groupId)
        group.take(2).forEach { store.putWrap(it.groupId, BoardScopes.PRIVATE, 1, it.deviceId, ByteArray(60), null) }
        return group
    }

    private companion object {
        /** The group the board fixture names on its groupId vectors. */
        const val FIXTURE_GROUP = "aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa"
    }

    private fun config(
        group: List<DeviceIdentity>,
        push: PushPort = PushPort.None,
        traces: PgTraceStore? = null,
        membership: GroupMembership = GroupMembership.Empty,
    ) = ServerConfig(
        version = "0.1.0",
        auth = MapAuth(group.associateBy { "tok-${it.deviceId}" }),
        devices = devices,
        boardStore = store,
        push = push,
        traces = traces ?: TraceRecorder.None,
        traceQuery = traces,
        membership = membership,
    )

    private fun account(): String {
        val id = UUID.randomUUID().toString()
        db.read { connection ->
            connection.prepareStatement(
                "insert into accounts(id, phone, password_hash) values (?::uuid, ?, 'hash')",
            ).use {
                it.setString(1, id)
                it.setString(2, "+9725" + id.filter(Char::isDigit).padEnd(8, '0').take(8))
                it.executeUpdate()
            }
        }
        return id
    }

    private fun linkAccount(device: DeviceIdentity, accountId: String) {
        db.tenant(device.groupId) { connection ->
            connection.prepareStatement("update members set account_id = ?::uuid where id = ?::uuid").use {
                it.setString(1, accountId)
                it.setString(2, device.memberId)
                it.executeUpdate()
            }
        }
    }

    private fun pushToken(device: DeviceIdentity, token: String) {
        devices.touch(device.deviceId, device.groupId, token, System.currentTimeMillis())
    }

    @Test
    fun `the sender gets an ack with a seq and the other device gets board changed`() = testApplication {
        val (ana, ben) = group()
        application { module(config(listOf(ana, ben))) }
        val http = createClient { install(WebSockets) }
        val anaSocket = online(http, ana.deviceId)
        val benSocket = online(http, ben.deviceId)

        anaSocket.send(op(BoardScopes.SHARED))
        val ack = anaSocket.expect("board.op.ack")
        assertEquals("shared", ack.bodyString("scope"))
        assertEquals("1", ack.bodyString("seq"))
        assertEquals("false", ack.bodyString("duplicate"))
        assertEquals(ana.deviceId, ack.to)

        val changed = benSocket.expect("board.changed")
        assertEquals("shared", changed.bodyString("scope"))
        assertEquals("1", changed.bodyString("seq"))
        assertEquals(ben.deviceId, changed.to)
        anaSocket.expectNothing("board.changed")
    }

    @Test
    fun `a cross-group op stores the named group's member and permissions`() = testApplication {
        val account = account()
        val home = group()
        val named = group()
        val caller = home.first().copy(accountId = account)
        linkAccount(caller, account)
        linkAccount(named.first(), account)
        // A device of a member may hold the named group's shared wrap (Task 4 moves
        // devices to personal groups; the wrap still lands in the shared group).
        // The one wrap per device/scope/epoch index means the home copy goes first.
        db.tenant(caller.groupId) { connection ->
            connection.prepareStatement(
                "delete from scope_key_wraps where scope = 'shared' and device_id = ?::uuid",
            ).use {
                it.setString(1, caller.deviceId)
                it.executeUpdate()
            }
        }
        store.putWrap(named.first().groupId, BoardScopes.SHARED, 0, caller.deviceId, ByteArray(60), named.first().deviceId)
        application { module(config(listOf(caller), membership = PgGroupMembership(db))) }
        val http = createClient { install(WebSockets) }
        val socket = online(http, caller.deviceId)

        socket.send(op(BoardScopes.SHARED).copy(groupId = named.first().groupId))
        socket.expect("board.op.ack")

        val stored = store.opsAfter(named.first().groupId, BoardScopes.SHARED, 0, 10).single()
        assertEquals(named.first().memberId, stored.memberId, "member id must come from the named group")
        assertEquals(listOf("board.private"), stored.actorPermissions)
        assertTrue(store.opsAfter(caller.groupId, BoardScopes.SHARED, 0, 10).isEmpty(), "home group stays untouched")
    }

    @Test
    fun `a private op reaches the other holder, never a non-holder or the sender`() = testApplication {
        val group = group()
        val (ana, ben, cai) = group
        application { module(config(group)) }
        val http = createClient { install(WebSockets) }
        val anaSocket = online(http, ana.deviceId)
        val benSocket = online(http, ben.deviceId)
        val caiSocket = online(http, cai.deviceId)

        anaSocket.send(op(BoardScopes.PRIVATE))
        assertEquals("1", anaSocket.expect("board.op.ack").bodyString("seq"))
        assertEquals("private", benSocket.expect("board.changed").bodyString("scope"))
        caiSocket.expectNothing("board.changed")
        anaSocket.expectNothing("board.changed")

        // The non-holder still hears about group ops, with the shared seq.
        anaSocket.send(op(BoardScopes.SHARED))
        anaSocket.expect("board.op.ack")
        assertEquals("2", caiSocket.expect("board.changed").bodyString("seq"))
    }

    @Test
    fun `a device without board private cannot append to private`() = testApplication {
        val group = group()
        val cai = group[2]
        application { module(config(group)) }
        val http = createClient { install(WebSockets) }
        val anaSocket = online(http, group[0].deviceId)
        val caiSocket = online(http, cai.deviceId)

        caiSocket.send(op(BoardScopes.PRIVATE))

        assertEquals("E_SCOPE", caiSocket.expect("error").bodyString("code"))
        anaSocket.expectNothing("board.changed")
        assertEquals(emptyMap<String, Long>(), store.head(cai.groupId))
    }

    @Test
    fun `a duplicate is acked with the stored seq and tells nobody`() = testApplication {
        val (ana, ben) = group()
        application { module(config(listOf(ana, ben))) }
        val http = createClient { install(WebSockets) }
        val anaSocket = online(http, ana.deviceId)
        val benSocket = online(http, ben.deviceId)
        val first = op(BoardScopes.SHARED)

        anaSocket.send(first)
        anaSocket.expect("board.op.ack")
        benSocket.expect("board.changed")
        anaSocket.send(first)

        val again = anaSocket.expect("board.op.ack")
        assertEquals("1", again.bodyString("seq"))
        assertEquals("true", again.bodyString("duplicate"))
        benSocket.expectNothing("board.changed")
    }

    @Test
    fun `the board fixtures replay through the gateway`() = testApplication {
        val (ana, ben) = group(FIXTURE_GROUP)
        application { module(config(listOf(ana, ben))) }
        val http = createClient { install(WebSockets) }
        val anaSocket = online(http, ana.deviceId)
        val raw = requireNotNull(javaClass.getResource("/fixtures/gateway-board.json")).readText()
        val cases = Json.parseToJsonElement(raw).jsonObject["cases"]!!.jsonArray.map { it.jsonObject }
        val seqByOp = mutableMapOf<String, String>()
        var replayed = 0

        for (case in cases) {
            val name = case["name"]!!.jsonPrimitive.content
            if (case["direction"]?.jsonPrimitive?.content == "server") continue
            val message = case["message"]!!.jsonObject.toString()
            val id = case["message"]!!.jsonObject["id"]!!.jsonPrimitive.content
            anaSocket.sendFixture(message)
            replayed++
            if (case["ok"]!!.jsonPrimitive.boolean) {
                val ack = anaSocket.expect("board.op.ack")
                val seq = ack.bodyString("seq")!!
                val earlier = seqByOp[id]
                if (earlier != null) {
                    assertEquals("true", ack.bodyString("duplicate"), name)
                    assertEquals(earlier, seq, name)
                } else {
                    assertEquals("false", ack.bodyString("duplicate"), name)
                    seqByOp[id] = seq
                }
            } else {
                val error = anaSocket.expect("error")
                assertEquals(case["error"]!!.jsonPrimitive.content, error.bodyString("code"), name)
            }
        }
        assertTrue(replayed >= 8, "expected the device-sent board cases to be replayed")
        // The seq is group-wide; the private head stays at the private op's
        // seq (2) while the named-group shared op takes the next one (3).
        assertEquals(mapOf("shared" to 3L, "private" to 2L), store.head(ana.groupId))
    }

    @Test
    fun `server-authored board frames are refused from a device`() = testApplication {
        val (ana, ben) = group()
        application { module(config(listOf(ana, ben))) }
        val http = createClient { install(WebSockets) }
        val anaSocket = online(http, ana.deviceId)

        anaSocket.send(
            Envelope(
                v = 1,
                id = UUID.randomUUID().toString(),
                type = "board.changed",
                ts = 1,
                to = ben.deviceId,
                body = buildJsonObject {
                    put("scope", "shared")
                    put("seq", 9)
                },
            ),
        )

        assertEquals("E_UNSUPPORTED", anaSocket.expect("error").bodyString("code"))
    }

    @Test
    fun `an offline device that may read the scope gets a board wake, a non-holder does not`() = testApplication {
        FakeFcm().use { fcm ->
            val group = group()
            val (ana, ben, cai) = group
            pushToken(ben, "fcm-ben")
            pushToken(cai, "fcm-non-holder")
            application { module(config(group, push = fcm.push())) }
            val http = createClient { install(WebSockets) }
            val anaSocket = online(http, ana.deviceId)

            anaSocket.send(op(BoardScopes.PRIVATE))
            anaSocket.expect("board.op.ack")

            assertEquals(1, fcm.requests.size)
            assertTrue(fcm.requests.single().contains("\"fcm-ben\""))
            assertEquals(
                mapOf("type" to "board.changed", "scope" to "private", "seq" to "1"),
                fcm.dataOf().single(),
            )

            anaSocket.send(op(BoardScopes.SHARED))
            anaSocket.expect("board.op.ack")
            // The group op wakes the non-holder; ben's wake is coalesced into the
            // window his private wake opened.
            assertEquals(2, fcm.requests.size)
            assertTrue(fcm.requests.last().contains("\"fcm-non-holder\""))
        }
    }

    @Test
    fun `a burst of board ops wakes once with the latest seq and leaves the task wakes alone`() = testApplication {
        FakeFcm().use { fcm ->
            val clock = AtomicLong(1_763_300_000_000)
            val (ana, ben) = group()
            pushToken(ben, "fcm-ben")
            val push = fcm.push(clock = clock::get)
            application { module(config(listOf(ana, ben), push = push)) }
            val http = createClient { install(WebSockets) }
            val anaSocket = online(http, ana.deviceId)

            repeat(10) {
                anaSocket.send(op(BoardScopes.PRIVATE))
                anaSocket.expect("board.op.ack")
            }
            assertEquals(listOf("1"), fcm.dataOf().map { it["seq"] })

            clock.addAndGet(11_000)
            assertEquals(1, push.flushBoardWakes())
            assertEquals(listOf("1", "10"), fcm.dataOf().map { it["seq"] })

            // The task-wake budget (six a minute) is untouched by the board burst.
            repeat(6) {
                anaSocket.send(
                    Envelope(
                        v = 1,
                        id = UUID.randomUUID().toString(),
                        type = "task.create",
                        ts = 1,
                        to = ben.deviceId,
                        body = buildJsonObject { put("goal", "g") },
                    ),
                )
                anaSocket.expect("task.ack")
            }
            assertEquals(6, fcm.dataOf().count { it.containsKey("taskId") })
        }
    }

    @Test
    fun `one op shows its append and fan-out spans in its trace`() = testApplication {
        val (ana, ben) = group()
        val traces = PgTraceStore(db)
        application { module(config(listOf(ana, ben), traces = traces)) }
        val http = createClient { install(WebSockets) }
        val anaSocket = online(http, ana.deviceId)
        online(http, ben.deviceId)
        val traceId = UUID.randomUUID().toString().replace("-", "")

        anaSocket.send(op(BoardScopes.SHARED, trace = "00-$traceId-00f067aa0ba902b7-01"))
        val ack = anaSocket.expect("board.op.ack")
        assertEquals("00-$traceId-00f067aa0ba902b7-01", ack.trace)

        val response = client.get("/v1/traces/$traceId") { header("Authorization", "Bearer tok-${ana.deviceId}") }
        val operations = Json.parseToJsonElement(response.bodyAsText()).jsonObject["spans"]!!.jsonArray
            .map { it.jsonObject["operation"]!!.jsonPrimitive.content }
        assertTrue("board.append" in operations, "spans: $operations")
        assertTrue("board.fanout" in operations, "spans: $operations")
    }
}

/** Sends a fixture message as the envelope it decodes to. */
private suspend fun FakeDevice.sendFixture(text: String) {
    val decoded = GatewayCodec.decode(text)
    require(decoded is DecodeResult.Ok) { "fixture does not decode" }
    send(decoded.envelope)
}
