package com.hopa.capabilities.accessibility.overlay

import com.hopa.decision.classifier.VoiceLane
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Pure state machine for the floating entry button.
 *
 * No Android here: the window and the service (later tasks) drive it through
 * the callbacks and read [state] to know what to draw. The one rule that is
 * easy to get wrong is precedence: when the service is not connected the window
 * must be [EntryState.Hidden] no matter what the hidden flag says, and when a
 * run is torn down (hide or disconnect) the run is stopped before the window
 * disappears.
 */
class EntryController(
    private val persistence: EntryPersistence,
    private val actions: EntryActions,
    private val texts: OverlayTexts,
    private val clock: () -> Long = System::currentTimeMillis,
    private val openModelSettings: () -> Unit = {},
    private val guideAvailable: () -> Boolean = { true },
    private val onHidden: () -> Unit = {},
) {
    private val _state = MutableStateFlow<EntryState>(EntryState.Hidden)
    val state: StateFlow<EntryState> = _state.asStateFlow()

    /** The persisted flag, not the drawn state: the drawn state is Hidden when disconnected. */
    private val _hidden = MutableStateFlow(persistence.hidden())
    val hidden: StateFlow<Boolean> = _hidden.asStateFlow()

    private var connected = false
    private var lastProgress: String? = null
    /** The result whose chat is being opened, so a second tap does not ask twice. */
    private var opening: EntryState.Result? = null

    /**
     * True while a run is in flight. The installer reads it before a disconnect
     * stops the run, so the next connect can say what happened instead of
     * dropping back to the icon in silence.
     */
    val running: Boolean get() = isRunActive(_state.value)

    fun onServiceConnected(connected: Boolean) {
        this.connected = connected
        if (!connected) {
            if (isRunActive(_state.value)) {
                actions.stop()
                lastProgress = null
            }
            _state.value = EntryState.Hidden
            return
        }
        _state.value = if (_hidden.value) EntryState.Hidden else EntryState.Icon
    }

    fun onIconTapped() {
        when (_state.value) {
            EntryState.Icon -> _state.value = EntryState.Menu
            EntryState.Menu -> _state.value = EntryState.Icon
            else -> Unit
        }
    }

    fun onAskChosen() {
        if (_state.value == EntryState.Menu) {
            _state.value = EntryState.Input(InputMode.ASK)
        }
    }

    fun onGuideChosen() {
        if (_state.value == EntryState.Menu) {
            _state.value = if (guideAvailable()) {
                EntryState.Input(InputMode.GUIDE)
            } else {
                EntryState.Result(texts.guideUnavailable, showModelSettings = true)
            }
        }
    }

    /** Whether Guide can run on this phone right now (HOPA ready). */
    fun isGuideAvailable(): Boolean = guideAvailable()

    /** Opens the host's Model settings screen from the guide-unavailable card. */
    fun onOpenModelSettings() = openModelSettings()

    /** Opened by an assistant session (FR-613): Talk immediately, even from Hidden. */
    fun onSummonedVoice() {
        if (!connected) return
        _state.value = EntryState.Input(InputMode.ASK, voice = true)
    }

    /** Opened by an assistant session (FR-613): the fan, even from Hidden. */
    fun onSummonedMenu() {
        if (!connected) return
        _state.value = EntryState.Menu
    }

    fun onVoiceChosen() {
        if (_state.value == EntryState.Menu) {
            _state.value = EntryState.Input(InputMode.ASK, voice = true)
        }
    }

    /** The mascot's long press: straight into voice, from the icon only. */
    fun onVoiceChosenFromIcon() {
        if (_state.value == EntryState.Icon) {
            _state.value = EntryState.Input(InputMode.ASK, voice = true)
        }
    }

    fun onInputDismissed() {
        if (_state.value is EntryState.Input) {
            _state.value = afterCardClose()
        }
    }

    /**
     * A finished voice transcript starts exactly one lane. Only the voice card
     * routes: typed text keeps the submit path, and a blank transcript means
     * the person said nothing, so the card falls back to the icon.
     */
    fun onVoiceText(text: String, lane: VoiceLane) {
        val state = _state.value
        if (state !is EntryState.Input || !state.voice) return
        if (text.isBlank()) {
            _state.value = EntryState.Icon
            return
        }
        when (lane) {
            VoiceLane.ACT -> {
                val line = texts.askLine(text)
                enterRunning(line)
                actions.ask(text)
            }
            VoiceLane.GUIDE -> {
                val line = texts.guideLine(text)
                enterRunning(line)
                actions.guide(text)
            }
        }
    }

    fun onHideChosen() {
        setHidden(true)
        onHidden()
    }

    fun onSubmitAsk(goal: String) {
        if (_state.value !is EntryState.Input) return
        if (goal.isBlank()) return
        enterRunning(texts.runningAsk)
        actions.ask(goal)
    }

    fun onSubmitGuide(goal: String) {
        if (_state.value !is EntryState.Input) return
        if (goal.isBlank()) return
        enterRunning(texts.runningGuide)
        actions.guide(goal)
    }

    fun onProgress(text: String) {
        if (_state.value is EntryState.Running) {
            lastProgress = text
            _state.value = EntryState.Running(text)
        }
    }

    fun onGuideStep(index: Int, total: Int, text: String, bounds: List<Int>?) {
        lastProgress = text
        _state.value = EntryState.GuideStep(index, total, text, bounds)
    }

    fun onApproval(title: String, detail: String, isPayment: Boolean) {
        _state.value = EntryState.Approval(title, detail, isPayment)
    }

    fun onApprovalAllow() = actions.resolveApproval(true)

    fun onApprovalDeny() = actions.resolveApproval(false)

    /** The guide card's "Next": advance the coach to the next step. */
    fun onGuideNext() = actions.guideNext()

    /** The guide card's "Skip": advance without claiming the step was done. */
    fun onGuideSkip() = actions.guideSkip()

    fun onApprovalClosed() {
        if (_state.value is EntryState.Approval) {
            _state.value = EntryState.Running(lastProgress ?: texts.runningAsk)
        }
    }

    fun onResult(text: String, conversationId: String? = null) {
        _state.value = EntryState.Result(text, conversationId)
    }

    /** The result card's reply line: the next ask, from the card that just answered. */
    fun onResultReply(text: String) {
        if (_state.value !is EntryState.Result) return
        if (text.isBlank()) return
        enterRunning(texts.runningAsk)
        actions.ask(text)
    }

    /**
     * The result card's "Open chat": only a result that carries a conversation
     * can open one, a second tap while that jump is still pending is ignored,
     * and the card closes only once the app has accepted the jump for that same
     * result, so a newer card survives a late answer.
     */
    fun onOpenChat() {
        val current = _state.value as? EntryState.Result ?: return
        val id = current.conversationId ?: return
        if (opening === current) return
        opening = current
        actions.openChat(id) { opened ->
            if (opening === current) {
                opening = null
            }
            if (opened && _state.value === current) {
                _state.value = EntryState.Icon
            }
        }
    }

    fun onResultDismissed() {
        if (_state.value is EntryState.Result) {
            _state.value = afterCardClose()
        }
    }

    /** A summoned card returns to Hidden when the icon's hidden flag is set. */
    private fun afterCardClose(): EntryState =
        if (connected && !_hidden.value) EntryState.Icon else EntryState.Hidden

    fun onStopTapped() {
        actions.stop()
        lastProgress = null
        _state.value = EntryState.Result(texts.stopped)
    }

    fun setHidden(hidden: Boolean) {
        if (hidden && isRunActive(_state.value)) {
            actions.stop()
            lastProgress = null
        }
        persistence.saveHidden(hidden)
        _hidden.value = hidden
        if (hidden) {
            _state.value = EntryState.Hidden
        } else {
            _state.value = if (connected) EntryState.Icon else EntryState.Hidden
        }
    }

    private fun enterRunning(text: String) {
        lastProgress = text
        _state.value = EntryState.Running(text)
    }

    private fun isRunActive(current: EntryState): Boolean = when (current) {
        is EntryState.Running, is EntryState.GuideStep, is EntryState.Approval -> true
        else -> false
    }

}
