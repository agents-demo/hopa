package com.hopa.board.engine

import com.hopa.board.board.BoardHash
import com.hopa.board.board.BoardJson
import com.hopa.board.board.FixtureLogs
import com.hopa.board.board.RejectCode
import com.hopa.board.board.SeedPermissions
import com.hopa.board.model.BoardOp
import com.hopa.board.model.Group
import com.hopa.board.model.ItemType
import com.hopa.board.model.LogEntry
import com.hopa.board.model.NewItem
import com.hopa.board.model.Ownership
import com.hopa.board.model.Scope
import com.hopa.board.time.BoardClock
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class BoardEngineTest {
    private val seed = FixtureLogs.seed

    /** A stand-in for the server: one log, seqs in arrival order, the actor from the device. */
    private class Server {
        val log = mutableListOf<LogEntry>()

        fun append(engine: BoardEngine, member: String) {
            for (pending in engine.outbox()) {
                if (log.any { it.op["opId"] == pending.op["opId"] }) continue
                val permissions = SeedPermissions.of(member)
                log += LogEntry(log.size + 1L, pending.scope, member, "$member-device", permissions, pending.op)
            }
        }

        fun after(engine: BoardEngine): List<LogEntry> = log.filter { it.seq > engine.cursor(it.scope) }
    }

    private fun engine(member: String, scopes: Set<Scope>) = BoardEngine(
        EngineSnapshot(
            engineVersion = EngineStore.CURRENT,
            memberId = member,
            deviceId = "$member-device",
            confirmed = seed.viewOf(scopes),
            applied = emptyMap(),
            outbox = emptyList(),
        ),
    )

    private val both = setOf(Scope.SHARED, Scope.PRIVATE)
    private var n = 0

    private fun at() = BoardClock.iso(BoardClock.millis("2026-11-11T12:31:00.000Z") + (n++) * 60_000L)

    private fun claim(id: String, version: Int, opId: String) = BoardOp.Claim(1, opId, at(), id, version)

    private fun task(id: String, opId: String) = BoardOp.Create(1, opId, at(), NewItem(id, ItemType.TASK, "Task $id"))

    @Test
    fun `a proposal shows at once and is confirmed when the log brings it back`() {
        val mom = engine("mom", both)
        val dad = engine("dad", both)
        val server = Server()
        assertEquals(Proposed.Queued("op-milk"), mom.propose(Scope.SHARED, task("buy-milk", "op-milk")))
        assertTrue(mom.view.scopes.shared.items.any { it.id == "buy-milk" })
        assertFalse(mom.snapshot().confirmed.scopes.shared.items.any { it.id == "buy-milk" })

        server.append(mom, "mom")
        val update = mom.receive(server.after(mom))
        assertEquals(listOf("op-milk"), update.confirmed)
        assertTrue(mom.outbox().isEmpty())
        dad.receive(server.after(dad))
        assertEquals(BoardHash.of(mom.view), BoardHash.of(dad.view))
        assertEquals(1L, dad.cursor(Scope.SHARED))
    }

    @Test
    fun `two claims race, the first in the log wins and the other is dropped on both devices`() {
        val mom = engine("mom", both)
        val dad = engine("dad", both)
        val server = Server()
        mom.propose(Scope.SHARED, claim("library-books", 1, "op-mom-claim"))
        dad.propose(Scope.SHARED, claim("library-books", 1, "op-dad-claim"))
        server.append(mom, "mom")
        server.append(dad, "dad")

        val dadUpdate = dad.receive(server.after(dad))
        assertEquals(listOf("op-dad-claim" to RejectCode.STALE), dadUpdate.dropped)
        mom.receive(server.after(mom))
        val owner = dad.view.scopes.shared.items.single { it.id == "library-books" }.ownership
        assertEquals("mom", (owner as Ownership.Assigned).ownerId)
        assertEquals(BoardHash.of(mom.view), BoardHash.of(dad.view))
    }

    @Test
    fun `a pending proposal is rebased on top of what others did first`() {
        val mom = engine("mom", both)
        val dad = engine("dad", both)
        val server = Server()
        dad.propose(Scope.SHARED, task("fix-bike", "op-bike"))
        mom.propose(Scope.SHARED, task("buy-milk", "op-milk"))
        server.append(mom, "mom")
        val update = dad.receive(server.after(dad))
        assertTrue(update.dropped.isEmpty())
        assertEquals(listOf("op-bike"), dad.outbox().map { it.opId })
        assertTrue(
            dad.view.scopes.shared.items.any {
                it.id == "buy-milk"
            } && dad.view.scopes.shared.items.any { it.id == "fix-bike" },
        )
        server.append(dad, "dad")
        dad.receive(server.after(dad))
        mom.receive(server.after(mom))
        assertEquals(BoardHash.of(mom.view), BoardHash.of(dad.view))
    }

    @Test
    fun `a stale proposal is refused before it is queued`() {
        val mom = engine("mom", both)
        assertEquals(Proposed.Rejected(RejectCode.STALE), mom.propose(Scope.SHARED, claim("library-books", 9, "op-x")))
        assertTrue(mom.outbox().isEmpty())
    }

    @Test
    fun `a device without board private ignores private entries and cannot propose there`() {
        val maya = engine("maya", setOf(Scope.SHARED))
        val mom = engine("mom", both)
        val server = Server()
        mom.propose(Scope.PRIVATE, task("gift", "op-gift"))
        mom.propose(Scope.SHARED, task("buy-milk", "op-milk"))
        server.append(mom, "mom")
        maya.receive(server.log)
        assertEquals(null, maya.view.scopes.private)
        assertEquals(2L, maya.cursor(Scope.SHARED))
        assertEquals(Proposed.ScopeNotHeld, maya.propose(Scope.PRIVATE, task("x", "op-x")))
        mom.receive(server.after(mom))
        assertEquals(BoardHash.of(mom.view, Scope.SHARED), BoardHash.of(maya.view, Scope.SHARED))
    }

    @Test
    fun `an op this version cannot read stops the replay and holds the rest (D15)`() {
        val dad = engine("dad", both)
        val unknown =
            JsonObject(
                mapOf("v" to JsonPrimitive(1), "kind" to JsonPrimitive("archive"), "opId" to JsonPrimitive("op-new")),
            )
        val later = BoardJson.json.encodeToJsonElement(BoardOp.serializer(), task("later", "op-later")) as JsonObject
        val update = dad.receive(
            listOf(
                LogEntry(1, Scope.SHARED, "mom", "mom-device", SeedPermissions.of("mom"), unknown),
                LogEntry(2, Scope.SHARED, "mom", "mom-device", SeedPermissions.of("mom"), later),
            ),
        )
        assertTrue(update.updateRequired)
        assertTrue(dad.view.scopes.shared.items.none { it.id == "later" })
        assertEquals(Proposed.UpdateRequired, dad.propose(Scope.SHARED, task("x", "op-x")))
        val stored = EngineStore().decode(EngineStore().encode(dad.snapshot()))
        assertEquals(mapOf("board" to 1L), stored.stoppedNamespaces, "amended D15: the board stops, not everything")
        assertEquals(listOf(1L, 2L), stored.held.map { it.seq })
    }

    @Test
    fun `entries already applied are skipped`() {
        val mom = engine("mom", both)
        val server = Server()
        mom.propose(Scope.SHARED, task("buy-milk", "op-milk"))
        server.append(mom, "mom")
        mom.receive(server.log)
        val again = mom.receive(server.log)
        assertTrue(again.outcomes.isEmpty())
    }

    @Test
    fun `the engine survives a restart with its outbox`() {
        val mom = engine("mom", both)
        mom.propose(Scope.SHARED, task("buy-milk", "op-milk"))
        val store = EngineStore()
        val restored = BoardEngine(store.decode(store.encode(mom.snapshot())))
        assertEquals(BoardHash.of(mom.view), BoardHash.of(restored.view))
        assertEquals(listOf("op-milk"), restored.outbox().map { it.opId })
    }

    @Test
    fun `stored state is migrated forward and a newer one is refused`() {
        val text = EngineStore().encode(engine("mom", both).snapshot())
        val next = EngineStore(migrations = EngineStore.MIGRATIONS + (2 to { json -> json }), current = 3)
        val migrated = next.decode(text)
        assertEquals("mom", migrated.memberId)
        assertThrows(NewerEngineVersion::class.java) {
            EngineStore().decode(text.replace("\"engineVersion\":2", "\"engineVersion\":3"))
        }
    }

    @Test
    fun `the engine plans this member's alerts from its view`() {
        val dad = engine("dad", both)
        val due = dad.alerts(BoardClock.millis("2026-11-11T13:31:00.000Z"), shown = emptySet())
        assertEquals(listOf("pickup-today:2026-11-11.open:a1"), due.map { it.key })
        assertTrue(due.all { it.recipientId == "dad" })
    }

    @Test
    fun `a new device starts empty with shared only, and takes private when the key arrives`() {
        val fresh = BoardEngine.start(seed.group, "dad", "dad-device")
        assertEquals(setOf(Scope.SHARED), fresh.scopes)
        fresh.holdPrivate()
        assertEquals(setOf(Scope.SHARED, Scope.PRIVATE), fresh.scopes)
        assertEquals(Proposed.Queued("op-gift"), fresh.propose(Scope.PRIVATE, task("gift", "op-gift")))
    }

    /** The seed roster with [member]'s permissions replaced, as `GET /v1/groups/{id}/members` reports a change. */
    private fun withPermissions(member: String, permissions: List<String>) = seed.group.copy(
        members = seed.group.members.map { if (it.id == member) it.copy(permissions = permissions) else it },
    )

    @Test
    fun `an op is judged by its author's attested permissions, so a replay after a change agrees`() {
        val mom = engine("mom", both)
        val dad = engine("dad", both)
        val server = Server()
        mom.propose(Scope.SHARED, task("buy-bread", "op-bread"))
        server.append(mom, "mom")
        dad.receive(server.after(dad))
        // Dad, a holder of board.private when he writes it, undoes Mom's task: the server attests that.
        assertEquals(
            Proposed.Queued("op-undo"),
            dad.propose(Scope.SHARED, BoardOp.Undo(1, "op-undo", at(), "op-bread")),
        )
        server.append(dad, "dad")
        dad.receive(server.after(dad))
        mom.receive(server.after(mom))

        // Later Dad loses board.private. A device that replays the whole log with today's roster
        // still applies his undo, because the reducer reads the attested permissions, not the roster.
        fun replay(roster: Group, log: List<LogEntry>) =
            BoardEngine.start(roster, "mom", "mom-device").let { it to it.receive(log) }
        val (before, beforeUpdate) = replay(seed.group, server.log)
        val (after, afterUpdate) = replay(withPermissions("dad", emptyList()), server.log)
        assertEquals(listOf(null, null), beforeUpdate.outcomes.map { it.code })
        assertEquals(beforeUpdate.outcomes, afterUpdate.outcomes)
        assertEquals(BoardHash.of(before.view, Scope.SHARED), BoardHash.of(after.view, Scope.SHARED))

        // It is the attestation that decides: had the server attested no board.private, the undo fails.
        val unattested = server.log.map { if (it.memberId == "dad") it.copy(actorPermissions = emptyList()) else it }
        assertEquals(
            listOf(null, RejectCode.FORBIDDEN),
            replay(seed.group, unattested).second.outcomes.map { it.code },
        )
    }

    @Test
    fun `a pending proposal is checked again with this member's new permissions`() {
        val mom = engine("mom", both)
        val dad = engine("dad", both)
        val server = Server()
        mom.propose(Scope.SHARED, task("buy-bread", "op-bread"))
        server.append(mom, "mom")
        dad.receive(server.after(dad))
        assertEquals(
            Proposed.Queued("op-undo"),
            dad.propose(Scope.SHARED, BoardOp.Undo(1, "op-undo", at(), "op-bread")),
        )

        dad.updateRoster(withPermissions("dad", emptyList()))
        assertTrue(dad.outbox().isEmpty(), "without board.private Dad may not undo Mom's task")
        assertTrue(dad.view.scopes.shared.items.any { it.id == "buy-bread" })
    }
}
