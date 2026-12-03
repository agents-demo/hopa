package com.hopa.sidecar.board

import com.hopa.board.engine.BoardEngine
import com.hopa.board.engine.Proposed
import com.hopa.board.model.Scope
import com.hopa.board.time.BoardClock
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** The page view models the window draws (W1.5, W2.3). */
class BoardPagesTest {
    private val now = BoardClock.millis("2026-11-29T08:00:00.000Z")

    private fun engine(): BoardEngine {
        val engine = BoardEngine.start(BoardKit.group, BoardKit.HOLDER, BoardKit.PC)
        // Someone else's event today, a task nobody owns, and nothing of this member's own.
        val event = buildJsonObject {
            put("v", 1)
            put("kind", "create")
            put("opId", "op-1")
            put("at", "2026-11-29T07:00:00.000Z")
            put(
                "item",
                buildJsonObject {
                    put("id", "swim")
                    put("type", "event")
                    put("title", "Swim")
                    put("start", "2026-11-29T15:30:00.000Z")
                    put("end", "2026-11-29T16:30:00.000Z")
                },
            )
        }
        assertTrue(engine.propose(Scope.SHARED, event) is Proposed.Queued)
        assertTrue(engine.propose(Scope.SHARED, BoardKit.create("op-2", "milk")) is Proposed.Queued)
        return engine
    }

    private fun ids(page: JsonObject, key: String) =
        page.getValue(key).jsonArray.map { (it.jsonObject[if (key == "items") "id" else "itemId"] as JsonPrimitive).content }

    @Test
    fun `my day carries every item that occurs today, so the window can name it`() {
        val page = BoardPages.page("myDay", engine(), now)!!

        assertEquals(listOf("swim"), ids(page, "occurrences"))
        assertEquals(listOf("swim"), ids(page, "items"), "today's event, not the unowned task")
        assertEquals("2026-11-29", page.getValue("today").jsonPrimitive.content)
        assertEquals(1, page.getValue("items").jsonArray.single().jsonObject.getValue("version").jsonPrimitive.content.toInt())
    }

    @Test
    fun `the group page has the roster and every item, and an unknown page is null`() {
        val page = BoardPages.page("group", engine(), now)!!

        assertEquals(listOf("swim", "milk"), ids(page, "items"))
        assertEquals(2, page.getValue("members").jsonArray.size)
        assertEquals("true", page.getValue("members").jsonArray[0].jsonObject.getValue("holdsPrivate").toString())
        assertEquals(2, page.getValue("pending").jsonPrimitive.content.toInt())
        assertNull(BoardPages.page("kitchen", engine(), now))
    }

    @Test
    fun `the calendar starts at the date asked for and covers seven days`() {
        val page = BoardPages.page("calendar", engine(), now, from = "2026-11-30")!!
        assertEquals("2026-11-30", page.getValue("from").jsonPrimitive.content)
        assertEquals(emptyList<String>(), ids(page, "occurrences"))
        assertEquals("2026-11-29", BoardPages.page("calendar", engine(), now, from = "not a date")!!.getValue("from").jsonPrimitive.content)
    }
}
