package com.hopa.app.link.sync

import com.hopa.contracts.chat.ChatMessage
import com.hopa.contracts.chat.Conversation
import com.hopa.stores.ConversationStore

/**
 * A [ConversationStore] that tells [BackendSync] after each local write, so a
 * turn, rename or delete reaches the PC without waiting for the next launch.
 * Remote merges arrive through [ConversationStore.adopt], which does not
 * notify; a synced thread therefore cannot re-trigger a push on its own.
 */
internal class SyncedConversationStore(
    private val inner: ConversationStore,
    private val onTurn: (String) -> Unit,
    private val onRename: (String) -> Unit,
    private val onDelete: (String) -> Unit,
) : ConversationStore by inner {
    override suspend fun append(id: String, message: ChatMessage) {
        inner.append(id, message)
        onTurn(id)
    }

    override suspend fun rename(id: String, title: String) {
        inner.rename(id, title)
        onRename(id)
    }

    override suspend fun delete(id: String) {
        inner.delete(id)
        onDelete(id)
    }
}
