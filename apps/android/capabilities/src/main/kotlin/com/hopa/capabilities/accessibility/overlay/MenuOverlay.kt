package com.hopa.capabilities.accessibility.overlay

import android.accessibilityservice.AccessibilityService
import android.graphics.PixelFormat
import android.graphics.Point
import android.provider.Settings
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.WindowManager
import android.view.animation.OvershootInterpolator
import android.widget.ImageButton
import android.widget.ImageView
import com.hopa.capabilities.R

/**
 * The four action circles the floating menu fans out into.
 *
 * Each circle is its own small always-on-top window rather than one shared
 * layout, so taps in the gaps between them reach the app underneath. Built and
 * shown standalone here; a later task wires [show]/[hide] into
 * [FloatingEntryWindow].
 *
 * Two counters keep the reopen race safe. [generation] is bumped at the start
 * of both [show] and [hide]; an animated close's end action removes its window
 * only while the generation it captured is still current, so a stale close can
 * never remove a freshly added circle. [closing] makes [hide] idempotent: a
 * second close while one is already animating is a no-op. [show] first calls
 * [hide] with `animated = false`, which cancels any in-flight close and removes
 * its windows synchronously before the new circles are added. Every
 * add/remove is wrapped in [runCatching], so a double remove or an
 * already-gone window never throws out of the accessibility service.
 */
class MenuOverlay(
    private val service: AccessibilityService,
    private val windowManager: WindowManager,
    private val onAction: (MenuAction) -> Unit,
) {
    private val resolver = service.contentResolver

    /** Bumped at the start of both [show] and [hide]; stale closes check it. */
    private var generation = 0

    /** True while an animated close is in flight, so a second [hide] is ignored. */
    private var closing = false

    /** Guide's circle is greyed while HOPA is not ready on this phone. */
    private var guideAvailable = true

    /** The circles currently on screen, in Ask, Guide, Voice, Hide order. */
    private val circles = mutableListOf<ImageButton>()

    fun show(
        anchorX: Int,
        anchorY: Int,
        anchorSize: Int,
        screen: Point,
        guideAvailable: Boolean = true,
    ) {
        // Clear any close still animating before it can race the new circles.
        hide(animated = false)
        this.guideAvailable = guideAvailable
        generation++
        val corners = MenuFan.corners(
            anchorX = anchorX,
            anchorY = anchorY,
            anchorSize = anchorSize,
            circleSize = dp(CIRCLE_SIZE_DP),
            screenWidth = screen.x,
            screenHeight = screen.y,
            radius = dp(FAN_RADIUS_DP),
            margin = dp(FAN_MARGIN_DP),
        )
        MenuAction.entries.forEachIndexed { index, action ->
            val (x, y) = corners[index]
            val view = buildCircle(action)
            val added = runCatching { windowManager.addView(view, circleParams(x, y)) }.isSuccess
            if (added) {
                circles += view
                animateOpen(view, index)
            }
        }
        circles.firstOrNull()?.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
    }

    fun hide(animated: Boolean = true) {
        if (animated && closing) return
        generation++
        if (circles.isEmpty()) {
            closing = false
            return
        }
        val toRemove = circles.toList()
        // One tick per close; the synchronous cleanup below is not a close event.
        if (animated) {
            circles.first().performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
        }
        val animateOut = animated && !animationsDisabled()
        closing = animateOut
        toRemove.forEachIndexed { index, view ->
            view.animate().cancel()
            if (animateOut) {
                val captured = generation
                view.animate()
                    .alpha(0f)
                    .setDuration(CLOSE_MS)
                    .setStartDelay(closeDelay(index, toRemove.size))
                    .withEndAction {
                        if (captured == generation) {
                            runCatching { windowManager.removeView(view) }
                            circles.remove(view)
                            if (circles.isEmpty()) closing = false
                        }
                    }
                    .start()
            } else {
                runCatching { windowManager.removeView(view) }
                circles.remove(view)
            }
        }
    }

    private fun animateOpen(view: View, index: Int) {
        view.scaleX = OPEN_SCALE
        view.scaleY = OPEN_SCALE
        view.alpha = 0f
        if (animationsDisabled()) {
            view.scaleX = 1f
            view.scaleY = 1f
            view.alpha = 1f
            return
        }
        view.animate()
            .scaleX(1f)
            .scaleY(1f)
            .alpha(1f)
            .setDuration(OPEN_MS)
            .setInterpolator(OvershootInterpolator(OVERSHOOT_TENSION))
            .setStartDelay(index * STAGGER_MS)
            .start()
    }

    private fun buildCircle(action: MenuAction): ImageButton = ImageButton(service).apply {
        setBackgroundResource(R.drawable.hopa_menu_circle_bg)
        setImageResource(action.drawableRes())
        scaleType = ImageView.ScaleType.CENTER
        val padding = dp(GLYPH_PADDING_DP)
        setPadding(padding, padding, padding, padding)
        contentDescription = service.getString(action.labelRes())
        if (action == MenuAction.GUIDE && !guideAvailable) alpha = UNAVAILABLE_ALPHA
        setOnClickListener { onAction(action) }
    }

    private fun circleParams(x: Int, y: Int): WindowManager.LayoutParams =
        WindowManager.LayoutParams(
            dp(CIRCLE_SIZE_DP),
            dp(CIRCLE_SIZE_DP),
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            CIRCLE_FLAGS,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            this.x = x
            this.y = y
        }

    /** Closes in reverse fan order: the last circle leaves first. */
    private fun closeDelay(index: Int, count: Int): Long = (count - 1 - index) * STAGGER_MS

    private fun animationsDisabled(): Boolean =
        Settings.Global.getFloat(resolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f

    private fun dp(value: Int): Int =
        (value * service.resources.displayMetrics.density).toInt()

    private companion object {
        const val CIRCLE_SIZE_DP = 48
        const val GLYPH_PADDING_DP = 12
        const val FAN_RADIUS_DP = 104
        const val FAN_MARGIN_DP = 8
        const val OPEN_SCALE = 0.35f
        const val OVERSHOOT_TENSION = 0.7f
        const val OPEN_MS = 200L
        const val CLOSE_MS = 120L
        const val STAGGER_MS = 40L
        const val UNAVAILABLE_ALPHA = 0.4f
        const val CIRCLE_FLAGS =
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
    }
}

private fun MenuAction.drawableRes(): Int = when (this) {
    MenuAction.ASK -> R.drawable.ic_ask
    MenuAction.GUIDE -> R.drawable.ic_guide
    MenuAction.VOICE -> R.drawable.ic_voice
    MenuAction.HIDE -> R.drawable.ic_hide
}

private fun MenuAction.labelRes(): Int = when (this) {
    MenuAction.ASK -> R.string.overlay_menu_ask
    MenuAction.GUIDE -> R.string.overlay_menu_guide
    MenuAction.VOICE -> R.string.overlay_menu_voice
    MenuAction.HIDE -> R.string.overlay_menu_hide
}
