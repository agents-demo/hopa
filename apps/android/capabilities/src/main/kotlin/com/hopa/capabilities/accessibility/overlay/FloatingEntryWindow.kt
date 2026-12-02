package com.hopa.capabilities.accessibility.overlay

import android.accessibilityservice.AccessibilityService
import android.graphics.PixelFormat
import android.graphics.Point
import android.graphics.Typeface
import android.os.Build
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.widget.TextView
import com.hopa.capabilities.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import kotlin.math.abs

/**
 * Draws the [EntryController]'s state as a single always-on-top overlay.
 *
 * Exactly one `WindowManager` layout exists at a time: the draggable icon, or
 * the panel/card for every other visible state. [attach] starts collecting
 * [EntryController.state] on the main thread; [detach] removes the view and
 * cancels the collector. The window never speaks: answer speech is the runner's.
 */
class FloatingEntryWindow(
    private val service: AccessibilityService,
    private val controller: EntryController,
    private val persistence: EntryPersistence,
) {
    private val windowManager = service.getSystemService(WindowManager::class.java)

    private var scope: CoroutineScope? = null
    private var currentView: View? = null
    private var iconView: TextView? = null
    private var panelView: EntryPanelView? = null

    private val iconParams: WindowManager.LayoutParams by lazy { iconLayoutParams() }
    private val panelParams: WindowManager.LayoutParams by lazy { panelLayoutParams() }
    private val screen: Point by lazy { displaySize() }
    private val touchSlop: Int = ViewConfiguration.get(service).scaledTouchSlop

    private var dragStartX = 0
    private var dragStartY = 0
    private var dragOriginX = 0
    private var dragOriginY = 0
    private var dragging = false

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
        removeView()
    }

    private fun render(state: EntryState): Boolean {
        // Anything other than the input panel means the mic is off-screen, so
        // stop any in-flight listen before it can outlive the button.
        if (state != EntryState.Panel) {
            panelView?.release()
        }
        return when (state) {
            EntryState.Hidden -> {
                removeView()
                true
            }
            EntryState.Icon -> showIcon()
            else -> showPanel(state)
        }
    }

    private fun showIcon(): Boolean {
        val view = iconView ?: buildIcon().also { iconView = it }
        return show(view, iconParams)
    }

    private fun showPanel(state: EntryState): Boolean {
        val view = panelView ?: EntryPanelView(service, controller).also { panelView = it }
        view.render(state)
        val added = show(view, panelParams)
        if (added) {
            // Focus the entry field only after the window has attached this
            // view; that is what makes FLAG_ALT_FOCUSABLE_IM open the keyboard.
            view.post { view.focusEntry() }
        }
        return added
    }

    private fun show(view: View, params: WindowManager.LayoutParams): Boolean {
        removeView()
        val added = runCatching { windowManager.addView(view, params) }.isSuccess
        currentView = if (added) view else null
        return added
    }

    private fun removeView() {
        currentView?.let { view -> runCatching { windowManager.removeView(view) } }
        currentView = null
    }

    private fun buildIcon(): TextView = TextView(service).apply {
        setBackgroundResource(R.drawable.hopa_icon_bg)
        text = ICON_MARK
        textSize = 24f
        typeface = Typeface.DEFAULT_BOLD
        gravity = Gravity.CENTER
        setTextColor(service.getColor(R.color.hopa_on_icon))
        contentDescription = service.getString(R.string.overlay_icon_label)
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
                if (dragging) {
                    persistence.savePosition(iconParams.x, iconParams.y)
                } else {
                    controller.onIconTapped()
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

    private fun panelLayoutParams(): WindowManager.LayoutParams =
        baseLayoutParams(PANEL_FLAGS).apply {
            // The panel is not dragged, so unlike the icon it does not need
            // TOP|START x/y offsets: center it horizontally, pin it to the top.
            gravity = Gravity.CENTER_HORIZONTAL or Gravity.TOP
            width = dp(PANEL_WIDTH_DP)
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
        const val ICON_MARK = "H"
        const val ICON_SIZE_DP = 56
        const val ICON_MARGIN_DP = 16
        const val PANEL_WIDTH_DP = 300
        const val ICON_FLAGS =
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
        const val PANEL_FLAGS = ICON_FLAGS or WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM
    }
}
