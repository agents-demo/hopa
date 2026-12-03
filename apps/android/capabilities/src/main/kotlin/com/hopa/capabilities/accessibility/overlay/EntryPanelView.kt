package com.hopa.capabilities.accessibility.overlay

import android.content.Context
import android.graphics.PorterDuff
import android.graphics.Typeface
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.KeyEvent
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.TextView
import com.hopa.capabilities.R
import com.hopa.contracts.a2ui.ApprovalSurfaces

/**
 * The card that replaces the icon whenever a prompt or a run is on screen.
 *
 * Plain Views only, rebuilt per state: [render] is a full swap of the children,
 * and every tap here calls back into the [EntryController], never into
 * [EntryActions]. The window owns the WindowManager placement; this view only
 * lays out the card's contents.
 */
class EntryPanelView(
    context: Context,
    private val controller: EntryController,
) : LinearLayout(context) {
    private var input: EditText? = null
    private var mic: ImageButton? = null
    private var micCaption: TextView? = null
    private var listening = false
    private val speech = SpeechInput(context)

    init {
        orientation = VERTICAL
        setBackgroundResource(R.drawable.hopa_card_bg)
        val pad = context.dp(20)
        setPadding(pad, pad, pad, pad)
    }

    fun render(state: EntryState) {
        removeAllViews()
        input = null
        mic = null
        // The panel is the only state with a mic; leaving it ends the listen.
        if (state !is EntryState.Input && listening) {
            speech.stop()
            listening = false
        }
        when (state) {
            is EntryState.Input -> renderPanel()
            is EntryState.Running -> renderRunning(state.text)
            is EntryState.GuideStep -> renderGuide(state)
            is EntryState.Approval -> renderApproval(state)
            is EntryState.Result -> renderResult(state.text)
            EntryState.Hidden, EntryState.Icon, EntryState.Menu -> Unit
        }
    }

    private fun renderPanel() {
        val micEnabled = SpeechInput.micEnabled(speech.available(), speech.permissionGranted())
        micCaption = null
        addView(
            closeAffordance { controller.onInputDismissed() },
            LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply { gravity = Gravity.END },
        )
        addView(
            EditText(context).apply {
                hint = context.getString(R.string.overlay_hint)
                isSingleLine = true
                imeOptions = EditorInfo.IME_ACTION_GO
                isFocusableInTouchMode = true
                setTextColor(context.color(R.color.hopa_text))
                setHintTextColor(context.color(R.color.hopa_text_secondary))
                setOnEditorActionListener { _, actionId, event ->
                    val go = actionId == EditorInfo.IME_ACTION_GO ||
                        event?.keyCode == KeyEvent.KEYCODE_ENTER
                    if (go) {
                        controller.onSubmitAsk(inputText())
                        hideKeyboard()
                    }
                    go
                }
                input = this
            },
            matchWrap().apply { topMargin = context.dp(8) },
        )
        addView(
            LinearLayout(context).apply {
                orientation = HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                addView(
                    micButton(micEnabled),
                    LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply { marginEnd = context.dp(8) },
                )
                addView(
                    button(context.getString(R.string.overlay_ask), primary = true) {
                        controller.onSubmitAsk(inputText())
                    },
                    LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f),
                )
                addView(
                    button(context.getString(R.string.overlay_guide), primary = true) {
                        controller.onSubmitGuide(inputText())
                    },
                    LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = context.dp(8) },
                )
            },
            matchWrap().apply { topMargin = context.dp(12) },
        )
        val captionView = caption("").apply {
            micCaption = this
            visibility = if (micEnabled) View.GONE else View.VISIBLE
        }
        if (!micEnabled) {
            captionView.text = context.getString(R.string.overlay_mic_disabled)
        }
        addView(captionView, matchWrap().apply { topMargin = context.dp(8) })
        addView(
            button(context.getString(R.string.overlay_hide), primary = false) {
                controller.onHideChosen()
            },
            matchWrap().apply { topMargin = context.dp(8) },
        )
    }

    private fun renderRunning(text: String) {
        addView(
            TextView(context).apply {
                setBackgroundResource(R.drawable.hopa_chip_bg)
                this.text = text
                textSize = 15f
                setTextColor(context.color(R.color.hopa_text))
                setPadding(context.dp(16), context.dp(10), context.dp(16), context.dp(10))
            },
            matchWrap(),
        )
        addView(
            button(context.getString(R.string.overlay_stop), primary = false) {
                controller.onStopTapped()
            },
            matchWrap().apply { topMargin = context.dp(12) },
        )
    }

    private fun renderGuide(step: EntryState.GuideStep) {
        addView(stepCounter(step))
        addView(body(step.text), matchWrap().apply { topMargin = context.dp(4) })
        addView(
            LinearLayout(context).apply {
                orientation = HORIZONTAL
                addView(
                    button(context.getString(R.string.overlay_next), primary = true) {
                        controller.onGuideNext()
                    },
                    LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f),
                )
                addView(
                    button(context.getString(R.string.overlay_skip), primary = false) {
                        controller.onGuideSkip()
                    },
                    LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = context.dp(8) },
                )
            },
            matchWrap().apply { topMargin = context.dp(12) },
        )
        addView(
            button(context.getString(R.string.overlay_stop), primary = false) {
                controller.onStopTapped()
            },
            matchWrap().apply { topMargin = context.dp(8) },
        )
    }

    private fun renderApproval(approval: EntryState.Approval) {
        val logic = ApprovalCardLogic(approval.isPayment)
        addView(title(approval.title))
        addView(detail(approval.detail), matchWrap().apply { topMargin = context.dp(8) })

        val allow = button(context.getString(R.string.overlay_allow), primary = true) {
            if (logic.allowEnabled) controller.onApprovalAllow()
        }

        if (approval.isPayment) {
            addView(
                CheckBox(context).apply {
                    text = ApprovalSurfaces.ACKNOWLEDGE
                    textSize = 13f
                    setTextColor(context.color(R.color.hopa_text_secondary))
                    setOnCheckedChangeListener { _, checked ->
                        logic.setAcknowledged(checked)
                        refreshAllow(allow, logic)
                    }
                },
                matchWrap().apply { topMargin = context.dp(8) },
            )
        }

        addView(
            LinearLayout(context).apply {
                orientation = HORIZONTAL
                addView(
                    button(context.getString(R.string.overlay_deny), primary = false) {
                        controller.onApprovalDeny()
                    },
                    LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f),
                )
                addView(
                    allow,
                    LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = context.dp(8) },
                )
            },
            matchWrap().apply { topMargin = context.dp(16) },
        )

        refreshAllow(allow, logic)
    }

    private fun refreshAllow(allow: Button, logic: ApprovalCardLogic) {
        val enabled = logic.allowEnabled
        allow.isEnabled = enabled
        allow.alpha = if (enabled) 1f else DISABLED_ALPHA
    }

    private fun renderResult(text: String) {
        addView(
            closeAffordance { controller.onResultDismissed() },
            LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply { gravity = Gravity.END },
        )
        addView(body(text))
    }

    private fun micButton(enabled: Boolean): ImageButton = ImageButton(context).apply {
        setImageResource(R.drawable.ic_mic)
        contentDescription = context.getString(R.string.overlay_mic)
        isEnabled = enabled
        alpha = if (enabled) 1f else DISABLED_ALPHA
        mic = this
        if (enabled) {
            setOnClickListener { onMicTapped() }
        }
    }

    /**
     * One tap starts a single-shot listen and makes the button say so; a second
     * tap stops it. Nothing happens while the mic is disabled.
     */
    private fun onMicTapped() {
        if (listening) {
            speech.stop()
            setListening(false)
            return
        }
        val started = speech.start(
            onText = { text ->
                setListening(false)
                onSpeechText(text)
            },
            onError = { message ->
                setListening(false)
                showCaption(message)
            },
        )
        setListening(started)
    }

    /** The visible listening state: accent tint, "Listening…", and a stop label. */
    private fun setListening(value: Boolean) {
        listening = value
        mic?.apply {
            contentDescription = context.getString(
                if (value) R.string.overlay_mic_listening_label else R.string.overlay_mic,
            )
            if (value) {
                setColorFilter(context.color(R.color.hopa_highlight_stroke), PorterDuff.Mode.SRC_IN)
            } else {
                clearColorFilter()
            }
        }
        if (value) {
            showCaption(context.getString(R.string.overlay_mic_listening))
        } else {
            clearCaption()
        }
    }

    /** Speech appends to what is already typed, separated by a space, and never auto-submits. */
    private fun onSpeechText(text: String) {
        val field = input ?: return
        val current = field.text?.toString().orEmpty()
        val merged = if (current.isBlank()) text else "$current $text"
        field.setText(merged)
        field.setSelection(merged.length)
        clearCaption()
    }

    private fun showCaption(message: String) {
        micCaption?.apply {
            text = message
            visibility = View.VISIBLE
        }
    }

    private fun clearCaption() {
        micCaption?.visibility = View.GONE
    }

    /** Stop any in-flight listen when the panel is torn down. */
    fun release() {
        speech.stop()
        listening = false
        mic = null
    }

    private fun closeAffordance(onClose: () -> Unit): TextView = TextView(context).apply {
        text = context.getString(R.string.overlay_close)
        contentDescription = context.getString(R.string.overlay_close_label)
        textSize = 24f
        setTextColor(context.color(R.color.hopa_text_secondary))
        gravity = Gravity.CENTER
        setPadding(context.dp(8), 0, context.dp(8), 0)
        isClickable = true
        setOnClickListener { onClose() }
    }

    private fun button(label: String, primary: Boolean, onClick: () -> Unit): Button =
        Button(context).apply {
            text = label
            isAllCaps = false
            stateListAnimator = null
            textSize = 14f
            setTextColor(context.color(if (primary) R.color.hopa_on_icon else R.color.hopa_text))
            setBackgroundResource(
                if (primary) R.drawable.hopa_button_primary_bg else R.drawable.hopa_button_bg,
            )
            setOnClickListener { onClick() }
        }

    private fun title(text: String): TextView = TextView(context).apply {
        this.text = text
        textSize = 18f
        typeface = Typeface.DEFAULT_BOLD
        setTextColor(context.color(R.color.hopa_text))
    }

    private fun stepCounter(step: EntryState.GuideStep): TextView = TextView(context).apply {
        text = context.getString(R.string.overlay_step_counter, step.index, step.total)
        textSize = 12f
        typeface = Typeface.DEFAULT_BOLD
        setTextColor(context.color(R.color.hopa_text_secondary))
    }

    private fun body(text: String): TextView = TextView(context).apply {
        this.text = text
        textSize = 16f
        setTextColor(context.color(R.color.hopa_text))
    }

    private fun detail(text: String): TextView = TextView(context).apply {
        this.text = text
        textSize = 14f
        setTextColor(context.color(R.color.hopa_text_secondary))
        maxLines = 4
        ellipsize = TextUtils.TruncateAt.END
    }

    private fun caption(text: String): TextView = TextView(context).apply {
        this.text = text
        textSize = 13f
        setTextColor(context.color(R.color.hopa_text_secondary))
    }

    private fun inputText(): String = input?.text?.toString().orEmpty()

    /**
     * Give the entry field keyboard focus once the window has attached this view.
     * The render-time requestFocus() was a no-op: the view is not attached yet,
     * so FLAG_ALT_FOCUSABLE_IM never saw a focused field and the keyboard stayed
     * closed.
     */
    fun focusEntry() {
        val field = input ?: return
        field.requestFocus()
        val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
        imm?.showSoftInput(field, InputMethodManager.SHOW_IMPLICIT)
        // An overlay window often loses the first keyboard request: it may not
        // be focused yet when the view attaches. One retry after the window has
        // settled is what actually raises it.
        postDelayed({
            imm?.showSoftInput(field, InputMethodManager.SHOW_IMPLICIT)
        }, IME_RETRY_MS)
    }

    private fun hideKeyboard() {
        val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
        imm?.hideSoftInputFromWindow(windowToken, 0)
    }

    private fun matchWrap() = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT)

    private companion object {
        const val DISABLED_ALPHA = 0.4f
        const val IME_RETRY_MS = 180L
    }
}

private fun Context.dp(value: Int): Int =
    (value * resources.displayMetrics.density).toInt()

private fun Context.color(res: Int): Int = getColor(res)
