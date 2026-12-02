package com.hopa.sidecar.board

import com.hopa.backend.board.client.BoardCipher
import com.hopa.board.model.Scope
import java.nio.file.Path
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

/** W1.3: seal, append, confirm; the reducer's and the server's refusals; resend after a restart. */
class BoardProposeTest {
    @TempDir
    lateinit var dir: Path

    private val key = BoardRig.HOUSEHOLD_KEY

    @Test
    fun `a proposal is sealed at its place, appended, and confirmed when the log brings it back`() = runBlocking {
        val server = BoardRig.server()
        val rig = BoardRig(server, dir)
        rig.host.sync()

        val proposed = rig.host.propose(Scope.SHARED, BoardKit.createBody("item-1"))
        assertEquals(ProposeResult.Queued("pc-1"), proposed)
        // Shown at once, before the server has it.
        assertEquals(listOf("item-1"), rig.items().map { it.id })
        assertEquals(1, rig.outbox().size)

        rig.host.sync()

        assertEquals(0, rig.outbox().size)
        val stored = server.opsIn("shared").single()
        assertEquals("pc-1", stored.opId)
        assertEquals(0, stored.keyEpoch)
        // D13: the ciphertext opens only at its own place, and the sidecar minted opId and at (D10).
        val plain = BoardCipher.open(key, BoardCipher.Place(BoardKit.HOUSEHOLD, "shared", "pc-1", 0), stored.ct)
        val op = Json.parseToJsonElement(plain.toString(Charsets.UTF_8)).jsonObject
        assertEquals("pc-1", op.getValue("opId").jsonPrimitive.content)
        assertEquals("2026-11-29T08:00:00.000Z", op.getValue("at").jsonPrimitive.content)
        assertEquals(listOf("item-1"), rig.items().map { it.id })
        assertEquals(1, rig.view().scopes.shared.activity.size)
    }

    @Test
    fun `a create without an item id gets one minted in the sidecar`() = runBlocking {
        val rig = BoardRig(BoardRig.server(), dir)
        rig.host.sync()
        val body = kotlinx.serialization.json.JsonObject(
            BoardKit.createBody("x") + ("item" to kotlinx.serialization.json.buildJsonObject {
                put("type", kotlinx.serialization.json.JsonPrimitive("task"))
                put("title", kotlinx.serialization.json.JsonPrimitive("T"))
            }),
        )
        assertEquals(ProposeResult.Queued("pc-1"), rig.host.propose(Scope.SHARED, body))
        assertEquals(listOf("pc-2"), rig.items().map { it.id })
    }

    @Test
    fun `a capability add without an id gets one minted in the sidecar`() = runBlocking {
        val rig = BoardRig(BoardRig.server(), dir)
        rig.host.sync()
        val add = kotlinx.serialization.json.buildJsonObject {
            put("v", kotlinx.serialization.json.JsonPrimitive(2))
            put("ns", kotlinx.serialization.json.JsonPrimitive("shopping"))
            put("nsv", kotlinx.serialization.json.JsonPrimitive(1))
            put("kind", kotlinx.serialization.json.JsonPrimitive("item.add"))
            put("storeId", kotlinx.serialization.json.JsonPrimitive("supermarket"))
            put("name", kotlinx.serialization.json.JsonPrimitive("Milk"))
        }
        assertEquals(ProposeResult.Queued("pc-1"), rig.host.propose(Scope.SHARED, add))
        rig.host.sync()
        val plain = BoardCipher.open(key, BoardCipher.Place(BoardKit.HOUSEHOLD, "shared", "pc-1", 0), rig.server.ops.single().ct)
        val op = Json.parseToJsonElement(plain.toString(Charsets.UTF_8)).jsonObject
        assertEquals("pc-2", op.getValue("id").jsonPrimitive.content)
    }

    @Test
    fun `the reducer refuses a stale change at once with its stable code`() = runBlocking {
        val server = BoardRig.server()
        server.appendOp(BoardKit.PHONE, "shared", BoardKit.create("op-1", "item-1"), key)
        server.appendOp(BoardKit.PHONE, "shared", BoardKit.onItem("claim", "op-2", "item-1", 1), key)
        val rig = BoardRig(server, dir)
        rig.host.sync()

        // The window saw version 1; the item is at version 2 now.
        val stale = BoardKit.onItem("done", "ignored", "item-1", 1)
        val body = kotlinx.serialization.json.JsonObject(stale - "opId" - "at")
        assertEquals(ProposeResult.Refused("stale"), rig.host.propose(Scope.SHARED, body))
        assertEquals(0, rig.outbox().size)
    }

    @Test
    fun `a queued change another device beat is dropped with stale when the log reaches it (D8)`() = runBlocking {
        val server = BoardRig.server()
        server.appendOp(BoardKit.PHONE, "shared", BoardKit.create("op-1", "item-1"), key)
        val rig = BoardRig(server, dir)
        rig.host.sync()
        server.answering = false
        val claim = kotlinx.serialization.json.JsonObject(BoardKit.onItem("claim", "x", "item-1", 1) - "opId" - "at")
        assertTrue(rig.host.propose(Scope.SHARED, claim) is ProposeResult.Queued)
        // The phone's claim lands first.
        server.appendOp(BoardKit.PHONE, "shared", BoardKit.onItem("claim", "op-2", "item-1", 1), key)

        rig.host.sync()

        assertEquals(listOf("pc-1" to "stale"), rig.dropped)
        assertEquals(0, rig.outbox().size)
    }

    @Test
    fun `E_SCOPE from the server drops the proposal and takes it off the view`() = runBlocking {
        val server = BoardRig.server()
        val rig = BoardRig(server, dir)
        rig.host.sync()
        server.refuseNext = "E_SCOPE"
        rig.host.propose(Scope.SHARED, BoardKit.createBody("item-1"))

        rig.host.sync()

        assertEquals(listOf("pc-1" to "E_SCOPE"), rig.dropped)
        assertEquals(0, rig.outbox().size)
        assertEquals(emptyList<String>(), rig.items().map { it.id })
        assertTrue(server.ops.isEmpty())
    }

    @Test
    fun `a retryable refusal keeps the proposal queued`() = runBlocking {
        val server = BoardRig.server()
        val rig = BoardRig(server, dir)
        rig.host.sync()
        server.refuseNext = "E_RATE"
        server.refuseRetryable = true
        rig.host.propose(Scope.SHARED, BoardKit.createBody("item-1"))
        rig.host.sync()
        assertEquals(1, rig.outbox().size)
        assertTrue(rig.dropped.isEmpty())

        server.refuseNext = null
        server.refuseRetryable = false
        rig.host.sync()
        assertEquals(0, rig.outbox().size)
        assertEquals(1, server.ops.size)
    }

    @Test
    fun `an op whose ack was lost is resent after a restart and stored once`() = runBlocking {
        val server = BoardRig.server()
        val rig = BoardRig(server, dir, ackTimeoutMs = 200)
        rig.host.sync()
        server.ackLost = true
        rig.host.propose(Scope.SHARED, BoardKit.createBody("item-1"))
        rig.host.sync()
        // Stored on the server, but this PC never heard so; the outbox is on disk.
        assertEquals(1, server.ops.size)
        assertTrue(rig.logs.any { "kept in the outbox" in it })

        server.ackLost = false
        val stored = BoardFileStore(dir.resolve("board.json")).load() as BoardLoad.Loaded
        assertEquals(listOf("pc-1"), stored.file.engine.outbox.map { it.opId })
        val restarted = BoardRig(server, dir)
        restarted.host.sync()

        assertEquals(1, server.ops.size, "the resend is a duplicate, not a second op")
        assertEquals(0, restarted.outbox().size)
        assertEquals(listOf("item-1"), restarted.items().map { it.id })
        assertEquals(1, restarted.view().scopes.shared.activity.size)
    }

    @Test
    fun `an op never answered stays queued and goes out on the next catch-up`() = runBlocking {
        val server = BoardRig.server()
        val rig = BoardRig(server, dir, ackTimeoutMs = 200)
        rig.host.sync()
        server.answering = false
        rig.host.propose(Scope.SHARED, BoardKit.createBody("item-1"))
        rig.host.sync()
        assertEquals(1, rig.outbox().size)

        server.answering = true
        rig.host.sync()
        assertEquals(0, rig.outbox().size)
        assertEquals(1, server.ops.size)
    }
}
