package com.hopa.board.board

import com.hopa.board.model.BoardState
import com.hopa.board.model.LogEntry
import com.hopa.board.model.Scope
import com.hopa.contracts.json.CanonicalJson
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.DynamicTest
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestFactory
import java.io.File

/**
 * Replays every case of `spec/fixtures/board/board-*.json` (generated from Homemind's core) and
 * checks this reducer reaches the same outcomes, the same final state and the same hashes, on a
 * device holding board.private and on a shared-only device.
 */
class BoardFixturesTest {
    private val json = BoardJson.json
    private val dir = File(requireNotNull(javaClass.getResource(DIR)) { "missing $DIR" }.toURI())
    private val seed: BoardState = BoardJson.decodeState(File(dir, "seed.state.json").readText())

    private fun files(): List<File> = dir.listFiles { f -> f.name.startsWith("board-") && f.name.endsWith(".json") }
        .orEmpty()
        .sortedBy { it.name }

    private fun cases(): List<Pair<String, JsonObject>> = files().flatMap { file ->
        json.parseToJsonElement(file.readText()).jsonObject.getValue("cases").jsonArray.map {
            "${file.name}: ${it.jsonObject.getValue("name").jsonPrimitive.content}" to it.jsonObject
        }
    }

    @Test
    fun `the fixtures are there`() {
        assertTrue(files().size >= 10, "board fixture files: ${files().map { it.name }}")
        assertTrue(cases().size >= MIN_CASES, "board cases: ${cases().size}")
    }

    @TestFactory
    fun `every board case replays to the recorded state`(): List<DynamicTest> = cases().map { (name, case) ->
        DynamicTest.dynamicTest(name) { check(case) }
    }

    private fun check(case: JsonObject) {
        val log = json.decodeFromJsonElement(ListSerializer(LogEntry.serializer()), case.getValue("log"))
        val holder = BoardReplay.replay(seed, log, setOf(Scope.SHARED, Scope.PRIVATE))

        assertEquals(
            canonical(case.getValue("results")),
            canonical(json.encodeToJsonElement(ListSerializer(Outcome.serializer()), holder.outcomes)),
            "outcomes",
        )
        assertEquals(case["stoppedAt"]?.jsonPrimitive?.longOrNull, holder.stoppedAt, "stoppedAt")
        assertEquals(canonical(case.getValue("after")), canonical(BoardJson.toElement(holder.state)), "final state")

        val hashes = case.getValue("hashes").jsonObject
        assertEquals(hashes.getValue("state").jsonPrimitive.content, BoardHash.of(holder.state), "state hash")
        assertEquals(
            hashes.getValue("shared").jsonPrimitive.content,
            BoardHash.of(holder.state, Scope.SHARED),
            "shared hash",
        )
        assertEquals(
            hashes.getValue("private").jsonPrimitive.content,
            BoardHash.of(holder.state, Scope.PRIVATE),
            "private hash",
        )

        // A device without board.private holds only shared and never receives private entries (D11).
        val member = BoardReplay.replay(seed, log, setOf(Scope.SHARED))
        assertEquals(null, member.state.scopes.private)
        assertEquals(
            hashes.getValue("shared").jsonPrimitive.content,
            BoardHash.of(member.state, Scope.SHARED),
            "shared hash on a shared-only device",
        )
        val sharedSeqs = log.filter { it.scope == Scope.SHARED }.map { it.seq }.toSet()
        assertEquals(holder.outcomes.filter { it.seq in sharedSeqs }, member.outcomes, "shared-only outcomes")
    }

    private fun canonical(element: JsonElement): String = CanonicalJson.encode(element)

    private companion object {
        const val DIR = "/fixtures/board"
        const val MIN_CASES = 60
    }
}
