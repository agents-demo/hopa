package com.hopa.agent.decision.hybrid

import com.hopa.contracts.wire.Action
import com.hopa.contracts.wire.Observation
import com.hopa.contracts.wire.ObservationNode
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Slider (SeekBar) target parsing + horizontal drag geometry, ported from
 * `hopa/integrations/androidworld/slider_rule.py`.
 *
 * Turns "turn brightness to max / min / N%" into a horizontal drag from the
 * SeekBar center past the target edge (60 px overshoot defeats track padding).
 */
object HybridSliderRule {
    private val MAX_RE = Regex("""\b(?:max|maximum|highest|full|brightest)\b""", RegexOption.IGNORE_CASE)
    private val MIN_RE = Regex("""\b(?:min|minimum|lowest|dim|dimmest|darkest)\b""", RegexOption.IGNORE_CASE)
    private val PCT_RE = Regex("""(\d{1,3})\s*%""")
    private const val OVERSHOOT_PX = 60

    /** Target slider level in `[0.0, 1.0]`, or `null` when [goal] sets no level. */
    fun parseTarget(goal: String): Double? {
        if (MAX_RE.containsMatchIn(goal)) return 1.0
        if (MIN_RE.containsMatchIn(goal)) return 0.0
        PCT_RE.find(goal)?.let { m ->
            val pct = m.groupValues[1].toIntOrNull() ?: return null
            return (pct / 100.0).coerceIn(0.0, 1.0)
        }
        return null
    }

    /** True when [className] is an Android SeekBar slider widget. */
    fun isSlider(className: String): Boolean = className.contains("seekbar", ignoreCase = true)

    /**
     * Compute `((startX, startY), (endX, endY))` to drag a horizontal SeekBar
     * (`bounds = [xMin, yMin, xMax, yMax]`) to [level] in `[0.0, 1.0]`.
     */
    fun slidePlan(bounds: List<Int>, level: Double): Pair<Pair<Int, Int>, Pair<Int, Int>> {
        val xMin = bounds[0]
        val yMin = bounds[1]
        val xMax = bounds[2]
        val yMax = bounds[3]
        val midX = (xMin + xMax) / 2
        val midY = (yMin + yMax) / 2
        val targetX = when {
            level >= 0.999 -> xMax + OVERSHOOT_PX
            level <= 0.001 -> xMin - OVERSHOOT_PX
            else -> (xMin + level * (xMax - xMin)).roundToInt()
        }
        return (midX to midY) to (targetX to midY)
    }

    /**
     * When [goal] specifies a slider level and a visible SeekBar hasn't been
     * adjusted yet, return `(Action(ui.swipe), key, reason)`.
     */
    fun findAndPlan(
        obs: Observation?,
        goal: String,
        alreadySlidKeys: Set<String>,
    ): Triple<Action, String, String>? {
        if (obs == null) return null
        val level = parseTarget(goal) ?: return null
        val slider = HybridPickerHelpers.visibleNonIme(obs.tree).firstOrNull { n ->
            isSlider(n.type) && n.bounds != null && n.bounds!!.size >= 4 &&
                n.bounds!![2] > n.bounds!![0] && n.bounds!![3] > n.bounds!![1] &&
                sliderKey(n) !in alreadySlidKeys
        } ?: return null
        val (start, end) = slidePlan(slider.bounds!!, level)
        val sw = obs.screenSize.width.takeIf { it > 0 } ?: 1080
        val toX = end.first.coerceIn(0, sw - 1)
        val act = Action(
            kind = "ui.swipe",
            ref = slider.ref.ifBlank { null },
            x = start.first,
            y = start.second,
            toX = toX,
            toY = end.second,
        )
        val pctLabel = (level * 100.0).roundToInt()
        return Triple(act, sliderKey(slider), "drag slider to $pctLabel%")
    }

    private fun sliderKey(n: ObservationNode): String =
        n.id.substringAfterLast(":id/").ifBlank { n.ref.ifBlank { "${n.bounds}" } }.lowercase(Locale.US)
}
