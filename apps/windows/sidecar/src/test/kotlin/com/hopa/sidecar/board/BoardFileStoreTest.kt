package com.hopa.sidecar.board

import com.hopa.board.engine.BoardEngine
import com.hopa.board.engine.EngineStore
import com.hopa.board.engine.Proposed
import com.hopa.board.model.Scope
import com.hopa.board.reminders.LocalSnooze
import com.hopa.board.reminders.QuietHours
import java.nio.file.Files
import java.nio.file.Path
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

class BoardFileStoreTest {
    @TempDir
    lateinit var dir: Path

    private val lines = mutableListOf<String>()

    private fun store(clock: Long = 1_764_400_000_000) =
        BoardFileStore(dir.resolve("board.json"), log = { lines += it }, clock = { clock })

    private fun engineWithOutbox(): BoardEngine {
        val engine = BoardEngine.start(BoardKit.group, BoardKit.HOLDER, BoardKit.PC)
        val proposed = engine.propose(Scope.SHARED, BoardKit.create("op-1", "item-1", title = "SECRET-TITLE"))
        assertTrue(proposed is Proposed.Queued)
        return engine
    }

    @Test
    fun `an envelope with an outbox, shown keys, a snooze and quiet hours round-trips`() {
        val engine = engineWithOutbox()
        val board = BoardFile(
            engine = engine.snapshot(),
            shownAlerts = setOf("item-1:2026-11-29.confirm:a1"),
            snoozes = listOf(LocalSnooze(BoardKit.HOLDER, "item-1:2026-11-29.confirm", "2026-11-29T08:10:00.000Z")),
            quietHours = QuietHours("22:00", "07:00"),
        )
        store().save(board)

        val loaded = store().load()
        assertTrue(loaded is BoardLoad.Loaded)
        assertEquals(board, (loaded as BoardLoad.Loaded).file)
        assertEquals(listOf("op-1"), loaded.file.engine.outbox.map { it.opId })
        // The engine part is exactly what EngineStore writes, so any client reads it.
        val root = Json.parseToJsonElement(Files.readString(dir.resolve("board.json"))).jsonObject
        assertEquals(Json.parseToJsonElement(EngineStore().encode(engine.snapshot())), root["engine"])
        assertFalse(Files.list(dir).anyMatch { it.fileName.toString().endsWith(".tmp") })
    }

    @Test
    fun `no file is an empty board`() {
        assertEquals(BoardLoad.Empty, store().load())
    }

    @Test
    fun `a corrupt file is kept aside, never deleted, and its lost outbox is counted`() {
        val engine = engineWithOutbox()
        store().save(BoardFile(engine.snapshot()))
        val file = dir.resolve("board.json")
        // The engine part is damaged (an item without its fields) but the outbox can still be counted.
        val text = Files.readString(file).replace("\"confirmed\":", "\"confirmed\":{\"broken\":true},\"was\":")
        Files.writeString(file, text)

        val loaded = store().load()
        assertTrue(loaded is BoardLoad.Corrupt, "$loaded")
        loaded as BoardLoad.Corrupt
        assertEquals(1, loaded.lostOutbox)
        assertFalse(Files.exists(file))
        assertTrue(Files.exists(loaded.keptAs!!))
        assertEquals(text, Files.readString(loaded.keptAs))
        assertTrue(loaded.keptAs.fileName.toString().startsWith("board.json.corrupt-"))
        // Next start: no board, so the board starts empty and pulls from seq 0.
        assertEquals(BoardLoad.Empty, store().load())
    }

    @Test
    fun `a file that is not JSON is kept aside with an unknown lost outbox`() {
        Files.writeString(dir.resolve("board.json"), "{not json SECRET-TITLE")
        val loaded = store().load() as BoardLoad.Corrupt
        assertEquals(null, loaded.lostOutbox)
        assertTrue(Files.exists(loaded.keptAs!!))
    }

    @Test
    fun `a newer engine version is never overwritten`() {
        store().save(BoardFile(engineWithOutbox().snapshot()))
        val file = dir.resolve("board.json")
        val root = Json.parseToJsonElement(Files.readString(file)).jsonObject
        val engine = root.getValue("engine").jsonObject
        val newer = kotlinx.serialization.json.JsonObject(
            root + ("engine" to kotlinx.serialization.json.JsonObject(engine + ("engineVersion" to JsonPrimitive(99)))),
        )
        Files.writeString(file, newer.toString())
        val before = Files.readString(file)

        val store = store()
        assertEquals(BoardLoad.Newer(99), store.load())
        assertTrue(store.readOnly)
        assertThrows(IllegalStateException::class.java) { store.save(BoardFile(engineWithOutbox().snapshot())) }
        assertEquals(before, Files.readString(file))
    }

    @Test
    fun `log lines carry no board content`() {
        store().save(BoardFile(engineWithOutbox().snapshot()))
        Files.writeString(dir.resolve("board.json"), "{\"engine\": {\"title\": \"SECRET-TITLE\"}}")
        store().load()
        Files.writeString(dir.resolve("board.json"), "SECRET-TITLE")
        store(clock = 1_764_400_001_000).load()
        assertTrue(lines.isNotEmpty())
        assertTrue(lines.none { "SECRET" in it }, "$lines")
    }
}
