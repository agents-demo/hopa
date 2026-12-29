package com.hopa.feature.chat

import android.content.Context
import com.hopa.agent.turn.TurnOutcome
import com.hopa.agent.turn.TurnRequest
import com.hopa.capabilities.voice.VoiceRecorder
import com.hopa.contracts.approval.ApprovalRequest
import com.hopa.contracts.chat.Attachment
import com.hopa.contracts.task.TaskItem
import com.hopa.data.store.DbRunHistory
import com.hopa.observation.source.ScreenSourceDevice
import com.hopa.runtime.RunGate
import com.hopa.stores.AppSettings
import com.hopa.stores.ConversationStore
import com.hopa.stores.InMemoryUsageMemory
import com.hopa.stores.SettingsRepository
import com.hopa.stores.SkillStore
import com.hopa.stores.UsageMemoryStore
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.emptyFlow

/** What the chat screen needs: one turn, the tasks beside it, and the prompt gate. */
interface ChatDependencies {
    val context: Context
    val conversations: ConversationStore
    val settings: SettingsRepository
    val selectedConversation: MutableStateFlow<String?>
    val pendingAttachment: MutableStateFlow<Attachment?>
    val pendingNotice: MutableStateFlow<String?>
    /**
     * True when the app was opened by the "Ask by voice" shortcut; the chat
     * consumes it and opens the microphone instead of the keyboard.
     */
    val pendingVoice: MutableStateFlow<Boolean>
    val pendingGoals: Channel<String>

    /**
     * Words dictated on the watch. Unlike [pendingGoals] these are sent as a
     * turn, not parked in the composer: the person is not holding the phone.
     */
    val pendingSays: Channel<String>

    /**
     * The one-line answer for a watch that was watching the run. A host with
     * no watch does nothing.
     */
    fun publishWatchResult(text: String) = Unit
    val runHistory: DbRunHistory
    val skills: SkillStore
    /** A client with no memory still gets an empty one instead of a crash. */
    val usage: UsageMemoryStore get() = InMemoryUsageMemory()
    val runGate: RunGate
    val surfaces: suspend (AppSettings) -> ScreenSourceDevice
    val voice: VoiceRecorder
    val helperStatus: StateFlow<com.hopa.capabilities.display.client.HelperStatus>
        get() = MutableStateFlow(com.hopa.capabilities.display.client.HelperStatus.Stopped)

    val pendingApproval: StateFlow<ApprovalRequest?>
    val tasks: StateFlow<List<TaskItem>>

    /** Pieces of an on-device answer as they are produced; empty for cloud. */
    val localTokens: kotlinx.coroutines.flow.Flow<String>

    /**
     * Thread ids a backend sync changed, or `""` for all. Empty when no
     * backend sync is wired, so a build or test without one is unchanged.
     */
    val conversationChanges: Flow<String> get() = emptyFlow()

    /**
     * True while a backend op log owns chat merge. A local undo cannot reach
     * the other devices then, so the action is refused with an explanation.
     */
    suspend fun backendOwnsChats(): Boolean = false

    /** Where a graph would go before any screen is read, or null. */
    fun graphTarget(goal: String): com.hopa.decision.graph.GraphTarget?

    fun resolveApproval(allow: Boolean)

    fun canStartTask(): Boolean

    fun startTask(goal: String)

    fun dismissTask(id: String)

    suspend fun deleteAttachment(attachment: Attachment)

    /** Copy a picked or captured file into the composer, replacing the old one. */
    suspend fun intakeAttachment(uri: android.net.Uri, hint: String?) = Unit

    fun planRequest(goal: String, runId: String, traceId: String): TurnRequest

    suspend fun request(
        goal: String,
        device: ScreenSourceDevice,
        settings: AppSettings,
        runId: String,
        traceId: String,
        history: List<com.hopa.contracts.model.ModelMessage> = emptyList(),
        onProgress: ((String) -> Unit)? = null,
        appPlan: com.hopa.agent.plan.AppPlan? = null,
    ): TurnRequest

    /** A text-only message: one model answer, no screen and no actions. */
    suspend fun textRequest(
        goal: String,
        settings: AppSettings,
        runId: String,
        traceId: String,
        history: List<com.hopa.contracts.model.ModelMessage> = emptyList(),
        onProgress: ((String) -> Unit)? = null,
    ): TurnRequest

    suspend fun runTurn(
        request: TurnRequest,
        isCancelled: () -> Boolean = { false },
    ): TurnOutcome

    suspend fun speak(text: String): Boolean

    suspend fun transcribe(wav: ByteArray): String?

    fun useGate(trustedApps: Collection<String>, autonomous: Boolean = false)

    /** Use these decision settings for the steps of the turns that start now. */
    fun useDecisions(mode: String, shadow: Boolean)

    /** Ask the running turn to stop and abort a native decode if one is running. */
    fun stopTurn()

    /** The model label for the receipt, including the installed file's name. */
    suspend fun onDeviceModelName(): String

    fun bringToFront()

    fun releaseSurfaces()

    fun isForeground(): Boolean

    fun postAnswer(text: String)

    fun startRunService()

    fun stopRunService()

    /** Refresh the ongoing run notification while the turn moves on. */
    fun updateRun(text: String) = Unit
}
