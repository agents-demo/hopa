package com.hopa.feature.chat

import androidx.lifecycle.ViewModel
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import androidx.lifecycle.viewModelScope
import com.hopa.feature.chat.ChatDependencies
import com.hopa.contracts.model.ModelMessage
import com.hopa.observation.produce.ScreenPath
import com.hopa.contracts.chat.Attachment
import com.hopa.contracts.chat.AttachmentRules
import com.hopa.contracts.chat.ChatMessage
import com.hopa.contracts.task.TaskItem
import com.hopa.stores.AppSettings
import com.hopa.agent.turn.TurnOutcome
import com.hopa.agent.turn.TurnSource
import java.util.UUID
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import com.hopa.privacy.TurnLog
import com.hopa.privacy.TurnLogEntry
import com.hopa.runtime.RunSource

@HiltViewModel
class ChatViewModel @Inject constructor(
    private val container: ChatDependencies,
) : ViewModel() {
    private val _state = MutableStateFlow(ChatUiState())
    val state: StateFlow<ChatUiState> = _state.asStateFlow()

    /** The queue beside the composer, and the switch the screen reads. */
    val tasks: StateFlow<List<TaskItem>> = container.tasks
    val settings: StateFlow<AppSettings> = container.settings.settings
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), AppSettings())

    /**
     * Set when the app was opened through "Ask by voice"; the screen opens the
     * microphone once and then clears it.
     */
    private val _autoVoice = MutableStateFlow(false)
    val autoVoice: StateFlow<Boolean> = _autoVoice.asStateFlow()

    fun consumeAutoVoice() {
        _autoVoice.value = false
    }

    init {
        viewModelScope.launch {
            container.pendingVoice.collect { wanted ->
                if (wanted) {
                    container.pendingVoice.value = false
                    _autoVoice.value = true
                }
            }
        }
        viewModelScope.launch {
            container.localTokens.collect { piece ->
                if (_state.value.busy) {
                    _state.update { state -> state.copy(liveText = state.liveText + piece) }
                }
            }
        }
        // A goal handed over from the shell arrives prefilled. The person
        // reviews it and presses send: an exported intent must not start a turn
        // on its own.
        viewModelScope.launch {
            for (goal in container.pendingGoals) {
                prefill(goal)
            }
        }
        viewModelScope.launch { load() }
        // Dictation from the watch is a turn, not a draft: the person is on the
        // other side of the room and cannot press send.
        viewModelScope.launch {
            for (say in container.pendingSays) {
                if (say.isNotBlank()) {
                    sendQuick(say)
                }
            }
        }
        viewModelScope.launch {
            container.pendingApproval.collect { request ->
                _state.update { it.copy(pendingApproval = request) }
                // The run drives another app, so the approval sheet is behind
                // it: bring HOPA forward instead of waiting for the timeout.
                if (request != null && !container.isForeground()) {
                    container.bringToFront()
                }
            }
        }
        viewModelScope.launch {
            container.pendingAttachment.collect { attachment ->
                if (attachment?.path != _state.value.attachment?.path) {
                    _state.update { it.copy(attachment = attachment) }
                }
            }
        }
        viewModelScope.launch {
            container.pendingNotice.collect { notice ->
                _state.update { it.copy(attachmentNotice = notice) }
            }
        }
        viewModelScope.launch {
            container.selectedConversation.collect { id ->
                if (id == null || id == _state.value.current?.id) {
                    return@collect
                }
                val all = container.conversations.all()
                val selected = all.firstOrNull { it.id == id } ?: return@collect
                _state.update {
                    it.copy(
                        current = selected,
                        conversations = all,
                        options = emptyList(),
                        needsApproval = false,
                    )
                }
            }
        }
        // A pass elsewhere changed the store. Refresh the open thread and the
        // list, but never touch `busy`: a sync must not clear a running turn.
        viewModelScope.launch {
            container.conversationChanges.collect { threadId ->
                val currentId = _state.value.current?.id
                val all = container.conversations.all()
                val touchesCurrent = threadId.isBlank() || threadId == currentId
                val refreshed = if (touchesCurrent) {
                    all.firstOrNull { it.id == currentId }
                } else {
                    null
                }
                _state.update { state ->
                    state.copy(
                        conversations = all,
                        // A remote tombstone removes the thread from `all()`; the
                        // open chat must close rather than stay writable.
                        current = if (touchesCurrent) refreshed else state.current,
                    )
                }
            }
        }
    }

    fun onInput(value: String) {
        _state.update {
            it.copy(input = value, sharedActions = com.hopa.catalog.share.SharedText.actions(value))
        }
    }

    /** A deep link or a shared selection lands in the composer, never sent. */
    fun prefill(text: String) {
        val value = text.trim()
        _state.update {
            it.copy(input = value, sharedActions = com.hopa.catalog.share.SharedText.actions(value))
        }
    }

    // ── Voice ─────────────────────────────────────────────────────────────────

    fun startVoice() {
        if (_state.value.busy || _state.value.recording) {
            return
        }
        if (!container.voice.hasPermission()) {
            _state.update { it.copy(voiceError = "Microphone permission is off") }
            return
        }
        if (!container.voice.start()) {
            _state.update { it.copy(voiceError = "Could not start the microphone") }
            return
        }
        _state.update { it.copy(recording = true, voiceError = null) }
    }

    fun stopVoice() {
        if (!_state.value.recording) {
            return
        }
        _state.update { it.copy(recording = false, transcribing = true) }
        viewModelScope.launch {
            val wav = runCatching { container.voice.stop() }.getOrNull()
            if (wav == null) {
                _state.update { it.copy(transcribing = false, voiceError = "Nothing was recorded") }
                return@launch
            }
            val result = runCatching { container.transcribe(wav) }
            val text = result.getOrNull()
            _state.update {
                it.copy(
                    transcribing = false,
                    input = text?.takeIf { value -> value.isNotBlank() } ?: it.input,
                    voiceError = when {
                        result.isFailure -> "Voice failed: ${result.exceptionOrNull()?.message}"
                        text == null -> "Connect the bridge to dictate"
                        text.isBlank() -> "I did not catch that"
                        else -> null
                    },
                )
            }
        }
    }

    fun dismissVoiceError() {
        _state.update { it.copy(voiceError = null) }
    }

    /** Read a reply through the PC voice or Android TTS. */
    fun speak(text: String) {
        if (text.isBlank()) {
            return
        }
        viewModelScope.launch { container.speak(text) }
    }

    // ── Conversation management ───────────────────────────────────────────────

    fun newChat() {
        viewModelScope.launch {
            val created = container.conversations.create()
            container.selectedConversation.value = created.id
            container.settings.update { it.copy(selectedConversation = created.id) }
            _state.update {
                it.copy(
                    current = created,
                    conversations = container.conversations.all(),
                    input = "",
                    error = null,
                    options = emptyList(),
                    needsApproval = false,
                    sharedActions = emptyList(),
                )
            }
        }
    }

    fun delete(id: String) {
        viewModelScope.launch {
            container.conversations.delete(id)
            load()
        }
    }

    fun rename(id: String, title: String) {
        viewModelScope.launch {
            container.conversations.rename(id, title)
            load()
        }
    }

    /** Remove the last exchange from the thread. */
    fun undoLast() {
        if (_state.value.busy) {
            return
        }
        val conversation = _state.value.current ?: return
        if (conversation.messages.size < 2) {
            return
        }
        viewModelScope.launch {
            // v0 has no turn.delete op: a local undo would be re-delivered by
            // the next pull, so the action is refused while the log owns chats.
            if (container.backendOwnsChats()) {
                _state.update { it.copy(error = UNDO_TURN_WHILE_SYNCED) }
                return@launch
            }
            container.conversations.dropLastExchange(conversation.id)
            val all = container.conversations.all()
            _state.update {
                it.copy(
                    current = all.firstOrNull { item -> item.id == conversation.id },
                    conversations = all,
                )
            }
        }
    }

    /** Re-run the last user goal without appending the message twice. */
    fun retryLast() {
        if (_state.value.busy) {
            return
        }
        val conversation = _state.value.current ?: return
        val lastUser = conversation.messages.lastOrNull { it.role == "user" } ?: return
        sendText(lastUser.text, appendUser = false)
    }

    // ── Send dispatch ─────────────────────────────────────────────────────────

    fun send() {
        val text = _state.value.input.trim()
        val attachment = _state.value.attachment
        if (text.isEmpty() && attachment == null) {
            return
        }
        if (_state.value.busy) {
            // The main turn is still going. A second goal goes to its own hidden
            // display instead of being dropped on the floor.
            if (text.isNotBlank() && container.canStartTask()) {
                container.startTask(text)
                _state.update { it.copy(input = "", sharedActions = emptyList()) }
            }
            return
        }
        sendText(text, attachment = attachment)
    }

    /** A finished task leaves the chip row. */
    fun dismissTask(id: String) {
        container.dismissTask(id)
    }

    /** A photo from the picker or the camera; the same intake as a share. */
    fun attach(uri: android.net.Uri, hint: String?) {
        viewModelScope.launch { container.intakeAttachment(uri, hint) }
    }

    /** Drop the shared file before it is sent, and remove its bytes. */
    fun discardAttachment() {
        val attachment = _state.value.attachment
        container.pendingAttachment.value = null
        container.pendingNotice.value = null
        _state.update { it.copy(attachment = null, attachmentNotice = null) }
        if (attachment != null) {
            viewModelScope.launch { container.deleteAttachment(attachment) }
        }
    }

    fun dismissAttachmentNotice() {
        container.pendingNotice.value = null
        _state.update { it.copy(attachmentNotice = null) }
    }

    fun sendOption(option: String) {
        sendText(option)
    }

    fun sendQuick(text: String) {
        sendText(text)
    }

    private var planApprovedFor = ""
    private var pendingGoal = ""
    private var pendingAppPlan: com.hopa.agent.plan.AppPlan? = null

    /** The person read the plan; run exactly that goal now. */
    fun approvePlan() {
        val goal = pendingGoal
        val plan = _state.value.pendingPlan
        if (goal.isBlank() || plan == null) {
            return
        }
        planApprovedFor = goal
        _state.update { it.copy(pendingPlan = null) }
        // The message is already in the chat: the plan was read above it.
        sendText(goal, appendUser = false, plan = pendingAppPlan?.approve())
        pendingAppPlan = null
    }

    /** The stop button: the loop checks the gate, the native decode checks its flag. */
    fun stop() {
        // The native decode abort must not run on the main thread: it can block
        // or throw, which showed up as an ANR or a crash on the button.
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            runCatching { container.stopTurn() }
        }
    }

    fun cancelPlan() {
        pendingGoal = ""
        pendingAppPlan = null
        _state.update { it.copy(pendingPlan = null) }
    }

    /** Keep the work as a reusable skill, so the next similar ask starts ahead. */
    fun saveSkill(goal: String, steps: List<String>) {
        if (goal.isBlank() || steps.isEmpty()) {
            return
        }
        viewModelScope.launch {
            val saved = runCatching {
                container.skills.add(
                    trigger = goal.take(80),
                    action = steps.joinToString("\n"),
                )
            }.isSuccess
            if (saved) {
                _state.update { it.copy(savedGoals = it.savedGoals + goal) }
            } else {
                _state.update { it.copy(error = "Could not save the skill.") }
            }
        }
    }

    fun resolveApproval(allow: Boolean) {
        container.resolveApproval(allow)
    }

    // ── Core send loop ────────────────────────────────────────────────────────

    /**
     * What is about to run, said before the first step. Empty means "the model",
     * where the screen already shows the configured model.
     */
    private fun liveLabelFor(goal: String, settings: AppSettings): String {
        if (goal.isBlank() || settings.stepSource == "model") {
            return ""
        }
        if (com.hopa.catalog.routing.AppFunctionIntent.asks(goal)) {
            return ""
        }
        val target = runCatching { container.graphTarget(goal) }.getOrNull()
        return when {
            target != null -> "Anchors \u00B7 ${target.name}"
            settings.stepSource == "graph" -> "Anchors only"
            else -> ""
        }
    }

    private fun sendText(
        text: String,
        attachment: Attachment? = null,
        appendUser: Boolean = true,
        plan: com.hopa.agent.plan.AppPlan? = null,
    ) {
        val conversation = _state.value.current ?: return
        val body = text.ifBlank { attachment?.let(AttachmentRules::describe).orEmpty() }
        val approvedPlan = planApprovedFor.isNotEmpty() && planApprovedFor == body
        if (planApprovedFor.isNotEmpty() && !approvedPlan) {
            planApprovedFor = ""
        }
        // A task delivered to the other device may hold the phone. Two loops on
        // one screen would fight over it and cancel each other. Claim first so a
        // refusal keeps the typed message and attachment in the composer.
        if (!container.runGate.claim(body, com.hopa.runtime.RunSource.CHAT)) {
            _state.update {
                it.copy(error = "HOPA is busy with a task from your other device", busy = false)
            }
            return
        }
        if (approvedPlan) planApprovedFor = ""
        _state.update {
            it.copy(
                input = "",
                busy = true,
                liveText = "",
                liveLabel = liveLabelFor(body, settings.value),
                liveStep = "",
                error = null,
                options = emptyList(),
                needsApproval = false,
                sharedActions = emptyList(),
                attachment = null,
                attachmentNotice = null,
            )
        }
        container.pendingAttachment.value = null
        container.pendingNotice.value = null
        container.startRunService()
        viewModelScope.launch {
            try {
            val now = System.currentTimeMillis()
            if (appendUser) appendUserMessage(conversation.id, body, attachment, now)
            val history = conversation.messages.map { ModelMessage(it.role, it.text) }
            val current = container.settings.settings.first()
            // A graph needs no plan: asking for steps to "open Wi-Fi
            // settings" is slower than following them, and the turn has the
            // same rule before its own plan gate.
            val graphTarget = if (current.stepSource == "model") {
                null
            } else {
                runCatching { container.graphTarget(body) }.getOrNull()
            }
            container.useGate(current.trustedApps.toList())
            container.useDecisions(current.decisionMode, current.shadowDecisions)
            val receiptModel = if (current.provider.equals("on-device", ignoreCase = true)) {
                runCatching { container.onDeviceModelName() }.getOrDefault("on-device")
            } else {
                listOf(current.provider, current.model).filter { it.isNotBlank() }.joinToString("/")
            }
            _state.update {
                it.copy(
                    onDevice = current.provider == "on-device",
                    receiptModel = receiptModel,
                    liveLabel = liveLabelFor(body, current),
                )
            }
            val preferred = ScreenPath.of(current.screenPath)

            // A message that only talks to the assistant ("say OK", a greeting,
            // a plain question) is one model call with no screen. Opening the
            // hidden screen or the device loop for it made a short answer wait
            // on helper timeouts and run taps it never needed.
            if (attachment == null && plan == null &&
                com.hopa.agent.turn.TextOnlyGoal.matches(body)
            ) {
                val request = container.textRequest(
                    goal = body,
                    settings = current,
                    history = history,
                    runId = "run-$now",
                    traceId = UUID.randomUUID().toString(),
                    onProgress = { line ->
                        _state.update { it.copy(liveStep = line) }
                        container.updateRun(line)
                    },
                )
                val outcome = container.runTurn(request) { container.runGate.isCancelled() }
                recordTurn(outcome, body, conversation.id, now, preferred, history)
                return@launch
            }

            // Plan-first gate: show the plan before anything is tapped. A plan
            // asks for steps, so no surface is opened and nothing is observed.
            if (current.planFirst && !approvedPlan && graphTarget == null) {
                val outcome = container.runTurn(
                    container.planRequest(
                        goal = body,
                        runId = "run-$now",
                        traceId = UUID.randomUUID().toString(),
                    ),
                )
                if (outcome.pendingPlan.isEmpty()) {
                    _state.update {
                        it.copy(liveText = "", busy = false, error = outcome.error?.message ?: "No plan came back")
                    }
                } else {
                    pendingGoal = body
                    pendingAppPlan = outcome.appPlan
                    _state.update { it.copy(busy = false, pendingPlan = outcome.pendingPlan) }
                }
                return@launch
            }

            val device = container.surfaces(current)
            // Reading the accessibility tree is a synchronous walk; a large
            // screen must not do it on the main thread.
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                device.observe()
            }
            val request = container.request(
                goal = body,
                device = device,
                settings = current,
                history = history,
                runId = "run-$now",
                traceId = UUID.randomUUID().toString(),
                onProgress = { line ->
                    _state.update { it.copy(liveStep = line) }
                    container.updateRun(line)
                },
                appPlan = plan,
            ).copy(conversationId = conversation.id)
            val outcome = container.runTurn(request) { container.runGate.isCancelled() }
            when (outcome.source) {
                TurnSource.PLAN -> {
                    // The scenario gate (ADR-0037) asks for approval of a
                    // multi-app plan even without plan-first; the plan-first
                    // block above only handles its own setting. Show the same
                    // plan card here, so an outward scenario never runs
                    // unapproved - and never vanishes into a no-op.
                    if (outcome.pendingPlan.isNotEmpty()) {
                        pendingGoal = body
                        pendingAppPlan = outcome.appPlan
                        _state.update {
                            it.copy(busy = false, pendingPlan = outcome.pendingPlan)
                        }
                    } else {
                        // No plan came back: the busy state must end here too,
                        // or the composer stays stuck after the plan card.
                        _state.update {
                            it.copy(
                                busy = false,
                                error = outcome.error?.message ?: "No plan came back",
                            )
                        }
                    }
                }
                TurnSource.UNAVAILABLE ->
                    handleNoDevice(outcome.surfaceError, preferred, conversation.id)
                TurnSource.BUDGET -> handleBudget(outcome, conversation.id)
                TurnSource.RECIPE ->
                    recordReplay(outcome, body, conversation.id, now, preferred)
                TurnSource.MODEL, TurnSource.COMMAND, TurnSource.GRAPH, TurnSource.TREE,
                TurnSource.SCENARIO,
                ->
                    recordTurn(outcome, body, conversation.id, now, preferred, history)
            }
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (error: Throwable) {
                _state.update {
                    it.copy(
                        busy = false,
                        liveText = "",
                        liveStep = "",
                        error = error.message ?: "Something went wrong.",
                    )
                }
            } finally {
                container.stopRunService()
                // The hidden display closes with a blocking helper call; keep
                // it off the main thread so a slow helper cannot become an ANR.
                runCatching {
                    kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                        container.releaseSurfaces()
                    }
                }
                container.runGate.finish()
            }
        }
    }

    // ── sendText helpers ──────────────────────────────────────────────────────

    /** Posts a system message explaining why the action cannot proceed. */
    private suspend fun handleNoDevice(
        error: String,
        preferred: ScreenPath,
        conversationId: String,
    ) {
        container.stopRunService()
        container.conversations.append(
            conversationId,
            ChatMessage(
                id = "m-${System.currentTimeMillis()}-screen",
                role = "assistant",
                text = "I cannot reach your apps: " +
                    error.take(180).ifBlank { "no screen answered" } +
                    ". " +
                    when (preferred) {
                        ScreenPath.BRIDGE ->
                            "Open Act and set up My computer, or choose This phone."
                        ScreenPath.BACKGROUND ->
                            "Open Act: start the hidden screen or turn on screen access."
                        else ->
                            "Open Act: turn on screen access, start the hidden " +
                                "screen, or choose My computer."
                    },
                timestamp = System.currentTimeMillis(),
            ),
        )
        val all = container.conversations.all()
        _state.update {
            it.copy(
                current = all.firstOrNull { item -> item.id == conversationId },
                conversations = all,
                busy = false,
            )
        }
    }

    /** The daily token budget refused the turn before it started. */
    private suspend fun handleBudget(outcome: TurnOutcome, conversationId: String) {
        container.stopRunService()
        container.conversations.append(
            conversationId,
            ChatMessage(
                id = "m-${System.currentTimeMillis()}-budget",
                role = "assistant",
                text = outcome.answer.ifBlank { "Today's token budget is used." },
                timestamp = System.currentTimeMillis(),
            ),
        )
        val all = container.conversations.all()
        _state.update {
            it.copy(
                current = all.firstOrNull { item -> item.id == conversationId },
                conversations = all,
                busy = false,
            )
        }
    }

    /** The cheap path: a recipe ran, its final screen answered, this is the receipt. */
    private suspend fun recordReplay(
        outcome: TurnOutcome,
        body: String,
        conversationId: String,
        now: Long,
        preferred: ScreenPath,
    ) {
        val replayed = outcome.replaySteps.size
        val hiddenWasRunning =
            container.helperStatus.value is com.hopa.capabilities.display.client.HelperStatus.Running
        container.conversations.append(
            conversationId,
            ChatMessage(
                id = "m-${System.currentTimeMillis()}-replay",
                role = "assistant",
                text = outcome.answer,
                timestamp = System.currentTimeMillis(),
                proof = com.hopa.contracts.chat.MessageProof(
                    path = outcome.surfaceName,
                    executed = outcome.executed,
                    verified = outcome.verified,
                    tokens = outcome.usage.totalTokens,
                    millis = System.currentTimeMillis() - now,
                    steps = outcome.replaySteps,
                    fellBack = preferred == ScreenPath.AUTO &&
                        outcome.surfaceName == "accessibility" && hiddenWasRunning,
                    knowledgeVersion = outcome.knowledgeVersion,
                    source = outcome.source.name.lowercase(),
                ),
            ),
        )
        runCatching {
            container.runHistory.record(
                at = System.currentTimeMillis(),
                goal = body,
                path = outcome.surfaceName,
                steps = replayed,
                tokens = outcome.usage.totalTokens,
                conversationId = conversationId,
                runId = outcome.runId,
            )
        }
        val shown = container.conversations.all()
        _state.update {
            it.copy(
                current = shown.firstOrNull { item -> item.id == conversationId },
                conversations = shown,
                busy = false,
                liveStep = "",
            )
        }
        answerOutsideApp(outcome.answer)
        container.publishWatchResult(outcome.answer)
    }

    /** Appends the user message to the DB and immediately reflects it in state. */
    private suspend fun appendUserMessage(
        conversationId: String,
        body: String,
        attachment: Attachment?,
        now: Long,
    ) {
        container.conversations.append(
            conversationId,
            ChatMessage(
                id = "m-$now-${UUID.randomUUID().toString().take(6)}",
                role = "user",
                text = body,
                timestamp = now,
                attachment = attachment,
            ),
        )
        // The store is the source of truth, but the screen reads state, so the
        // bubble must be published now or it waits until the answer arrives.
        val shown = container.conversations.all()
        _state.update {
            it.copy(
                current = shown.firstOrNull { item -> item.id == conversationId },
                conversations = shown,
            )
        }
    }

    /** " · Anchors" or " · Model (anchors: unknown screen)": who chose this step, and who passed it on. */
    private fun whoDecided(result: TurnOutcome, step: Int): String {
        val source = result.stepSources[step] ?: return ""
        val model = _state.value.receiptModel
        val label = if (source.equals("model", ignoreCase = true) && model.isNotBlank()) {
            model
        } else {
            source.replaceFirstChar { it.uppercase() }
        }
        val passed = result.handoffs[step].orEmpty()
        return " · $label" + if (passed.isEmpty()) "" else " (${passed.joinToString("; ")})"
    }

    /** The decision that ended the turn without a step (an answer, a question, a stop), when a rung passed it on. */
    private fun endedBy(result: TurnOutcome): List<String> {
        val acted = result.records.map { it.step }.toSet()
        return result.handoffs.keys.filter { it !in acted }.sorted().map { step ->
            "End" + whoDecided(result, step).ifEmpty { " (${result.handoffs.getValue(step).joinToString("; ")})" }
        }
    }

    /** Remember which app this task used, so the next turn can prefer it. */
    private suspend fun recordUsage(result: TurnOutcome, goal: String) {
        val task = com.hopa.catalog.routing.TaskClass.of(goal) ?: return
        val used = result.records
            .firstOrNull { it.action.kind == "ui.launch" && !it.action.app.isNullOrBlank() }
            ?.action?.app
            ?: result.records.firstOrNull { !it.action.app.isNullOrBlank() }?.action?.app
            ?: return
        android.util.Log.i(
            "HopaUsage",
            "task=${task.label} used=$used " +
                "records=" + result.records.joinToString { "${it.action.kind}:${it.action.app ?: it.action.url}" },
        )
        runCatching { container.usage.record(task.label, used) }
    }

    /** Persists the turn result and publishes the final state to the UI. */
    private suspend fun recordTurn(
        result: TurnOutcome,
        body: String,
        conversationId: String,
        now: Long,
        preferred: ScreenPath,
        history: List<ModelMessage>,
    ) {
        val answer = result.answer
        val steps = result.records.map { record ->
            val target = record.action.app
                ?: record.action.ref
                ?: record.action.url
                ?: record.action.text?.take(40)
                ?: ""
            "${record.step}. ${record.action.kind}${if (target.isBlank()) "" else " $target"}" +
                whoDecided(result, record.step)
        } + endedBy(result)
        recordUsage(result, body)
        val modelUsed = result.source == TurnSource.MODEL ||
            result.stepSources.values.any { it.equals("model", ignoreCase = true) }
        val hiddenWasRunning =
            container.helperStatus.value is com.hopa.capabilities.display.client.HelperStatus.Running
        val proof = com.hopa.contracts.chat.MessageProof(
            path = result.surfaceName,
            // A refused typed call has no successful action, but the receipt
            // must still say that the call was attempted and failed.
            executed = if (result.executed == 0 && result.records.isNotEmpty()) {
                result.records.size
            } else {
                result.executed
            },
            verified = result.verified,
            tokens = result.usage.totalTokens,
            millis = System.currentTimeMillis() - now,
            steps = steps,
            appSummaries = com.hopa.agent.turn.AppRunSummary.of(result.records).map { it.line },
            fellBack = preferred == ScreenPath.AUTO &&
                result.surfaceName == "accessibility" && hiddenWasRunning,
            knowledgeVersion = result.knowledgeVersion,
            model = if (modelUsed) _state.value.receiptModel else "",
            source = if (modelUsed && result.source == TurnSource.SCENARIO &&
                result.records.isEmpty()
            ) {
                "model"
            } else {
                result.source.name.lowercase()
            },
            functionApp = result.functionResults.lastOrNull()?.app.orEmpty(),
            functionName = result.functionResults.lastOrNull()?.function.orEmpty(),
            functionStatus = result.functionResults.lastOrNull()?.status.orEmpty(),
            functionPayload = result.functionResults.lastOrNull()?.payload.orEmpty(),
        )
        container.conversations.append(
            conversationId,
            ChatMessage(
                id = "m-${System.currentTimeMillis()}-${UUID.randomUUID().toString().take(6)}",
                role = "assistant",
                text = answer,
                timestamp = System.currentTimeMillis(),
                proof = proof.takeIf {
                    it.executed > 0 ||
                        it.functionStatus.isNotBlank() ||
                        (modelUsed && proof.path.isNotBlank())
                },
            ),
        )
        val all = container.conversations.all()
        runCatching {
            container.runHistory.record(
                at = System.currentTimeMillis(),
                goal = body,
                path = result.surfaceName,
                steps = steps.size,
                tokens = proof.tokens,
                conversationId = conversationId,
                runId = result.runId,
            )
        }
        com.hopa.privacy.TurnLog.add(
            com.hopa.privacy.TurnLogEntry(
                at = System.currentTimeMillis(),
                path = result.surfaceName,
                steps = steps.size,
                tokens = proof.tokens,
                charactersSent = history.sumOf { it.content.length } + body.length,
                goal = body.take(80),
            ),
        )
        _state.update {
            it.copy(
                current = all.firstOrNull { item -> item.id == conversationId },
                conversations = all,
                busy = false,
                liveStep = "",
                error = result.error?.message,
                options = result.options,
                needsApproval = result.needsApproval,
            )
        }
        answerOutsideApp(answer)
        container.publishWatchResult(answer)
    }

    // ── Misc helpers ──────────────────────────────────────────────────────────

    /**
     * A run happens inside another app, so the answer is invisible until the
     * person switches back. Try to bring HOPA forward and leave a notification in
     * case Android refuses a background activity start.
     */
    private suspend fun answerOutsideApp(text: String) {
        if (text.isBlank() || container.isForeground()) {
            return
        }
        val notify = runCatching { container.settings.settings.first().notifyAnswers }
            .getOrDefault(true)
        if (notify) {
            runCatching { container.postAnswer(text) }
        }
        container.bringToFront()
    }

    private suspend fun load() {
        val all = container.conversations.all()
        val savedId = container.settings.settings.first().selectedConversation
        val selectedId = savedId.ifBlank { container.selectedConversation.value }
        val current = all.firstOrNull { it.id == selectedId }
            ?: all.firstOrNull()
            ?: container.conversations.create().also {
                container.selectedConversation.value = it.id
            }
        container.selectedConversation.value = current.id
        container.settings.update { it.copy(selectedConversation = current.id) }
        _state.update {
            it.copy(
                conversations = container.conversations.all(),
                current = current,
                busy = false,
            )
        }
    }

    companion object {
        /** Shown when undo-turn is refused because the backend log owns chats. */
        const val UNDO_TURN_WHILE_SYNCED =
            "Undo is unavailable while chats sync across your devices"
    }
}
