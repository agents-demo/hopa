package com.hopa.capabilities.accessibility.overlay

import android.content.Context
import android.graphics.Typeface
import android.graphics.drawable.InsetDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import com.hopa.capabilities.R
import com.hopa.contracts.a2ui.ApprovalSurfaces
import java.util.Locale

/**
 * The card that replaces the icon whenever a prompt or a run is on screen.
 *
 * Plain Views only, rebuilt per state: [render] is a full swap of the children,
 * and every tap here calls back into the [EntryController], never into
 * [EntryActions]. The window owns the WindowManager placement; this view only
 * lays out the card's contents.
 *
 * Every state starts with the same header — mascot, HOPA wordmark, one line of
 * context — so the card always reads as HOPA and never as a system panel.
 */
class EntryPanelView(
    context: Context,
    private val controller: EntryController,
) : LinearLayout(context) {
    private var input: EditText? = null
    private var micCaption: TextView? = null
    private var listening = false
    private val speech = SpeechInput(context)

    /** Set by the window so a long answer scrolls instead of hiding its footer. */
    var answerMaxHeightPx: Int = Int.MAX_VALUE

    init {
        orientation = VERTICAL
        setBackgroundResource(R.drawable.hopa_card_bg)
        val pad = context.dp(18)
        setPadding(pad, context.dp(16), pad, pad)
    }

    fun render(state: EntryState) {
        removeAllViews()
        input = null
        // The panel is the only state with a mic; leaving it ends the listen.
        if (state !is EntryState.Input && listening) {
            speech.stop()
            listening = false
        }
        when (state) {
            is EntryState.Input -> renderInput(state)
            is EntryState.Running -> renderRunning(state.text)
            is EntryState.GuideStep -> renderGuide(state)
            is EntryState.Approval -> renderApproval(state)
            is EntryState.Result -> renderResult(state)
            EntryState.Hidden, EntryState.Icon, EntryState.Menu -> Unit
        }
    }

    /**
     * The compact input card: the brand header, the field with a circular send
     * button, and, in voice mode, a listening/disabled caption.
     */
    private fun renderInput(state: EntryState.Input) {
        val micEnabled = SpeechInput.micEnabled(speech.available(), speech.permissionGranted())
        micCaption = null
        val mode = context.getString(
            when (state.mode) {
                InputMode.ASK -> R.string.overlay_input_ask
                InputMode.GUIDE -> R.string.overlay_input_guide
            },
        )
        addView(headerRow(mode) { controller.onInputDismissed() }, matchWrap())
        addView(fieldRow(state.mode), matchWrap().apply { topMargin = context.dp(14) })
        val captionView = caption("").apply {
            micCaption = this
            visibility = View.GONE
        }
        addView(captionView, matchWrap().apply { topMargin = context.dp(8) })
        if (state.voice) {
            if (micEnabled) {
                startVoiceListen()
            } else {
                captionView.text = context.getString(R.string.overlay_mic_disabled)
                captionView.visibility = View.VISIBLE
            }
        }
    }

    /**
     * Mascot + wordmark + the one line that says what this card is about.
     * [close] is null for states that are dismissed by their own buttons.
     */
    private fun brandHeader(tagline: String, close: (() -> Unit)?): LinearLayout =
        LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(
                ImageView(context).apply {
                    setImageResource(R.drawable.hopa_mascot)
                    scaleType = ImageView.ScaleType.FIT_CENTER
                },
                LayoutParams(context.dp(MASCOT_DP), context.dp(MASCOT_DP)),
            )
            addView(
                LinearLayout(context).apply {
                    orientation = VERTICAL
                    addView(
                        TextView(context).apply {
                            text = context.getString(R.string.overlay_brand)
                            textSize = 12f
                            letterSpacing = 0.14f
                            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                            setTextColor(context.color(R.color.hopa_accent))
                        },
                    )
                    addView(
                        TextView(context).apply {
                            text = tagline
                            textSize = 11f
                            setTextColor(context.color(R.color.hopa_text_secondary))
                            maxLines = 1
                            ellipsize = TextUtils.TruncateAt.END
                        },
                        LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT)
                            .apply { topMargin = context.dp(1) },
                    )
                },
                LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = context.dp(8) },
            )
            if (close != null) addView(closeAffordance(close))
        }

    private fun headerRow(mode: String, onClose: () -> Unit): LinearLayout =
        brandHeader(mode, onClose)

    private fun fieldRow(mode: InputMode): LinearLayout = LinearLayout(context).apply {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        addView(entryField(mode), LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        val target = context.dp(TouchTargets.around(SEND_CIRCLE_DP))
        addView(
            sendButton(mode),
            LayoutParams(target, target).apply { marginStart = context.dp(8) },
        )
    }

    private fun entryField(mode: InputMode): EditText = EditText(context).apply {
        hint = context.getString(
            when (mode) {
                InputMode.ASK -> R.string.overlay_ask_hint
                InputMode.GUIDE -> R.string.overlay_guide_hint
            },
        )
        isSingleLine = true
        imeOptions = EditorInfo.IME_ACTION_SEND
        isFocusableInTouchMode = true
        textSize = 15f
        setTextColor(context.color(R.color.hopa_text))
        setHintTextColor(context.color(R.color.hopa_text_secondary))
        setBackgroundResource(R.drawable.hopa_field_bg)
        val pad = context.dp(14)
        val padV = context.dp(10)
        setPadding(pad, padV, pad, padV)
        setOnEditorActionListener { _, actionId, event ->
            val send = actionId == EditorInfo.IME_ACTION_SEND ||
                event?.keyCode == KeyEvent.KEYCODE_ENTER
            if (send) {
                submit(mode)
                hideKeyboard()
            }
            send
        }
        input = this
    }

    /** The 36dp ink circle with the cream send plane, inside a 48dp touch target. */
    private fun sendButton(mode: InputMode): ImageButton = ImageButton(context).apply {
        val inset = context.dp((TouchTargets.around(SEND_CIRCLE_DP) - SEND_CIRCLE_DP) / 2)
        val circle = context.getDrawable(R.drawable.hopa_menu_circle_bg)
            ?: error("missing hopa_menu_circle_bg")
        background = InsetDrawable(circle, inset)
        setImageResource(R.drawable.ic_send)
        scaleType = ImageView.ScaleType.CENTER
        // The glyph is 24dp; 12dp padding keeps it centred in the 48dp target.
        setPadding(context.dp(12), context.dp(12), context.dp(12), context.dp(12))
        contentDescription = context.getString(R.string.overlay_send)
        setOnClickListener { submit(mode) }
    }

    private fun submit(mode: InputMode) {
        when (mode) {
            InputMode.ASK -> controller.onSubmitAsk(inputText())
            InputMode.GUIDE -> controller.onSubmitGuide(inputText())
        }
    }

    /** Voice mode: start the single-shot recognizer once; text appends, never auto-submits. */
    private fun startVoiceListen() {
        if (listening) return
        val started = speech.start(
            language = SpeechLanguages.recognizerLanguage(Locale.getDefault().language),
            onText = { text ->
                listening = false
                onSpeechText(text)
            },
            onError = { message ->
                listening = false
                clearCaptionAction()
                showCaption(message)
            },
        )
        if (started) {
            listening = true
            showCaption(context.getString(R.string.overlay_mic_listening))
            micCaption?.apply {
                isClickable = true
                contentDescription = context.getString(R.string.overlay_mic_listening_label)
                setOnClickListener { stopVoiceListen() }
            }
        }
    }

    /** The listening caption is the Stop control; the field stays available to type. */
    private fun stopVoiceListen() {
        speech.stop()
        listening = false
        clearCaptionAction()
        showCaption(context.getString(R.string.overlay_mic_stopped))
    }

    /**
     * A run in flight: the question that started it, a moving bar and one way
     * out. The bar is the only motion, so the card reads as alive without a
     * spinner fighting the text.
     */
    private fun renderRunning(text: String) {
        addView(
            brandHeader(context.getString(R.string.overlay_working), null),
            matchWrap(),
        )
        addView(
            ProgressBar(context, null, android.R.attr.progressBarStyleHorizontal).apply {
                isIndeterminate = true
                indeterminateTintList =
                    android.content.res.ColorStateList.valueOf(context.color(R.color.hopa_accent))
            },
            matchWrap().apply { topMargin = context.dp(14) },
        )
        addView(
            body(text).apply { textSize = 15f },
            matchWrap().apply { topMargin = context.dp(10) },
        )
        addView(
            button(context.getString(R.string.overlay_stop), primary = false) {
                controller.onStopTapped()
            },
            matchWrap().apply { topMargin = context.dp(12) },
        )
    }

    private fun renderGuide(step: EntryState.GuideStep) {
        val counter = context.getString(R.string.overlay_step_counter, step.index, step.total)
        addView(brandHeader(counter, null), matchWrap())
        addView(
            body(step.text).apply {
                textSize = 17f
                setPadding(0, context.dp(12), 0, 0)
            },
            matchWrap(),
        )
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
            matchWrap().apply { topMargin = context.dp(14) },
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
        addView(
            brandHeader(context.getString(R.string.overlay_needs_ok), null),
            matchWrap(),
        )
        addView(title(approval.title), matchWrap().apply { topMargin = context.dp(12) })
        addView(detail(approval.detail), matchWrap().apply { topMargin = context.dp(6) })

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

    /**
     * What the run answered. The body scrolls inside the card, so a long answer
     * never pushes the way forward off the screen.
     */
    private fun renderResult(state: EntryState.Result) {
        addView(
            brandHeader(
                context.getString(R.string.overlay_from_screen),
                close = { controller.onResultDismissed() },
            ),
            matchWrap(),
        )
        val answer = body(state.text).apply {
            textSize = 15.5f
            setLineSpacing(context.dp(4).toFloat(), 1f)
        }
        addView(
            CappedScrollView(context).apply {
                maxHeightPx = answerMaxHeightPx
                isVerticalScrollBarEnabled = false
                overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
                addView(answer, matchWrap())
            },
            matchWrap().apply { topMargin = context.dp(12) },
        )
        if (state.conversationId != null) {
            addView(
                button(context.getString(R.string.overlay_open_chat), primary = true) {
                    controller.onOpenChat()
                },
                matchWrap().apply { topMargin = context.dp(14) },
            )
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
        clearCaptionAction()
    }

    private fun clearCaptionAction() {
        micCaption?.apply {
            isClickable = false
            contentDescription = null
            setOnClickListener(null)
        }
    }

    /** Stop any in-flight listen when the panel is torn down. */
    fun release() {
        speech.stop()
        listening = false
    }

    private fun closeAffordance(onClose: () -> Unit): TextView = TextView(context).apply {
        text = "\u00D7"
        contentDescription = context.getString(R.string.overlay_close_label)
        textSize = 22f
        setTextColor(context.color(R.color.hopa_text_secondary))
        gravity = Gravity.CENTER
        minimumWidth = context.dp(TouchTargets.MIN_DP)
        minimumHeight = context.dp(TouchTargets.MIN_DP)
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
            minHeight = context.dp(44)
            setTextColor(context.color(if (primary) R.color.hopa_on_icon else R.color.hopa_text))
            setBackgroundResource(
                if (primary) R.drawable.hopa_button_primary_bg else R.drawable.hopa_button_bg,
            )
            setOnClickListener { onClick() }
        }

    private fun title(text: String): TextView = TextView(context).apply {
        this.text = text
        textSize = 18f
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        setTextColor(context.color(R.color.hopa_text))
    }

    private fun body(text: String): TextView = TextView(context).apply {
        this.text = text
        textSize = 16f
        setLineSpacing(context.dp(3).toFloat(), 1f)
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
        const val SEND_CIRCLE_DP = 36
        const val MASCOT_DP = 30
    }
}

/** A ScrollView that never grows past the space the card can spare. */
private class CappedScrollView(context: Context) : ScrollView(context) {
    var maxHeightPx: Int = Int.MAX_VALUE

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val capped = MeasureSpec.makeMeasureSpec(
            maxHeightPx.coerceAtLeast(0),
            MeasureSpec.AT_MOST,
        )
        super.onMeasure(widthMeasureSpec, capped)
    }
}

private fun Context.dp(value: Int): Int =
    (value * resources.displayMetrics.density).toInt()

private fun Context.color(res: Int): Int = getColor(res)
