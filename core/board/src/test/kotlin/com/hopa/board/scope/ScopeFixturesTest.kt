package com.hopa.board.scope

import com.hopa.board.board.BoardJson
import com.hopa.board.board.BoardReplay
import com.hopa.board.board.FixtureLogs
import com.hopa.board.model.BoardOp
import com.hopa.board.model.BoardState
import com.hopa.board.model.LogEntry
import com.hopa.board.model.Scope
import com.hopa.contracts.json.CanonicalJson
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import java.io.File

/**
 * The scope helpers write exactly the ops of the generated fixtures (which Homemind's core applied),
 * so a move or a derivation made on a device is one the fixtures already prove on every client.
 */
class ScopeFixturesTest {
    private val both = setOf(Scope.SHARED, Scope.PRIVATE)

    @Test
    fun `moving an open task to private writes the fixture ops`() {
        val log = log("board-visibility.json", "move-open-task-to-private-narrows-candidates")
        assertMove(log, before = 0, by = "dad", itemId = "library-books", to = Scope.PRIVATE)
    }

    @Test
    fun `moving a task a non-holder owns writes the fixture ops`() {
        val log = log("board-visibility.json", "move-task-owned-by-non-holder-opens-to-holders")
        assertMove(log, before = 1, by = "mom", itemId = "library-books", to = Scope.PRIVATE)
    }

    @Test
    fun `moving a weekly event writes the fixture ops`() {
        val log = log("board-visibility.json", "move-recurring-event-keeps-exceptions")
        assertMove(log, before = 2, by = "mom", itemId = "swim-weekly", to = Scope.PRIVATE)
    }

    @Test
    fun `undoing a move writes the fixture ops`() {
        val log = log("board-visibility.json", "undo-a-move-is-two-undos")
        val moved = assertMove(log, before = 0, by = "mom", itemId = "pickup-tuesday", to = Scope.PRIVATE)
        val undo = VisibilityMove.undo(moved, stampsFrom(log.drop(2)))
        assertEquals(canonical(log.drop(2)), canonical(undo))
    }

    @Test
    fun `a busy event derived from a private event writes the fixture op`() {
        val log = log("board-scopes.json", "derive-busy-event-for-shared")
        val state = replay(log.take(1))
        val entry = log[1]
        val derived = BusyDerivation.derive(
            state,
            actorId = "mom",
            eventId = "mom-doctor",
            newId = "mom-busy",
            stamp = stampOf(entry),
        )
        assertEquals(canonical(listOf(entry)), canonical(listOfNotNull(derived)))
    }

    /** Replays the first [before] entries, plans the move, and checks it against the next entries. */
    private fun assertMove(log: List<LogEntry>, before: Int, by: String, itemId: String, to: Scope): List<ScopedOp> {
        val state = replay(log.take(before))
        val from = if (to == Scope.PRIVATE) Scope.SHARED else Scope.PRIVATE
        val expected = log.drop(before).take(2)
        val newId = expected[1].op.getValue("item").jsonObject.getValue("id").jsonPrimitive.content
        val plan = VisibilityMove.plan(state, by, itemId, from, to, { newId }, stampsFrom(expected))
        val ops = (plan as MovePlan.Ops).ops
        assertEquals(canonical(expected), canonical(ops))
        return ops
    }

    private fun replay(entries: List<LogEntry>): BoardState {
        val result = BoardReplay.replay(FixtureLogs.seed, entries, both)
        assertEquals(entries.map { "applied" }, result.outcomes.map { it.outcome })
        return result.state
    }

    private fun stampOf(entry: LogEntry) = OpStamp(
        opId = entry.op.getValue("opId").jsonPrimitive.content,
        at = entry.op.getValue("at").jsonPrimitive.content,
    )

    private fun stampsFrom(entries: List<LogEntry>): OpStamps {
        val stamps = entries.map(::stampOf).iterator()
        return OpStamps { stamps.next() }
    }

    private fun canonical(entries: List<LogEntry>): List<String> =
        entries.map { "${it.scope} " + CanonicalJson.encode(it.op) }

    @JvmName("canonicalOps")
    private fun canonical(ops: List<ScopedOp>): List<String> = ops.map {
        "${it.scope} " + CanonicalJson.encode(BoardJson.json.encodeToJsonElement(BoardOp.serializer(), it.op))
    }

    private fun log(file: String, case: String): List<LogEntry> {
        val dir = File(requireNotNull(javaClass.getResource("/fixtures/board")).toURI())
        val found = BoardJson.json.parseToJsonElement(File(dir, file).readText()).jsonObject
            .getValue("cases").jsonArray.map { it.jsonObject }
            .single { it.getValue("name").jsonPrimitive.content == case }
        return BoardJson.json.decodeFromJsonElement(ListSerializer(LogEntry.serializer()), found.getValue("log"))
    }
}
