package com.hopa.sidecar.board

import com.hopa.sidecar.protocol.Protocol.text
import com.hopa.sidecar.protocol.handler.BoardHandler
import com.hopa.sidecar.startup.ProtocolBoardFrames
import java.nio.file.Path
import java.util.Base64
import java.util.Collections
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.put
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

/** W1.5: every board, alert and secret message through the handler, and malformed requests. */
class BoardProtocolTest {
    @TempDir
    lateinit var dir: Path

    private val frames: MutableList<JsonObject> = Collections.synchronizedList(mutableListOf())
    private val logs: MutableList<String> = Collections.synchronizedList(mutableListOf())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val out = object : BoardOut {
        override fun send(frame: JsonObject) {
            frames += frame
        }

        override fun log(text: String) {
            logs += text
        }
    }
    private val runtime by lazy { BoardRuntime(dir, out, ProtocolBoardFrames) }
    private val handler by lazy { BoardHandler(out, runtime, scope) }

    @AfterEach
    fun stop() = scope.cancel()

    private fun started(server: FakeBoardServer = BoardRig.server()): BoardRig = runBlocking {
        val rig = BoardRig(server, dir)
        rig.host.sync()
        runtime.use(rig.host, AlertClock(rig.host, object : AlertSink {
            override fun show(alert: BoardAlert) = out.send(ProtocolBoardFrames.alertShow(alert))

            override fun cancel(key: String) = out.send(ProtocolBoardFrames.alertCancel(key))
        }), deviceId = BoardKit.PC)
        rig
    }

    private fun request(type: String, id: String, fields: Map<String, kotlinx.serialization.json.JsonElement> = emptyMap()): JsonObject {
        val message = JsonObject(mapOf("type" to JsonPrimitive(type), "id" to JsonPrimitive(id)) + fields)
        assertTrue(handler.handle(type, message))
        return runBlocking {
            withTimeout(5_000) {
                while (true) {
                    synchronized(frames) { frames.firstOrNull { it.text("id") == id } }?.let { return@withTimeout it }
                    delay(10)
                }
                @Suppress("UNREACHABLE_CODE")
                error("unreachable")
            }
        }
    }

    @Test
    fun `other families are not the board's`() {
        assertFalse(handler.handle("memory.list", buildJsonObject { put("id", "x") }))
    }

    @Test
    fun `before admission every request is answered not_ready`() {
        val reply = request("board.state", "s-0")
        assertEquals("board.error", reply.text("type"))
        assertEquals("not_ready", reply.text("code"))
        assertEquals("board.state", reply.text("request"))
    }

    @Test
    fun `every page round-trips with the frame fields`() {
        started()
        for (view in BoardPages.NAMES) {
            val reply = request("board.state", "s-$view", mapOf("view" to JsonPrimitive(view)))
            assertEquals("board.state", reply.text("type"), view)
            assertEquals("true", reply["ok"].toString())
            assertEquals(view, reply.text("page"))
            assertEquals(BoardKit.HOLDER, reply.text("memberId"))
            assertEquals(listOf("shared"), reply.getValue("scopes").jsonArray.map { (it as JsonPrimitive).content })
            assertEquals(2, reply.getValue("members").jsonArray.size)
        }
        val unknown = request("board.state", "s-bad", mapOf("view" to JsonPrimitive("kitchen")))
        assertEquals("E_SCHEMA", unknown.text("code"))
    }

    @Test
    fun `a proposal is queued, a stale one and a malformed one are refused with codes`() {
        val server = BoardRig.server()
        server.appendOp(BoardKit.PHONE, "shared", BoardKit.create("op-1", "item-1"), BoardRig.HOUSEHOLD_KEY)
        server.appendOp(BoardKit.PHONE, "shared", BoardKit.onItem("claim", "op-2", "item-1", 1), BoardRig.HOUSEHOLD_KEY)
        started(server)

        val queued = request("board.propose", "p-1", mapOf("scope" to JsonPrimitive("shared"), "op" to BoardKit.createBody("item-2")))
        assertEquals("board.proposed", queued.text("type"))
        assertTrue(queued.text("opId").isNotBlank())

        val stale = JsonObject(BoardKit.onItem("done", "x", "item-1", 1) - "opId" - "at")
        val refused = request("board.propose", "p-2", mapOf("scope" to JsonPrimitive("shared"), "op" to stale))
        assertEquals("board.error", refused.text("type"))
        assertEquals("stale", refused.text("code"))

        assertEquals("E_SCHEMA", request("board.propose", "p-3", mapOf("op" to stale)).text("code"))
        assertEquals("E_SCHEMA", request("board.propose", "p-4", mapOf("scope" to JsonPrimitive("kitchen"), "op" to stale)).text("code"))
        assertEquals("E_SCHEMA", request("board.propose", "p-5", mapOf("scope" to JsonPrimitive("shared"))).text("code"))
        assertEquals(
            "scope_not_held",
            request("board.propose", "p-6", mapOf("scope" to JsonPrimitive("private"), "op" to BoardKit.createBody("item-3"))).text("code"),
        )
    }

    @Test
    fun `members, keys and verify answer with their shapes`() {
        started()
        val members = request("board.members", "m-1")
        assertEquals("board.members", members.text("type"))
        assertEquals(BoardKit.HOLDER, members.text("memberId"))
        assertTrue(members.toString().contains("\"holdsPrivate\":true"))

        val keys = request("board.keys", "k-1")
        assertEquals("board.keys", keys.text("type"))
        assertEquals("waiting_secrets", keys.text("state"))
        assertTrue(keys.text("ownFingerprint").matches(Regex("([0-9a-f]{4} ){7}[0-9a-f]{4}")))

        assertEquals("E_SCHEMA", request("board.verify", "v-1").text("code"))
        assertEquals("unknown_fingerprint", request("board.verify", "v-2", mapOf("fingerprint" to JsonPrimitive("abcd"))).text("code"))
        assertEquals("E_UNSUPPORTED", request("board.teleport", "x-1").text("code"))
    }

    @Test
    fun `secret loaded gives this device's keys to the board, with no reply and no key in the log`() {
        val rig = started()
        val key = ByteArray(32) { 7 }
        val keyB64 = Base64.getEncoder().encodeToString(key)
        val other = Base64.getEncoder().encodeToString(ByteArray(32) { 9 })
        val message = buildJsonObject {
            put("type", "secret.loaded")
            put(
                "privateKeys",
                buildJsonArray {
                    add(
                        buildJsonObject {
                            put("deviceId", BoardKit.PC)
                            put("epoch", 3)
                            put("keyB64", keyB64)
                        },
                    )
                    // Kept for another admission of this PC: it must not be used here.
                    add(
                        buildJsonObject {
                            put("deviceId", "device-before")
                            put("epoch", 5)
                            put("keyB64", other)
                        },
                    )
                    // Written before keys named their device: ignored.
                    add(
                        buildJsonObject {
                            put("epoch", 7)
                            put("keyB64", other)
                        },
                    )
                },
            )
        }
        val before = frames.size
        assertTrue(handler.handle("secret.loaded", message))
        assertEquals(before, frames.size)
        assertTrue(rig.keys.loaded)
        assertEquals(3, rig.keys.currentPrivate()!!.first)
        assertEquals(null, rig.keys.privateKey(5))
        assertTrue(synchronized(logs) { logs.any { "ignored 1 kept key(s) of another device" in it } })
        assertTrue(synchronized(logs) { logs.none { keyB64 in it || other in it } })
    }

    @Test
    fun `alert answers with unknown keys and malformed requests get codes`() {
        started()
        assertEquals("E_SCHEMA", request("alert.answer", "a-1", mapOf("key" to JsonPrimitive("k"))).text("code"))
        assertEquals(
            "unknown_alert",
            request("alert.answer", "a-2", mapOf("key" to JsonPrimitive("nope:2026-11-29.confirm:a1"), "action" to JsonPrimitive("confirm"))).text("code"),
        )
        assertEquals(
            "unknown_alert",
            request("alert.answer", "a-3", mapOf("key" to JsonPrimitive("nope:2026-11-29.confirm:a1"), "action" to JsonPrimitive("dance"))).text("code"),
        )
        val snoozed = request("alert.snooze", "a-4", mapOf("key" to JsonPrimitive("nope:2026-11-29.confirm:a1")))
        assertEquals("alert.answered", snoozed.text("type"))
        assertTrue(synchronized(frames) { frames.any { it.text("type") == "alert.cancel" } })
    }
}
