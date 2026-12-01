package com.hopa.feature.conversations

import androidx.lifecycle.ViewModel
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import androidx.lifecycle.viewModelScope
import com.hopa.feature.conversations.ConversationsDependencies
import com.hopa.contracts.chat.Conversation
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

@HiltViewModel
class ConversationsViewModel @Inject constructor(
    private val container: ConversationsDependencies,
) : ViewModel() {
    private val _state = MutableStateFlow(ConversationsUiState())
    val state: StateFlow<ConversationsUiState> = _state.asStateFlow()
    private var lastDeleted: String? = null

    init {
        load()
        // A backend pass changed some thread; the sheet's next open must not
        // show the copy it loaded at launch.
        viewModelScope.launch {
            container.conversationChanges.collect { load() }
        }
    }

    fun onQuery(value: String) {
        _state.update { it.copy(query = value) }
        load()
    }

    fun newChat(onCreated: (String) -> Unit) {
        viewModelScope.launch {
            val conversation = container.conversations.create()
            container.selectedConversation.value = conversation.id
            container.settings.update { it.copy(selectedConversation = conversation.id) }
            onCreated(conversation.id)
        }
    }

    fun select(id: String) {
        container.selectedConversation.value = id
        viewModelScope.launch {
            container.settings.update { it.copy(selectedConversation = id) }
        }
    }

    fun rename(id: String, title: String) {
        val clean = title.trim()
        if (clean.isEmpty()) {
            return
        }
        viewModelScope.launch {
            container.conversations.rename(id, clean)
            load()
        }
    }

    fun delete(id: String) {
        viewModelScope.launch {
            lastDeleted = id
            container.conversations.delete(id)
            load()
        }
    }

    fun undoDelete() {
        val id = lastDeleted ?: return
        viewModelScope.launch {
            // v0 tombstones are final and restore reuses the tombstone's op id,
            // which the server dedupes; a local undo would come back on the next
            // pull. Refuse it while the backend log owns chats.
            if (container.backendOwnsChats()) {
                _state.update { it.copy(message = UNDO_DELETE_WHILE_SYNCED) }
                return@launch
            }
            container.conversations.restore(id)
            lastDeleted = null
            load()
        }
    }

    fun setPinned(conversation: Conversation, pinned: Boolean) {
        viewModelScope.launch {
            container.conversations.setPinned(conversation.id, pinned)
            load()
        }
    }

    fun archive(id: String) {
        viewModelScope.launch {
            container.conversations.archive(id)
            load()
        }
    }

    fun deleteAll() {
        viewModelScope.launch {
            container.conversations.deleteAll()
            load()
        }
    }

    /** Pull chats through the bridge; the result is one message for the sheet. */
    fun sync() {
        if (_state.value.syncing) {
            return
        }
        viewModelScope.launch {
            _state.update { it.copy(syncing = true) }
            val message = runCatching {
                val outcome = container.syncChats()
                    ?: return@runCatching "Set a bridge first (Capabilities > Act > My computer)"
                val deleted = if (outcome.tombstoned > 0) {
                    ", ${outcome.tombstoned} deleted"
                } else {
                    ""
                }
                val skipped = if (outcome.skipped > 0) {
                    ", ${outcome.skipped} too long to sync"
                } else {
                    ""
                }
                // A remote op the engine could not use is reported too: the log
                // moves past it, so silence would look like a clean sync.
                val dropped = if (outcome.skippedRemote > 0) {
                    ", ${outcome.skippedRemote} skipped"
                } else {
                    ""
                }
                "Synced: ${outcome.adopted} chats$deleted$skipped$dropped"
            }.getOrElse { error -> "Sync failed: ${error.message}" }
            load()
            _state.update { it.copy(syncing = false, message = message) }
        }
    }

    fun clearMessage() {
        _state.update { it.copy(message = null) }
    }

    private fun load() {
        viewModelScope.launch {
            _state.update { it.copy(loading = true, error = null) }
            runCatching {
                container.conversations.search(_state.value.query)
            }.onSuccess { conversations ->
                _state.update {
                    it.copy(conversations = conversations, loading = false)
                }
            }.onFailure { error ->
                _state.update {
                    it.copy(loading = false, error = error.message ?: "Could not load chats")
                }
            }
        }
    }

    companion object {
        /** Shown when undo-delete is refused because the backend log owns chats. */
        const val UNDO_DELETE_WHILE_SYNCED =
            "Deleted chats stay deleted across your devices"
    }
}
