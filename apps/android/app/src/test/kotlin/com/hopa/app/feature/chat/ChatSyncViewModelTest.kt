package com.hopa.app.feature.chat

import android.content.Context
import com.hopa.agent.turn.TurnOutcome
import com.hopa.agent.turn.TurnRequest
import com.hopa.capabilities.voice.VoiceRecorder
import com.hopa.contracts.approval.ApprovalRequest
import com.hopa.contracts.chat.Attachment
import com.hopa.contracts.chat.ChatMessage
import com.hopa.contracts.chat.Conversation
import com.hopa.contracts.task.TaskItem
import com.hopa.data.store.DbRunHistory
import com.hopa.feature.chat.ChatDependencies
import com.hopa.feature.chat.ChatViewModel
import com.hopa.observation.source.ScreenSourceDevice
import com.hopa.runtime.RunGate
import com.hopa.stores.AppSettings
import com.hopa.stores.ConversationStore
import com.hopa.stores.InMemoryConversationStore
import com.hopa.stores.SettingsRepository
import com.hopa.stores.SkillStore
import com.hopa.app.link.sync.FakeSyncSettings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ChatSyncViewModelTest {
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
    fun `a remote tombstone closes the open chat and blocks a new turn`() = runTest(dispatcher) {
        val deps = FakeChatDependencies()
        val thread = deps.conversations.create()
        deps.conversations.append(thread.id, ChatMessage("m-1", "user", "hi", 1))
        deps.conversations.append(thread.id, ChatMessage("m-2", "assistant", "hello", 2))
        val viewModel = ChatViewModel(deps)
        advanceUntilIdle()
        assertEquals(thread.id, viewModel.state.value.current?.id)

        deps.conversations.adopt(
            Conversation(id = thread.id, title = "", updatedAt = 5, deletedAt = 99),
        )
        deps.changes.emit(thread.id)
        advanceUntilIdle()

        assertNull(viewModel.state.value.current)
        assertEquals(0, viewModel.state.value.conversations.size)

        viewModel.onInput("still there?")
        viewModel.send()
        advanceUntilIdle()

        // Nothing is appended into a thread a peer deleted.
        assertEquals(2, deps.conversations.allWithDeleted().single { it.id == thread.id }.messages.size)
        assertNull(viewModel.state.value.error)
    }

    @Test
    fun `undoing a turn is refused while the backend owns chats`() = runTest(dispatcher) {
        val deps = FakeChatDependencies()
        val thread = deps.conversations.create()
        deps.conversations.append(thread.id, ChatMessage("m-1", "user", "hi", 1))
        deps.conversations.append(thread.id, ChatMessage("m-2", "assistant", "hello", 2))
        deps.backendOwns = true
        val viewModel = ChatViewModel(deps)
        advanceUntilIdle()

        viewModel.undoLast()
        advanceUntilIdle()

        assertEquals(2, deps.conversations.allWithDeleted().single { it.id == thread.id }.messages.size)
        assertEquals(
            ChatViewModel.UNDO_TURN_WHILE_SYNCED,
            viewModel.state.value.error,
        )
    }

    @Test
    fun `undoing a turn still works without a backend owner`() = runTest(dispatcher) {
        val deps = FakeChatDependencies()
        val thread = deps.conversations.create()
        deps.conversations.append(thread.id, ChatMessage("m-1", "user", "hi", 1))
        deps.conversations.append(thread.id, ChatMessage("m-2", "assistant", "hello", 2))
        val viewModel = ChatViewModel(deps)
        advanceUntilIdle()

        viewModel.undoLast()
        advanceUntilIdle()

        assertEquals(0, deps.conversations.allWithDeleted().single { it.id == thread.id }.messages.size)
        assertNull(viewModel.state.value.error)
    }
}

/** The chat screen's dependencies, with only the fields these tests touch. */
private class FakeChatDependencies : ChatDependencies {
    override val conversations: ConversationStore = InMemoryConversationStore()
    override val settings: SettingsRepository = FakeSyncSettings(device = "d1")
    override val selectedConversation = MutableStateFlow<String?>(null)
    override val pendingAttachment = MutableStateFlow<Attachment?>(null)
    override val pendingNotice = MutableStateFlow<String?>(null)
    override val pendingVoice = MutableStateFlow(false)
    override val pendingGoals = Channel<String>(Channel.UNLIMITED)
    override val pendingSays = Channel<String>(Channel.CONFLATED)
    override val pendingApproval: StateFlow<ApprovalRequest?> = MutableStateFlow(null)
    override val tasks: StateFlow<List<TaskItem>> = MutableStateFlow(emptyList())
    override val localTokens: Flow<String> = emptyFlow()

    val changes = MutableSharedFlow<String>(extraBufferCapacity = 8)
    override val conversationChanges: Flow<String> = changes

    /** What SyncOwnership would answer for this phone. */
    var backendOwns = false

    override suspend fun backendOwnsChats(): Boolean = backendOwns

    override val context: Context get() = error("unused in this test")
    override val runHistory: DbRunHistory get() = error("unused in this test")
    override val skills: SkillStore get() = error("unused in this test")
    override val runGate: RunGate get() = error("unused in this test")
    override val voice: VoiceRecorder get() = error("unused in this test")
    override val surfaces: suspend (AppSettings) -> ScreenSourceDevice
        get() = error("unused in this test")

    override fun graphTarget(goal: String): com.hopa.decision.graph.GraphTarget? = null
    override fun resolveApproval(allow: Boolean) = Unit
    override fun canStartTask(): Boolean = false
    override fun startTask(goal: String) = Unit
    override fun dismissTask(id: String) = Unit
    override suspend fun deleteAttachment(attachment: Attachment) = Unit
    override fun planRequest(goal: String, runId: String, traceId: String): TurnRequest =
        error("unused in this test")

    override suspend fun request(
        goal: String,
        device: ScreenSourceDevice,
        settings: AppSettings,
        runId: String,
        traceId: String,
        history: List<com.hopa.contracts.model.ModelMessage>,
        onProgress: ((String) -> Unit)?,
        appPlan: com.hopa.agent.plan.AppPlan?,
    ): TurnRequest = error("unused in this test")

    override suspend fun textRequest(
        goal: String,
        settings: AppSettings,
        runId: String,
        traceId: String,
        history: List<com.hopa.contracts.model.ModelMessage>,
        onProgress: ((String) -> Unit)?,
    ): TurnRequest = error("unused in this test")

    override suspend fun runTurn(request: TurnRequest, isCancelled: () -> Boolean): TurnOutcome =
        error("unused in this test")

    override suspend fun speak(text: String): Boolean = false
    override suspend fun transcribe(wav: ByteArray): String? = null
    override fun useGate(trustedApps: Collection<String>, autonomous: Boolean) = Unit
    override fun useDecisions(mode: String, shadow: Boolean) = Unit
    override fun stopTurn() = Unit
    override suspend fun onDeviceModelName(): String = ""
    override fun bringToFront() = Unit
    override fun releaseSurfaces() = Unit
    override fun isForeground(): Boolean = true
    override fun postAnswer(text: String) = Unit
    override fun startRunService() = Unit
    override fun stopRunService() = Unit
}
