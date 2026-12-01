package com.hopa.sidecar.protocol.handler

import com.hopa.sidecar.protocol.Stdio
import com.hopa.sidecar.store.ChatStore
import java.io.ByteArrayOutputStream
import java.io.PrintStream
import java.nio.file.Files
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/** A local write asks the sync host for a pass; a read does not. */
class ConversationHandlerTest {
    @Test
    fun creating_renaming_and_deleting_announce_a_local_change() {
        val store = ChatStore(Files.createTempDirectory("hopa-conversation").resolve("conversations.json"))
        val changed = mutableListOf<String>()
        val handler = ConversationHandler(Stdio(), store) { id -> changed += id }

        capture { handler.handle("conversation.create", message("conversation.create", "id" to "r-1")) }
        val created = store.list().single()
        capture {
            handler.handle(
                "conversation.rename",
                message(
                    "conversation.rename",
                    "id" to "r-2",
                    "conversationId" to created.id,
                    "title" to "Bills",
                ),
            )
        }
        capture {
            handler.handle(
                "conversation.delete",
                message("conversation.delete", "id" to "r-3", "conversationId" to created.id),
            )
        }

        assertEquals(listOf(created.id, created.id, created.id), changed)
    }

    @Test
    fun opening_a_conversation_is_not_a_local_change() {
        val store = ChatStore(Files.createTempDirectory("hopa-conversation-read").resolve("conversations.json"))
        val changed = mutableListOf<String>()
        val handler = ConversationHandler(Stdio(), store) { id -> changed += id }

        capture { handler.handle("conversation.create", message("conversation.create", "id" to "r-1")) }
        changed.clear()
        val id = store.list().single().id

        val read = listOf(
            "conversations.list",
            "conversation.open",
            "conversation.search",
            "conversation.export",
        )
        for (type in read) {
            capture {
                handler.handle(
                    type,
                    message(type, "id" to "r-2", "conversationId" to id, "query" to "x"),
                )
            }
        }

        assertEquals(emptyList<String>(), changed)
    }

    private fun message(type: String, vararg pairs: Pair<String, String>): JsonObject =
        buildJsonObject {
            put("type", type)
            pairs.forEach { (key, value) -> put(key, value) }
        }

    private fun capture(block: () -> Unit) {
        val original = System.out
        val buffer = ByteArrayOutputStream()
        System.setOut(PrintStream(buffer, true, "UTF-8"))
        try {
            block()
        } finally {
            System.setOut(original)
        }
        // Parse so a malformed reply fails here rather than in the window.
        buffer.toString(Charsets.UTF_8)
            .lineSequence()
            .filter { it.isNotBlank() }
            .forEach { Json.parseToJsonElement(it) }
    }
}
