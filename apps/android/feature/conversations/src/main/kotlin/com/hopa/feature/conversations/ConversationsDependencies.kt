package com.hopa.feature.conversations

import com.hopa.stores.ConversationStore
import com.hopa.stores.SettingsRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow

/** What the chats sheet and its ViewModel read and write. */
interface ConversationsDependencies {
    val conversations: ConversationStore
    val settings: SettingsRepository
    val selectedConversation: MutableStateFlow<String?>

    /** Null when no bridge is configured; throws when the sync itself fails. */
    suspend fun syncChats(): ChatSyncOutcome?

    /**
     * Thread ids a backend sync changed, or `""` for all. Empty when no
     * backend sync is wired, so a test double is unchanged.
     */
    val conversationChanges: Flow<String> get() = emptyFlow()

    /**
     * True while a backend op log owns chat merge. A restored tombstone could
     * not reach the other devices then, so the action is refused.
     */
    suspend fun backendOwnsChats(): Boolean = false
}
