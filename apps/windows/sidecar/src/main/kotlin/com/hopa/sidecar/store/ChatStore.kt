package com.hopa.sidecar.store

import com.hopa.contracts.chat.Attachment
import com.hopa.contracts.chat.ChatMessage
import com.hopa.contracts.chat.Conversation
import java.nio.file.Files
import java.nio.file.Path
import java.util.UUID
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

/** W1: one JSON file of conversations; SQLite comes when it hurts. */
class ChatStore(path: Path) {
    private val file: Path = path
    private val json = Json {
        prettyPrint = true
        ignoreUnknownKeys = true
        encodeDefaults = true
    }
    private var conversations: MutableList<Conversation> = load()

    /**
     * The last write's failure, or null when it landed. Sync reads it after a
     * pull: a merge that did not reach disk must not be covered by an advanced
     * cursor, or a restart would lose the op and never pull it again.
     */
    @Volatile
    var lastSaveFailure: Throwable? = null
        private set

    @Synchronized
    fun list(includeArchived: Boolean = false): List<Conversation> =
        conversations
            .filter { it.deletedAt == 0L && (includeArchived || it.archivedAt == 0L) }
            .sortedWith(
                compareByDescending<Conversation> { it.pinned }
                    .thenByDescending { it.updatedAt },
            )

    /**
     * Every row, tombstones included. Sync needs them to dedupe a turn for a
     * deleted thread and to push the tombstone itself.
     */
    @Synchronized
    fun allWithDeleted(): List<Conversation> = conversations.toList()

    @Synchronized
    fun get(id: String): Conversation? = conversations.firstOrNull { it.id == id }

    @Synchronized
    fun create(): Conversation {
        val now = System.currentTimeMillis()
        val conversation = Conversation(id = "c-${UUID.randomUUID()}", title = "New chat", updatedAt = now)
        conversations.add(conversation)
        save()
        return conversation
    }

    @Synchronized
    fun append(
        conversationId: String,
        role: String,
        text: String,
        attachment: Attachment? = null,
    ): Conversation? {
        val index = conversations.indexOfFirst { it.id == conversationId }
        if (index < 0) {
            return null
        }

        val conversation = conversations[index]
        val now = System.currentTimeMillis()
        val message = ChatMessage(
            id = "m-$now-${UUID.randomUUID().toString().take(6)}",
            role = role,
            text = text,
            timestamp = now,
            attachment = attachment,
        )
        val title = if (conversation.title == "New chat" && role == "user" && text.isNotBlank()) {
            text.take(40)
        } else {
            conversation.title
        }
        val updated = conversation.copy(
            title = title,
            messages = conversation.messages + message,
            updatedAt = now,
        )
        conversations[index] = updated
        save()
        return updated
    }

    @Synchronized
    fun rename(conversationId: String, title: String): Conversation? {
        val index = conversations.indexOfFirst { it.id == conversationId }
        if (index < 0) {
            return null
        }
        val updated = conversations[index].copy(title = title.trim().take(80), updatedAt = System.currentTimeMillis())
        conversations[index] = updated
        save()
        return updated
    }

    @Synchronized
    fun delete(conversationId: String): Boolean {
        val index = conversations.indexOfFirst { it.id == conversationId }
        if (index < 0) {
            return false
        }
        conversations[index] = conversations[index].copy(
            deletedAt = System.currentTimeMillis(),
            updatedAt = System.currentTimeMillis(),
        )
        save()
        return true
    }

    @Synchronized
    fun setPinned(conversationId: String, pinned: Boolean): Conversation? {
        val index = conversations.indexOfFirst { it.id == conversationId }
        if (index < 0) {
            return null
        }
        val updated = conversations[index].copy(pinned = pinned, updatedAt = System.currentTimeMillis())
        conversations[index] = updated
        save()
        return updated
    }

    @Synchronized
    fun setArchived(conversationId: String, archived: Boolean): Conversation? {
        val index = conversations.indexOfFirst { it.id == conversationId }
        if (index < 0) {
            return null
        }
        val updated = conversations[index].copy(
            archivedAt = if (archived) System.currentTimeMillis() else 0L,
            updatedAt = System.currentTimeMillis(),
        )
        conversations[index] = updated
        save()
        return updated
    }

    @Synchronized
    fun search(query: String): List<Conversation> {
        val needle = query.trim()
        if (needle.isEmpty()) {
            return list()
        }
        return list().filter { conversation ->
            conversation.title.contains(needle, ignoreCase = true) ||
                conversation.messages.any { it.text.contains(needle, ignoreCase = true) }
        }
    }

    /**
     * Applies one remote thread or turn, in server `seq` order, so arrival is the
     * last-writer-wins order for a title.
     *
     * The store owns the rules that need local state: a message is deduped by id
     * and kept in `timestamp` order (a backfill or an out-of-order peer still
     * lands chronologically), a blank or absent title keeps the stored one, and a
     * tombstone is final — a later title never revives the row.
     */
    @Synchronized
    fun mergeRemote(
        conversationId: String,
        title: String?,
        deletedAt: Long,
        updatedAt: Long,
        message: ChatMessage?,
    ): Conversation? {
        val index = conversations.indexOfFirst { it.id == conversationId }
        val existing = conversations.getOrNull(index)
        val tombstoned = maxOf(existing?.deletedAt ?: 0L, deletedAt) > 0L
        val nextTitle = when {
            tombstoned -> existing?.title ?: NEW_CHAT
            !title.isNullOrBlank() -> title.trim().take(MAX_TITLE_LENGTH)
            else -> existing?.title ?: NEW_CHAT
        }
        val messages = existing?.messages.orEmpty().toMutableList()
        if (message != null && messages.none { it.id == message.id }) {
            messages.add(message)
            messages.sortWith(compareBy<ChatMessage>({ it.timestamp }, { it.id }))
        }
        val merged = Conversation(
            id = conversationId,
            title = nextTitle,
            messages = messages,
            updatedAt = maxOf(existing?.updatedAt ?: 0L, updatedAt),
            deletedAt = maxOf(existing?.deletedAt ?: 0L, deletedAt),
            pinned = existing?.pinned ?: false,
            archivedAt = existing?.archivedAt ?: 0L,
        )
        if (index < 0) {
            conversations.add(merged)
        } else {
            conversations[index] = merged
        }
        save()
        return merged
    }

    private fun load(): MutableList<Conversation> {
        if (!Files.exists(file)) {
            return mutableListOf()
        }
        return runCatching {
            json.decodeFromString(ListSerializer(Conversation.serializer()), Files.readString(file))
                .toMutableList()
        }.getOrElse { mutableListOf() }
    }

    private fun save() {
        lastSaveFailure = runCatching {
            Files.createDirectories(file.parent)
            Files.writeString(file, json.encodeToString(ListSerializer(Conversation.serializer()), conversations))
        }.exceptionOrNull()
    }

    private companion object {
        /** The placeholder title of a fresh chat; a blank remote title keeps it. */
        const val NEW_CHAT = "New chat"

        /** The same cap `rename` applies, so a remote title cannot grow a row. */
        const val MAX_TITLE_LENGTH = 80
    }
}
