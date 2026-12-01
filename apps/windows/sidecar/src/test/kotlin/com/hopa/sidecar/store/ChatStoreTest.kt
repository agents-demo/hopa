package com.hopa.sidecar.store

import com.hopa.contracts.chat.ChatMessage
import java.nio.file.Files
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ChatStoreTest {
    @Test
    fun conversations_survive_a_reload() {
        val directory = Files.createTempDirectory("hopa-chat")
        val path = directory.resolve("conversations.json")

        val store = ChatStore(path)
        val conversation = store.create()
        store.append(conversation.id, "user", "hello")
        store.append(conversation.id, "assistant", "hi")

        val reloaded = ChatStore(path)
        val items = reloaded.list()
        assertEquals(1, items.size)
        assertEquals("hello", items[0].title)
        assertEquals(2, items[0].messages.size)
        assertEquals("assistant", items[0].messages[1].role)
    }

    @Test
    fun a_second_conversation_does_not_touch_the_first() {
        val directory = Files.createTempDirectory("hopa-chat-two")
        val store = ChatStore(directory.resolve("conversations.json"))
        val first = store.create()
        val second = store.create()
        store.append(first.id, "user", "one")
        store.append(second.id, "user", "two")

        assertEquals(2, store.list().size)
        assertEquals("one", store.get(first.id)?.title)
        assertEquals("two", store.get(second.id)?.title)
    }

    @Test
    fun pin_and_archive_change_the_list() {
        val directory = Files.createTempDirectory("hopa-chat-four")
        val path = directory.resolve("conversations.json")
        val store = ChatStore(path)
        val first = store.create()
        val second = store.create()
        store.append(first.id, "user", "one")
        store.append(second.id, "user", "two")

        store.setPinned(first.id, true)
        assertEquals(first.id, ChatStore(path).list()[0].id)

        store.setArchived(second.id, true)
        assertEquals(1, store.list().size)
        assertEquals(2, store.list(includeArchived = true).size)

        store.setArchived(second.id, false)
        assertEquals(2, store.list().size)
    }

    @Test
    fun rename_search_and_delete_work_on_disk() {
        val directory = Files.createTempDirectory("hopa-chat-three")
        val path = directory.resolve("conversations.json")
        val store = ChatStore(path)
        val conversation = store.create()
        store.append(conversation.id, "user", "pay the electricity bill")

        store.rename(conversation.id, "Bills")
        assertEquals("Bills", ChatStore(path).get(conversation.id)?.title)

        assertEquals(1, store.search("electricity").size)
        assertEquals(1, store.search("bills").size)
        assertEquals(0, store.search("nothing here").size)

        assertEquals(true, store.delete(conversation.id))
        assertEquals(0, ChatStore(path).list().size)
    }

    @Test
    fun merge_remote_creates_an_unknown_thread() {
        val directory = Files.createTempDirectory("hopa-chat-merge-create")
        val path = directory.resolve("conversations.json")
        val store = ChatStore(path)

        val created = store.mergeRemote("c-1", "Trip", deletedAt = 0, updatedAt = 42, message = null)

        assertEquals("c-1", created?.id)
        assertEquals("Trip", created?.title)
        assertEquals(42L, created?.updatedAt)
        assertEquals(0, created?.messages?.size)
        assertEquals("Trip", ChatStore(path).get("c-1")?.title)

        val untitled = store.mergeRemote("c-2", "  ", deletedAt = 0, updatedAt = 7, message = null)
        assertEquals("New chat", untitled?.title)
    }

    @Test
    fun merge_remote_dedupes_a_message_id() {
        val directory = Files.createTempDirectory("hopa-chat-merge-dedupe")
        val store = ChatStore(directory.resolve("conversations.json"))
        val message = ChatMessage("m-1", "user", "hello", 10)

        store.mergeRemote("c-1", null, deletedAt = 0, updatedAt = 10, message = message)
        val merged = store.mergeRemote("c-1", null, deletedAt = 0, updatedAt = 11, message = message)

        assertEquals(1, merged?.messages?.size)
        assertEquals("hello", merged?.messages?.single()?.text)
    }

    @Test
    fun merge_remote_inserts_by_timestamp_with_id_as_the_tie_break() {
        val directory = Files.createTempDirectory("hopa-chat-merge-order")
        val path = directory.resolve("conversations.json")
        val store = ChatStore(path)

        store.mergeRemote("c-1", null, 0, 30, ChatMessage("m-b", "user", "second", 20))
        store.mergeRemote("c-1", null, 0, 10, ChatMessage("m-a", "assistant", "third", 20))
        val merged = store.mergeRemote("c-1", null, 0, 5, ChatMessage("m-0", "user", "first", 3))

        assertEquals(
            listOf("m-0", "m-a", "m-b"),
            merged?.messages?.map { it.id },
        )
        assertEquals(listOf("m-0", "m-a", "m-b"), ChatStore(path).get("c-1")?.messages?.map { it.id })
    }

    @Test
    fun merge_remote_keeps_the_last_title_and_ignores_a_blank_one() {
        val directory = Files.createTempDirectory("hopa-chat-merge-title")
        val store = ChatStore(directory.resolve("conversations.json"))

        store.mergeRemote("c-1", "First", 0, 10, ChatMessage("m-1", "user", "hi", 1))
        assertEquals("First", store.mergeRemote("c-1", "", 0, 20, null)?.title)
        assertEquals("Second", store.mergeRemote("c-1", "Second", 0, 30, null)?.title)
        assertEquals("Second", store.mergeRemote("c-1", null, 0, 40, null)?.title)
    }

    @Test
    fun merge_remote_never_lifts_a_tombstone_or_lets_a_title_revive_it() {
        val directory = Files.createTempDirectory("hopa-chat-merge-deleted")
        val path = directory.resolve("conversations.json")
        val store = ChatStore(path)

        store.mergeRemote("c-1", "Live", 0, 10, ChatMessage("m-1", "user", "hi", 1))
        val deleted = store.mergeRemote("c-1", null, deletedAt = 99, updatedAt = 20, message = null)
        assertEquals(99L, deleted?.deletedAt)
        assertEquals("Live", deleted?.title)

        val revived = store.mergeRemote("c-1", "Back", deletedAt = 0, updatedAt = 30, message = null)
        assertEquals(99L, revived?.deletedAt)
        assertEquals("Live", revived?.title)
        assertEquals(30L, revived?.updatedAt)

        assertFalse(store.list().any { it.id == "c-1" })
        assertTrue(store.allWithDeleted().any { it.id == "c-1" })
        assertTrue(ChatStore(path).allWithDeleted().single { it.id == "c-1" }.deletedAt > 0)
        assertNull(store.get("missing"))
    }
}
