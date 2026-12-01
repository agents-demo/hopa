package com.hopa.board.namespace

import com.hopa.board.board.BoardHash
import com.hopa.board.board.BoardJson
import com.hopa.board.board.FixtureLogs
import com.hopa.board.board.RejectCode
import com.hopa.board.board.SeedPermissions
import com.hopa.board.engine.BoardEngine
import com.hopa.board.engine.EngineStore
import com.hopa.board.engine.Proposed
import com.hopa.board.model.BoardOp
import com.hopa.board.model.ItemType
import com.hopa.board.model.LogEntry
import com.hopa.board.model.NewItem
import com.hopa.board.model.Scope
import com.hopa.board.namespace.TestNamespaces.op
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** Amended D15: capabilities a device does not know, or knows in an older version, never block the rest. */
class NamespaceEngineTest {
    private val group = FixtureLogs.seed.group
    private val all = Namespaces(listOf(TestNamespaces.Notes(), TestNamespaces.Census()))
    private val notesOnly = Namespaces(listOf(TestNamespaces.Notes()))

    private fun board(id: String, opId: String, minute: Int): JsonObject = BoardJson.json.encodeToJsonElement(
        BoardOp.serializer(),
        BoardOp.Create(1, opId, "2026-11-11T12:%02d:00.000Z".format(minute), NewItem(id, ItemType.TASK, "Task $id")),
    ) as JsonObject

    private fun log(vararg ops: JsonObject): List<LogEntry> =
        ops.mapIndexed { i, op -> LogEntry(i + 1L, Scope.SHARED, "mom", "mom-phone", SeedPermissions.of("mom"), op) }

    /** Board, notes and census ops interleaved: the census counts the board at its own seq. */
    private val mixed = log(
        board("a", "op-1", 31),
        op("notes", "add", "op-2", fields = arrayOf("id" to "n1", "text" to "hello")),
        op("census", "count", "op-3"),
        board("b", "op-4", 34),
        op("census", "count", "op-5"),
        op("notes", "add", "op-6", fields = arrayOf("id" to "n2", "text" to "again")),
        board("c", "op-7", 37),
    )

    private fun counts(engine: BoardEngine) =
        engine.view.scopes.shared.ns!!.getValue("census").getValue("counts").jsonArray.map { it.jsonPrimitive.int }

    @Test
    fun `a device that does not know a capability keeps it aside and the rest stays identical`() {
        val knows = BoardEngine.start(group, "dad", "dad-laptop", all)
        val old = BoardEngine.start(group, "dad", "dad-laptop", Namespaces.DEFAULT)
        knows.receive(mixed)
        val update = old.receive(mixed)
        assertFalse(update.updateRequired, "an unknown capability is not an update for the board")
        assertEquals(setOf("notes", "census"), old.keptAside)
        assertEquals(knows.view.scopes.shared.items, old.view.scopes.shared.items)
        assertEquals(knows.view.scopes.shared.activity, old.view.scopes.shared.activity)
        assertNull(old.view.scopes.shared.ns)
        assertEquals(7L, old.cursor(Scope.SHARED))
        assertFalse(old.needsRebuild, "this build still cannot read them")
        assertEquals(listOf(1, 2), counts(knows))
    }

    @Test
    fun `after the update a rebuild reaches exactly the state of a device that always knew`() {
        val knows = BoardEngine.start(group, "dad", "dad-laptop", all)
        knows.receive(mixed)
        val old = BoardEngine.start(group, "dad", "dad-laptop", Namespaces.DEFAULT)
        old.receive(mixed)

        val updated = BoardEngine(old.snapshot(), all)
        assertTrue(updated.needsRebuild)
        val rebuilt = updated.rebuilt()
        rebuilt.receive(mixed) // the app pulls the scope again from seq 0
        assertEquals(BoardHash.of(knows.view), BoardHash.of(rebuilt.view))
        assertEquals(listOf(1, 2), counts(rebuilt), "the census counted the board as it was at each seq")
        assertFalse(rebuilt.needsRebuild)
    }

    @Test
    fun `a newer version of a capability stops only it`() {
        val engine = BoardEngine.start(group, "dad", "dad-laptop", all)
        val update = engine.receive(
            log(
                op("notes", "add", "op-1", fields = arrayOf("id" to "n1", "text" to "x")),
                op("notes", "add", "op-2", nsv = 2, fields = arrayOf("id" to "n2", "text" to "new")),
                board("a", "op-3", 33),
                op("notes", "add", "op-4", fields = arrayOf("id" to "n3", "text" to "after")),
                op("census", "count", "op-5"),
            ),
        )
        assertTrue(update.updateRequired)
        assertEquals(setOf("notes"), engine.stopped)
        val notes = engine.view.scopes.shared.ns!!.getValue("notes").getValue("notes").jsonArray
        assertEquals(
            listOf("n1"),
            notes.map { it.jsonObject["id"]!!.jsonPrimitive.content },
            "nothing of notes after the stop",
        )
        assertEquals(listOf("a"), engine.view.scopes.shared.items.map { it.id }, "the board goes on")
        assertEquals(listOf(1), counts(engine), "census does not read notes, so it goes on")
        assertEquals(
            Proposed.UpdateRequired,
            engine.propose(Scope.SHARED, op("notes", "add", "op-x", fields = arrayOf("id" to "n9"))),
        )
        assertTrue(engine.propose(Scope.SHARED, board("z", "op-y", 50)) is Proposed.Queued)
    }

    @Test
    fun `an unknown board kind stops the board and what reads it, not the rest`() {
        val engine = BoardEngine.start(group, "dad", "dad-laptop", all)
        val unknown =
            JsonObject(
                mapOf("v" to JsonPrimitive(1), "kind" to JsonPrimitive("archive"), "opId" to JsonPrimitive("op-1")),
            )
        engine.receive(
            log(
                unknown,
                board("a", "op-2", 32),
                op("census", "count", "op-3"),
                op("notes", "add", "op-4", fields = arrayOf("id" to "n1", "text" to "x")),
            ),
        )
        assertEquals(setOf("board", "census"), engine.stopped)
        assertTrue(engine.view.scopes.shared.items.isEmpty())
        assertNull(engine.view.scopes.shared.ns!!["census"])
        assertEquals(1, engine.view.scopes.shared.ns!!.getValue("notes").getValue("notes").jsonArray.size)
        val stored = EngineStore().decode(EngineStore().encode(engine.snapshot()))
        assertEquals(mapOf("board" to 1L), stored.stoppedNamespaces)
        assertNull(stored.stoppedAt)
    }

    @Test
    fun `an envelope version nobody knows stops everything`() {
        val engine = BoardEngine.start(group, "dad", "dad-laptop", all)
        val v3 =
            JsonObject(mapOf("v" to JsonPrimitive(3), "kind" to JsonPrimitive("x"), "opId" to JsonPrimitive("op-1")))
        engine.receive(log(v3, board("a", "op-2", 32), op("notes", "add", "op-3", fields = arrayOf("id" to "n1"))))
        assertTrue(engine.updateRequired)
        assertEquals(1L, engine.snapshot().stoppedAt)
        assertTrue(engine.view.scopes.shared.items.isEmpty())
        assertNull(engine.view.scopes.shared.ns)
        assertEquals(0L, engine.cursor(Scope.SHARED), "the cursor stays before the stop")
    }

    @Test
    fun `malformed namespace ops are refused the same way everywhere`() {
        val engine = BoardEngine.start(group, "dad", "dad-laptop", all)
        val update = engine.receive(
            log(
                op("board", "create", "op-1"),
                op("Bad-Name", "add", "op-2"),
                op("notes", "add", "op-3", nsv = 0),
            ),
        )
        assertEquals(List(3) { RejectCode.INVALID }, update.outcomes.map { it.code })
        val noa =
            LogEntry(
                4,
                Scope.SHARED,
                "noa",
                "noa-tablet",
                emptyList(),
                op("notes", "add", "op-4", fields = arrayOf("id" to "n1")),
            )
        assertEquals(RejectCode.FORBIDDEN, engine.receive(listOf(noa)).outcomes.single().code)
    }

    @Test
    fun `a capability proposal shows at once and is rebased like a board one`() {
        val engine = BoardEngine.start(group, "mom", "mom-phone", all)
        val add = op("notes", "add", "op-mine", fields = arrayOf("id" to "n1", "text" to "milk"))
        assertEquals(Proposed.Queued("op-mine"), engine.propose(Scope.SHARED, add))
        val other =
            LogEntry(
                1,
                Scope.SHARED,
                "dad",
                "dad-laptop",
                SeedPermissions.of("dad"),
                op("notes", "add", "op-dad", fields = arrayOf("id" to "n1", "text" to "bread")),
            )
        val update = engine.receive(listOf(other))
        assertEquals(listOf("op-mine" to RejectCode.CONFLICT), update.dropped, "same note id: first writer wins")
    }

    @Test
    fun `stored v1 engine state migrates to v2`() {
        val engine = BoardEngine.start(group, "mom", "mom-phone", all)
        engine.receive(log(board("a", "op-1", 31)))
        val v2 = EngineStore().encode(engine.snapshot())
        val v1 = v2
            .replace("\"engineVersion\":2", "\"engineVersion\":1,\"stoppedAt\":5")
            .replace("\"schemaVersion\":2", "\"schemaVersion\":1")
        val migrated = EngineStore().decode(v1)
        assertEquals(2, migrated.engineVersion)
        assertEquals(2, migrated.confirmed.schemaVersion)
        assertNull(migrated.stoppedAt)
        assertEquals(1L, migrated.applied[Scope.SHARED])
        assertEquals(listOf("a"), BoardEngine(migrated, all).view.scopes.shared.items.map { it.id })
    }

    @Test
    fun `the registry checks names and reads, and knows who reads whom`() {
        assertThrows(IllegalArgumentException::class.java) {
            Namespaces(listOf(TestNamespaces.Census(), TestNamespaces.Census()))
        }
        val readsNotes = object : Namespace by TestNamespaces.Census() {
            override val name = "digest"
            override val reads = setOf("notes")
        }
        assertThrows(IllegalArgumentException::class.java) { Namespaces(listOf(readsNotes)) }
        val registry = Namespaces(listOf(TestNamespaces.Notes(), TestNamespaces.Census(), readsNotes))
        assertEquals(setOf("census"), registry.readersOf("board"))
        assertEquals(setOf("digest"), registry.readersOf("notes"))
        assertTrue(registry.knows("board") && !registry.knows("shopping"))
        assertTrue(notesOnly.readersOf("board").isEmpty())
    }
}
