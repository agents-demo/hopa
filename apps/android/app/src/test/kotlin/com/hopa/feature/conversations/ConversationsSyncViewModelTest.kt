package com.hopa.feature.conversations

import com.hopa.contracts.chat.ChatMessage
import com.hopa.stores.ConversationStore
import com.hopa.stores.InMemoryConversationStore
import com.hopa.stores.SettingsRepository
import com.hopa.app.link.sync.FakeSyncSettings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ConversationsSyncViewModelTest {
    private val dispatcher = StandardTestDispatcher()

    @BeforeEach
    fun setUp() {
        Dispatchers.setMain(dispatcher)
    }

    @AfterEach
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `undoing a delete is refused while the backend owns chats`() = runTest(dispatcher) {
        val deps = FakeConversationsDependencies()
        val thread = deps.conversations.create()
        deps.conversations.append(thread.id, ChatMessage("m-1", "user", "hi", 1))
        deps.backendOwns = true
        val viewModel = ConversationsViewModel(deps)
        advanceUntilIdle()

        viewModel.delete(thread.id)
        advanceUntilIdle()
        assertTrue(viewModel.state.value.conversations.isEmpty())

        viewModel.undoDelete()
        advanceUntilIdle()

        // The tombstone is final: a v0 restore could not reach the other devices.
        assertTrue(deps.conversations.allWithDeleted().single { it.id == thread.id }.deletedAt > 0)
        assertEquals(
            ConversationsViewModel.UNDO_DELETE_WHILE_SYNCED,
            viewModel.state.value.message,
        )
    }

    @Test
    fun `a sync with an oversize turn says so`() = runTest(dispatcher) {
        val deps = FakeConversationsDependencies()
        deps.outcome = ChatSyncOutcome(adopted = 2, tombstoned = 0, skipped = 1)
        val viewModel = ConversationsViewModel(deps)
        advanceUntilIdle()

        viewModel.sync()
        advanceUntilIdle()

        assertEquals("Synced: 2 chats, 1 too long to sync", viewModel.state.value.message)
    }

    @Test
    fun `a sync that skipped remote ops says so`() = runTest(dispatcher) {
        val deps = FakeConversationsDependencies()
        deps.outcome = ChatSyncOutcome(adopted = 1, tombstoned = 0, skippedRemote = 2)
        val viewModel = ConversationsViewModel(deps)
        advanceUntilIdle()

        viewModel.sync()
        advanceUntilIdle()

        assertEquals("Synced: 1 chats, 2 skipped", viewModel.state.value.message)
    }

    @Test
    fun `a sync with no remote skips does not say skipped`() = runTest(dispatcher) {
        val deps = FakeConversationsDependencies()
        deps.outcome = ChatSyncOutcome(adopted = 3, tombstoned = 0)
        val viewModel = ConversationsViewModel(deps)
        advanceUntilIdle()

        viewModel.sync()
        advanceUntilIdle()

        assertEquals("Synced: 3 chats", viewModel.state.value.message)
    }

    @Test
    fun `undoing a delete still works without a backend owner`() = runTest(dispatcher) {
        val deps = FakeConversationsDependencies()
        val thread = deps.conversations.create()
        deps.conversations.append(thread.id, ChatMessage("m-1", "user", "hi", 1))
        val viewModel = ConversationsViewModel(deps)
        advanceUntilIdle()

        viewModel.delete(thread.id)
        advanceUntilIdle()
        viewModel.undoDelete()
        advanceUntilIdle()

        assertEquals(0, deps.conversations.allWithDeleted().single { it.id == thread.id }.deletedAt)
    }
}

private class FakeConversationsDependencies : ConversationsDependencies {
    override val conversations: ConversationStore = InMemoryConversationStore()
    override val settings: SettingsRepository = FakeSyncSettings(device = "d1")
    override val selectedConversation = MutableStateFlow<String?>(null)
    override val conversationChanges: Flow<String> = emptyFlow()

    var backendOwns = false

    override suspend fun backendOwnsChats(): Boolean = backendOwns

    var outcome: ChatSyncOutcome? = null

    override suspend fun syncChats(): ChatSyncOutcome? = outcome
}
