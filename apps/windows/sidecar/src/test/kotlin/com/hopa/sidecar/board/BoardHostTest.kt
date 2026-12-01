package com.hopa.sidecar.board

import com.hopa.backend.wire.BackendEnvelope
import com.hopa.board.model.Scope
import java.nio.file.Path
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

/** W1.2: catch-up from the cursor, live changes, reconnects, and a stop at an unreadable op. */
class BoardHostTest {
    @TempDir
    lateinit var dir: Path

    private val key = BoardRig.HOUSEHOLD_KEY

    @Test
    fun `a first start pulls from seq 0, saves, stores the cursor and tells the window`() = runBlocking {
        val server = BoardRig.server()
        server.appendOp(BoardKit.PHONE, "shared", BoardKit.create("op-1", "item-1"), key)
        server.appendOp(BoardKit.PHONE, "shared", BoardKit.create("op-2", "item-2"), key)
        val rig = BoardRig(server, dir)

        assertTrue(rig.host.sync())

        assertEquals(listOf("item-1", "item-2"), rig.items().map { it.id })
        assertEquals(2L, server.cursors[BoardKit.PC to "shared"])
        assertEquals(mapOf(Scope.SHARED to 2L) to false, rig.changes.last())
        val stored = BoardFileStore(dir.resolve("board.json")).load() as BoardLoad.Loaded
        assertEquals(2L, stored.file.engine.applied[Scope.SHARED])
        assertEquals(BoardKit.HOLDER, stored.file.engine.memberId)
        // The roster comes from the server, the zone from the PC at first start.
        assertEquals(listOf(BoardKit.HOLDER, BoardKit.OTHER), rig.view().group.members.map { it.id })
        assertEquals(BoardKit.ZONE, rig.view().group.timezone)
    }

    @Test
    fun `a restart catches up from the stored cursor without applying anything twice`() = runBlocking {
        val server = BoardRig.server()
        server.appendOp(BoardKit.PHONE, "shared", BoardKit.create("op-1", "item-1"), key)
        BoardRig(server, dir).host.sync()
        server.appendOp(BoardKit.PHONE, "shared", BoardKit.create("op-2", "item-2"), key)

        val restarted = BoardRig(server, dir)
        restarted.host.sync()
        restarted.host.reconnected()
        restarted.host.sync()

        assertEquals(listOf("item-1", "item-2"), restarted.items().map { it.id })
        assertEquals(2, restarted.view().scopes.shared.activity.size)
    }

    @Test
    fun `a live board changed frame wakes the worker, which pulls`() = runBlocking {
        val server = BoardRig.server()
        val rig = BoardRig(server, dir)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            rig.host.run(scope)
            waitFor { rig.changes.isNotEmpty() }
            val seq = server.appendOp(BoardKit.PHONE, "shared", BoardKit.create("op-1", "item-1"), key)
            rig.link.receive(
                BackendEnvelope(
                    id = "c-1",
                    type = "board.changed",
                    ts = 0,
                    body = buildJsonObject {
                        put("scope", "shared")
                        put("seq", seq)
                    },
                ),
            )
            waitFor { rig.items().isNotEmpty() }
            assertEquals(listOf("item-1"), rig.items().map { it.id })
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `an unknown op kind stops the replay at its seq and the window hears update required`() = runBlocking {
        val server = BoardRig.server()
        server.appendOp(BoardKit.PHONE, "shared", BoardKit.create("op-1", "item-1"), key)
        val unknown = buildJsonObject {
            put("v", 1)
            put("kind", "teleport")
            put("opId", "op-2")
            put("at", "2026-11-29T08:01:00.000Z")
        }
        server.appendOp(BoardKit.PHONE, "shared", unknown, key)
        server.appendOp(BoardKit.PHONE, "shared", BoardKit.create("op-3", "item-3"), key)
        val rig = BoardRig(server, dir)

        rig.host.sync()

        assertEquals(listOf("item-1"), rig.items().map { it.id })
        assertTrue(rig.changes.last().second, "update required")
        val proposed = rig.host.propose(Scope.SHARED, BoardKit.createBody("item-4"))
        assertEquals(ProposeResult.Refused(BoardHost.UPDATE_REQUIRED), proposed)
    }

    @Test
    fun `an op that does not open is skipped the same way on every device`() = runBlocking {
        val server = BoardRig.server()
        // Sealed under another op id: the AAD does not match its place.
        val sealed = com.hopa.backend.board.client.BoardCipher.seal(
            key,
            com.hopa.backend.board.client.BoardCipher.Place(BoardKit.HOUSEHOLD, "shared", "other-id", 0),
            BoardKit.create("op-1", "item-1", title = "SECRET-TITLE").toString().toByteArray(),
        )
        server.appendFrom(BoardKit.PHONE, "shared", "op-1", 0, sealed)
        server.appendOp(BoardKit.PHONE, "shared", BoardKit.create("op-2", "item-2"), key)
        val rig = BoardRig(server, dir)

        rig.host.sync()

        assertEquals(listOf("item-2"), rig.items().map { it.id })
        assertFalse(rig.logs.any { "SECRET" in it })
    }

    @Test
    fun `without a roster there is no board yet, and nothing is written`() = runBlocking {
        val server = BoardRig.server()
        server.devices.clear()
        server.devices += FakeBoardServer.Device(BoardKit.PHONE, BoardKit.HOLDER)
        val rig = BoardRig(server, dir)
        // The fake's /v1/devices lists no current device, so the member is unknown.
        assertFalse(rig.host.sync())
        assertFalse(java.nio.file.Files.exists(dir.resolve("board.json")))
        assertEquals(ProposeResult.Refused(BoardHost.NOT_READY), rig.host.propose(Scope.SHARED, BoardKit.createBody("x")))
    }

    private suspend fun waitFor(condition: suspend () -> Boolean) = withTimeout(5_000) {
        while (!condition()) delay(20)
    }
}
