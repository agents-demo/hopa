package com.hopa.capabilities.accessibility.overlay

import android.accessibilityservice.AccessibilityService
import android.graphics.PixelFormat
import android.graphics.Point
import android.graphics.Rect
import android.os.Build
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.view.accessibility.AccessibilityWindowInfo
import android.widget.ImageView
import com.hopa.capabilities.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import kotlin.math.abs

/**
 * Draws the [EntryController]'s state as an always-on-top overlay.
 *
 * One `WindowManager` layout holds the draggable icon or the panel/card, and a
 * second, never-touchable layout holds the guide-step highlight. The highlight
 * exists only while the state is [EntryState.GuideStep] with valid bounds.
 * [attach] starts collecting [EntryController.state] on the main thread;
 * [detach] removes both views and cancels the collector. The window never
 * speaks: answer speech is the runner's.
 */
class FloatingEntryWindow(
    private val service: AccessibilityService,
    private val controller: EntryController,
    private val persistence: EntryPersistence,
    private val laneAdvisor: LaneAdvisor? = null,
    private val texts: OverlayTexts = OverlayTexts.from(service),
    private val skin: EntrySkin = EntrySkin.HOPA,
    private val microphone: MicrophonePort? = null,
) {
    private val windowManager = service.getSystemService(WindowManager::class.java)

    private var scope: CoroutineScope? = null
    private var currentView: View? = null
    private var currentParams: WindowManager.LayoutParams? = null
    private var currentHighlight: View? = null
    private var scrimView: View? = null
    private var iconView: ImageView? = null
    private var shieldView: View? = null
    private var panelView: EntryPanelView? = null
    private var highlightView: GuideHighlightView? = null

    private val iconParams: WindowManager.LayoutParams by lazy { iconLayoutParams() }
    private val highlightParams: WindowManager.LayoutParams by lazy { highlightLayoutParams() }
    private val screen: Point by lazy { displaySize() }
    private val touchSlop: Int = ViewConfiguration.get(service).scaledTouchSlop
    private val longPressTimeout: Int = ViewConfiguration.getLongPressTimeout()

    /** The four action circles; each choice goes straight to the controller. */
    private val menu = MenuOverlay(service, windowManager) { action ->
        when (action) {
            MenuAction.ASK -> controller.onAskChosen()
            MenuAction.GUIDE -> controller.onGuideChosen()
            MenuAction.VOICE -> controller.onVoiceChosen()
            MenuAction.HIDE -> controller.onHideChosen()
        }
    }

    private var dragStartX = 0
    private var dragStartY = 0
    private var dragOriginX = 0
    private var dragOriginY = 0
    private var dragging = false

    /**
     * HOPA's own activity is in front, so the icon (and its fan) would duplicate
     * the app's entry. Cards stay: they belong to a run the user started and
     * carry its progress even when the run's own app is HOPA.
     */
    private var ownAppInFront = false

    /**
     * A run is busy (a chat prompt, a scenario or an overlay ask). The icon and
     * its fan are hidden while the target app is being driven: the icon floats
     * over the screen and can sit exactly on a top-right action such as Gmail's
     * Send. The running/result cards stay, because they carry the progress.
     */
    private var suppressed = false

    /**
     * Start collecting the controller's state and render it now. Returns whether
     * the current state is actually on screen: true when the window holds the
     * requested view, or when the state is [EntryState.Hidden] and there is
     * nothing to show. False means the view could not be added (for example the
     * overlay permission is missing), so the caller must not treat the window as
     * live.
     */
    fun attach(): Boolean {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        this.scope = scope
        scope.launch {
            // The current state is rendered below; the collector only drives
            // later changes, so drop the initial re-emission.
            controller.state.drop(1).collect { state -> render(state) }
        }
        return render(controller.state.value)
    }

    fun detach() {
        scope?.cancel()
        scope = null
        panelView?.release()
        menu.hide(animated = false)
        removeView()
        removeHighlight()
        // The service is going away: drop the dim now, not after an animation.
        scrimView?.let { scrim -> runCatching { windowManager.removeView(scrim) } }
        scrimView = null
    }

    /**
     * HOPA's own activity came to the front ([inFront]) or lost it. Only the
     * icon and its fan are affected, so re-render just those and leave any
     * running card alone.
     */
    fun setOwnAppInFront(inFront: Boolean) {
        if (ownAppInFront == inFront) return
        ownAppInFront = inFront
        // Not attached yet: [attach] renders with the flag already set.
        if (scope == null) return
        when (val state = controller.state.value) {
            EntryState.Icon, EntryState.Menu -> render(state)
            else -> Unit
        }
    }

    /**
     * A run started or ended: drop/return only the icon and its fan. A running,
     * approval or result card is part of the run and stays on screen; [render]
     * ignores this flag for those states.
     */
    fun setSuppressed(suppressed: Boolean) {
        if (this.suppressed == suppressed) return
        this.suppressed = suppressed
        // Not attached yet: [attach] renders with the flag already set.
        if (scope == null) return
        when (val state = controller.state.value) {
            EntryState.Icon, EntryState.Menu -> render(state)
            else -> Unit
        }
    }

    private fun render(state: EntryState): Boolean {
        // Anything other than the input panel means the mic is off-screen, so
        // stop any in-flight listen before it can outlive the button.
        if (state !is EntryState.Input) {
            panelView?.release()
        }
        // A card over a busy app needs air: dim whatever is underneath from the
        // moment the fan opens until the answer is dismissed. The icon and the
        // fan are re-raised above the scrim so they stay at full contrast.
        when (state) {
            EntryState.Hidden, EntryState.Icon -> hideScrim()
            else -> showScrim()
        }
        return when (state) {
            EntryState.Hidden -> {
                removeView()
                removeHighlight()
                menu.hide(animated = false)
                true
            }
            EntryState.Icon -> {
                removeHighlight()
                // Only the user's own tap collapses the fan with the animation;
                // every other exit already closed it without one.
                menu.hide(animated = true)
                if (suppressed) {
                    // The icon is visually closed, but a HOPA window must stay
                    // on screen: MIUI (and Android's background-activity-start
                    // guard) denies the next ui.launch when the app has no
                    // visible window. The 1x1 shield is transparent and never
                    // takes a touch.
                    showShield()
                } else if (ownAppInFront) {
                    removeView()
                    true
                } else {
                    showIcon()
                }
            }
            EntryState.Menu -> {
                removeHighlight()
                if (suppressed) {
                    menu.hide(animated = false)
                    showShield()
                } else if (ownAppInFront) {
                    // HOPA's own screen: no icon, so no fan either.
                    menu.hide(animated = false)
                    removeView()
                    true
                } else {
                    // Read the anchor before any window is re-ordered: a view
                    // that was just re-added still reports its previous
                    // position until the next layout pass, which is how the fan
                    // ended up in the wrong corner.
                    val location = IntArray(2)
                    val iconBefore = iconView
                    if (iconBefore != null && currentView === iconBefore) {
                        iconBefore.getLocationOnScreen(location)
                    } else {
                        location[0] = iconParams.x
                        location[1] = iconParams.y
                    }
                    val iconShown = showIcon()
                    if (iconShown) {
                        menu.show(
                            location[0],
                            location[1],
                            dp(ICON_SIZE_DP),
                            screen,
                            guideAvailable = controller.isGuideAvailable(),
                        )
                    }
                    iconShown
                }
            }
            is EntryState.GuideStep -> {
                menu.hide(animated = false)
                showGuide(state)
            }
            else -> {
                removeHighlight()
                menu.hide(animated = false)
                showPanel(state)
            }
        }
    }

    private fun showIcon(): Boolean {
        val view = iconView ?: buildIcon().also { iconView = it }
        // The scrim is added above the icon that is already on screen; re-adding
        // the icon afterwards keeps the mascot out of the dim.
        if (scrimView != null && currentView === view) {
            runCatching { windowManager.removeView(view) }
            currentView = null
        }
        return show(view, iconParams)
    }

    /**
     * A 1x1, transparent, tap-through HOPA window kept only while the icon is
     * closed during a run. Removing the last visible HOPA window makes the next
     * `ui.launch` a background activity start; MIUI denies it with
     * "MIUILOG- Permission Denied Activity" even though HOPA holds the
     * accessibility service. This shield is invisible, never takes a touch, and
     * keeps the app's window visible to the system until the run ends.
     */
    private fun showShield(): Boolean {
        val view = shieldView ?: View(service).also { shieldView = it }
        val params = baseLayoutParams(ICON_FLAGS or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE).apply {
            gravity = Gravity.TOP or Gravity.START
            width = 1
            height = 1
            x = 0
            y = screen.y / 2
            alpha = SHIELD_ALPHA
        }
        return show(view, params)
    }

    private fun showGuide(step: EntryState.GuideStep): Boolean {
        val added = showPanel(step, step.bounds)
        if (added) showHighlight(step.bounds) else removeHighlight()
        return added
    }

    private fun showPanel(state: EntryState, avoidBounds: List<Int>? = null): Boolean {
        val view = panelView ?: EntryPanelView(service, controller, laneAdvisor, texts, skin, microphone).also { panelView = it }
        view.render(state)
        // Every card opens next to the icon: the icon is gone while a card is
        // up, so a card pinned to the screen's top edge loses that connection.
        val typing = state is EntryState.Input || state is EntryState.Result
        // Voice opens the card already listening; a keyboard would cover it and
        // compete with the recognizer, so only typed Ask/Guide raise it.
        val keyboard = (state as? EntryState.Input)?.wantsKeyboard == true
        val widthDp = when (state) {
            // A progress line and one Stop button do not need the typing
            // panel's width; a narrow card keeps the app underneath readable.
            is EntryState.Running -> RUNNING_WIDTH_DP
            // Guide copy is longer than a progress line but still one short
            // instruction per step, so it sits between the two widths.
            is EntryState.GuideStep -> GUIDE_WIDTH_DP
            // The typing card is narrower than the Result/Approval cards so the
            // app stays visible while the keyboard is up.
            is EntryState.Input -> INPUT_WIDTH_DP
            else -> PANEL_WIDTH_DP
        }
        val params = anchoredParams(
            view,
            if (typing) PANEL_FLAGS else CARD_FLAGS,
            typing,
            keyboard,
            widthDp,
            avoidBounds,
        )
        currentParams = params
        // A typed field raises the keyboard on tap, so re-run the IME follow when
        // one gains focus; cards with no field (Running, Guide, Approval) get none.
        view.onFieldFocused = if (state is EntryState.Input || state is EntryState.Result) {
            { if (currentView === view) followIme(view, params) }
        } else {
            null
        }
        val added = show(view, params)
        if (added) {
            // The card lands with a short rise instead of a hard switch.
            view.animate().cancel()
            view.alpha = 0f
            view.scaleX = 0.96f
            view.scaleY = 0.96f
            view.animate()
                .alpha(1f)
                .scaleX(1f)
                .scaleY(1f)
                .setDuration(CARD_IN_MS)
                .start()
        }
        if (keyboard) {
            // The keyboard covers the lower screen, so the card has to move up
            // to stay whole; ADJUST_RESIZE would instead shrink the window and
            // cut the Hide button off.
            followIme(view, params)
        }
        if (added && keyboard) {
            // Focus the entry field only after the window has attached this
            // view; a request before attach cannot raise the keyboard.
            view.post { view.focusEntry() }
        }
        return added
    }

    /** Keeps the typing card's bottom above the keyboard, whole. */
    private fun followIme(view: View, params: WindowManager.LayoutParams) {
        // An accessibility overlay never receives the real IME inset: the
        // inset reads as just the navigation bar. The window list knows where
        // the keyboard actually is, so check a few times while it animates in.
        for (delay in IME_CHECKS_MS) {
            view.postDelayed({ moveAboveIme(view, params) }, delay)
        }
    }

    private fun moveAboveIme(view: View, params: WindowManager.LayoutParams) {
        // A delayed IME-check from a typed Input card must not re-apply that
        // Input's params (260dp, focusable) to the card that replaced it after a
        // fast submit; the identity check on view and params is what enforces
        // that. Result is allowed here only for its own params, so its reply
        // field can move above the keyboard it opened on tap.
        if (currentView !== view || currentParams !== params) return
        val state = controller.state.value
        if (state !is EntryState.Input && state !is EntryState.Result) return
        val ime = service.windows.firstOrNull {
            it.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD
        } ?: return
        val bounds = Rect()
        ime.getBoundsInScreen(bounds)
        // Some IMEs report the whole display; only a bottom-half keyboard
        // tells us where the card has to stop.
        if (bounds.top <= screen.y / 2) return
        val target = params.y.coerceAtMost(
            (bounds.top - view.measuredHeight - dp(GUIDE_GAP_DP)).coerceAtLeast(0),
        )
        if (params.y != target) {
            params.y = target
            runCatching { windowManager.updateViewLayout(view, params) }
        }
    }

    private fun show(view: View, params: WindowManager.LayoutParams): Boolean {
        if (currentView === view) {
            // Same view already on screen: apply the fresh params in place. A
            // remove + add would flicker the mascot when the fan opens, and the
            // panel reuses one view across states, so this is how its width,
            // flags, soft-input mode and position actually change per state. A
            // failed update may leave the view still attached, so drop it before
            // clearing the reference: otherwise the next addView fails with
            // "already added" and the window becomes an untracked zombie.
            val updated = runCatching { windowManager.updateViewLayout(view, params) }.isSuccess
            if (!updated) {
                runCatching { windowManager.removeView(view) }
                currentView = null
            }
            return updated
        }
        removeView()
        val added = runCatching { windowManager.addView(view, params) }.isSuccess
        currentView = if (added) view else null
        return added
    }

    private fun showHighlight(bounds: List<Int>?) {
        if (bounds == null || bounds.size != 4) {
            removeHighlight()
            return
        }
        val view = highlightView ?: GuideHighlightView(service).also { highlightView = it }
        view.setBounds(bounds)
        if (currentHighlight != view) {
            val added = runCatching { windowManager.addView(view, highlightParams) }.isSuccess
            currentHighlight = if (added) view else null
        }
    }

    private fun removeView() {
        currentView?.let { view ->
            runCatching { windowManager.removeView(view) }
            if (view === shieldView) shieldView = null
        }
        currentView = null
    }

    /**
     * A full-screen, tap-through dim under the card. It is added before the card
     * so the window order keeps HOPA above it, and it never takes a touch: the
     * app underneath stays visible, just quieter.
     */
    private fun showScrim() {
        if (scrimView != null) return
        val scrim = View(service).apply {
            setBackgroundColor(SCRIM_COLOR)
            // The dim is decoration: it must never be read as the screen.
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
            isFocusable = false
        }
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = 0
            y = 0
        }
        val added = runCatching { windowManager.addView(scrim, params) }.isSuccess
        if (!added) return
        scrimView = scrim
        scrim.alpha = 0f
        scrim.animate().alpha(1f).setDuration(SCRIM_MS).start()
    }

    private fun hideScrim() {
        val scrim = scrimView ?: return
        scrimView = null
        scrim.animate().cancel()
        scrim.animate()
            .alpha(0f)
            .setDuration(SCRIM_MS)
            .withEndAction { runCatching { windowManager.removeView(scrim) } }
            .start()
    }

    private fun removeHighlight() {
        currentHighlight?.let { view -> runCatching { windowManager.removeView(view) } }
        currentHighlight = null
    }

    private fun buildIcon(): ImageView = ImageView(service).apply {
        setBackgroundResource(R.drawable.hopa_icon_bg)
        setImageResource(skin.mascot)
        scaleType = ImageView.ScaleType.CENTER_INSIDE
        val inset = dp(ICON_ART_INSET_DP)
        setPadding(inset, inset, inset, inset)
        contentDescription = texts.iconLabel
        setOnTouchListener { _, event -> onIconTouch(event) }
    }

    private fun onIconTouch(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                dragging = false
                dragOriginX = iconParams.x
                dragOriginY = iconParams.y
                dragStartX = event.rawX.toInt()
                dragStartY = event.rawY.toInt()
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                val dx = event.rawX.toInt() - dragStartX
                val dy = event.rawY.toInt() - dragStartY
                if (!dragging && (abs(dx) > touchSlop || abs(dy) > touchSlop)) {
                    // Close the fan through the controller, not behind its back:
                    // hiding the circles directly would leave the state in Menu
                    // while the circles are gone, so the next tap would close a
                    // fan that is not there.
                    if (controller.state.value == EntryState.Menu) {
                        controller.onIconTapped()
                    }
                    dragging = true
                }
                if (dragging) {
                    iconParams.x = clampX(dragOriginX + dx)
                    iconParams.y = clampY(dragOriginY + dy)
                    iconView?.let { view -> runCatching { windowManager.updateViewLayout(view, iconParams) } }
                }
                return true
            }
            MotionEvent.ACTION_UP -> {
                // A quick stationary press toggles, a hold past the long-press
                // timeout opens voice, and a drag saves the position, in that
                // order. No timer needed: the duration check here already tells
                // the hold apart from a tap.
                val duration = event.eventTime - event.downTime
                when {
                    EntryGestures.isTap(dragging, duration, longPressTimeout.toLong()) -> controller.onIconTapped()
                    EntryGestures.isLongPress(dragging, duration, longPressTimeout.toLong()) ->
                        controller.onVoiceChosenFromIcon()
                    dragging -> persistence.savePosition(iconParams.x, iconParams.y)
                }
                return true
            }
            else -> return false
        }
    }

    private fun iconLayoutParams(): WindowManager.LayoutParams =
        baseLayoutParams(ICON_FLAGS).apply {
            gravity = Gravity.TOP or Gravity.START
            width = dp(ICON_SIZE_DP)
            height = dp(ICON_SIZE_DP)
            val position = persistence.position()
            x = position?.first ?: defaultX()
            y = position?.second ?: defaultY()
        }

    /**
     * Every card is anchored to the icon instead of the screen: above the icon,
     * flipping below when it would run off the top edge, and centred over the
     * icon horizontally. Both offsets are clamped so the card never leaves the
     * screen. The view is measured first so its height is known before it is
     * positioned; a typed panel also asks for the keyboard here, because a
     * focusable window is the only way an EditText in an overlay can take it.
     * A voice panel asks for the keyboard to stay down instead.
     */
    private fun anchoredParams(
        view: View,
        flags: Int,
        typing: Boolean,
        keyboard: Boolean,
        widthDp: Int,
        avoidBounds: List<Int>? = null,
    ): WindowManager.LayoutParams = baseLayoutParams(flags).apply {
        gravity = Gravity.TOP or Gravity.START
        val panelWidth = dp(widthDp)
        width = panelWidth
        // A long answer must not run under the navigation bar: cap the card and
        // let its body scroll instead of clipping the way forward.
        val maxHeight = (screen.y - dp(TOP_MARGIN_DP) - dp(BOTTOM_MARGIN_DP))
            .coerceAtLeast(dp(MIN_CARD_DP))
        // Header, footer and paddings live inside the card; the answer gets the
        // rest so a long reply never pushes "Open chat" under the nav bar.
        (view as? EntryPanelView)?.answerMaxHeightPx =
            (maxHeight - dp(ANSWER_CHROME_DP)).coerceAtLeast(dp(120))
        view.measure(
            View.MeasureSpec.makeMeasureSpec(panelWidth, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(maxHeight, View.MeasureSpec.AT_MOST),
        )
        val cardHeight = minOf(view.measuredHeight, maxHeight)
        val gap = dp(GUIDE_GAP_DP)
        val iconSize = dp(ICON_SIZE_DP)
        x = (iconParams.x + iconSize / 2 - panelWidth / 2)
            .coerceIn(0, (screen.x - panelWidth).coerceAtLeast(0))
        val above = iconParams.y - cardHeight - gap
        val below = iconParams.y + iconSize + gap
        y = (if (above >= dp(TOP_MARGIN_DP)) above else below)
            .coerceIn(
                dp(TOP_MARGIN_DP),
                (screen.y - cardHeight - dp(BOTTOM_MARGIN_DP)).coerceAtLeast(dp(TOP_MARGIN_DP)),
            )
        // A guide step's highlight frames the target on screen, and the icon's
        // saved spot can sit exactly over it; nudge the card off the target so
        // the step the person must tap stays visible.
        if (avoidBounds?.size == 4) {
            y = GuideCardPlacement.y(y, cardHeight, avoidBounds[1], avoidBounds[3], screen.y, gap)
                .coerceIn(
                    dp(TOP_MARGIN_DP),
                    (screen.y - cardHeight - dp(BOTTOM_MARGIN_DP)).coerceAtLeast(dp(TOP_MARGIN_DP)),
                )
        }
        if (typing) {
            // No resize and no pan: the insets listener moves the card itself,
            // which keeps every button on screen instead of clipping the last.
            val imeState = if (keyboard) {
                WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE
            } else {
                WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN
            }
            softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING or imeState
        }
    }

    private fun highlightLayoutParams(): WindowManager.LayoutParams =
        WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            HIGHLIGHT_FLAGS,
            PixelFormat.TRANSLUCENT,
        ).apply {
            // Full-screen so the guide bounds, which are absolute screen
            // pixels, line up with the view's (0, 0).
            gravity = Gravity.TOP or Gravity.START
            x = 0
            y = 0
        }

    private fun baseLayoutParams(flags: Int) = WindowManager.LayoutParams(
        WindowManager.LayoutParams.WRAP_CONTENT,
        WindowManager.LayoutParams.WRAP_CONTENT,
        WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
        flags,
        PixelFormat.TRANSLUCENT,
    )

    private fun clampX(x: Int): Int = x.coerceIn(0, (screen.x - dp(ICON_SIZE_DP)).coerceAtLeast(0))

    private fun clampY(y: Int): Int = y.coerceIn(0, (screen.y - dp(ICON_SIZE_DP)).coerceAtLeast(0))

    private fun defaultX(): Int = screen.x - dp(ICON_SIZE_DP) - dp(ICON_MARGIN_DP)

    private fun defaultY(): Int = dp(ICON_MARGIN_DP)

    private fun displaySize(): Point =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val bounds = windowManager.currentWindowMetrics.bounds
            Point(bounds.width(), bounds.height())
        } else {
            @Suppress("DEPRECATION")
            Point().also { windowManager.defaultDisplay.getRealSize(it) }
        }

    private fun dp(value: Int): Int =
        (value * service.resources.displayMetrics.density).toInt()

    private companion object {
        const val ICON_SIZE_DP = 56
        /** The shield is a single pixel at 1% opacity: present, never seen. */
        const val SHIELD_ALPHA = 0.01f
        const val ICON_ART_INSET_DP = 5
        const val ICON_MARGIN_DP = 16
        const val PANEL_WIDTH_DP = 300
        const val INPUT_WIDTH_DP = 260
        const val GUIDE_WIDTH_DP = 260
        const val RUNNING_WIDTH_DP = 200
        const val GUIDE_GAP_DP = 8
        const val TOP_MARGIN_DP = 12
        /** Clears gesture navigation plus a little air under the card. */
        const val BOTTOM_MARGIN_DP = 72
        const val MIN_CARD_DP = 160
        /** Space the header, footer and paddings need inside the card. */
        const val ANSWER_CHROME_DP = 170
        const val CARD_IN_MS = 180L
        const val SCRIM_MS = 160L
        /** Every pixel of the app underneath loses about a third of its light. */
        const val SCRIM_COLOR = 0x59000000
        // The keyboard animates in; check a few times rather than once.
        val IME_CHECKS_MS = longArrayOf(250, 600, 1100)
        const val ICON_FLAGS =
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
        // The panel is focusable so its field can take the keyboard. Cards use
        // ICON_FLAGS: they have buttons but nothing to type into.
        const val PANEL_FLAGS = WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
        const val CARD_FLAGS = ICON_FLAGS
        // The highlight must never intercept a tap meant for the app underneath.
        // NO_LIMITS lets the window cover the whole display instead of starting
        // below the status bar, so absolute screen bounds are not clipped at the
        // bottom; the view also corrects for any inset it still gets.
        const val HIGHLIGHT_FLAGS =
            WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
    }
}
