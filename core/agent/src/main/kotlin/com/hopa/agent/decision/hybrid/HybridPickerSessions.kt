package com.hopa.agent.decision.hybrid

import com.hopa.contracts.wire.Action
import com.hopa.contracts.wire.Observation
import com.hopa.contracts.wire.ObservationNode
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Pure Kotlin state machines for standard Android/Material DatePicker and TimePicker
 * dialogs, ported from `hopa/integrations/androidworld/picker_rule.py`.
 *
 * Drives pickers deterministically (day cell + month nav + OK; keyboard mode toggle +
 * hour/minute + AM/PM + OK) so the 4B VLM never wastes steps on radial clocks.
 */
object HybridPickerHelpers {
    internal val TIME_PICKER_RE = Regex(
        """(?i)(?:material_timepicker|material_clock|radial_picker|time_?picker)""",
    )
    internal val DATE_PICKER_RE = Regex(
        """(?i)(?:date_?picker|material_calendar)""",
    )
    private val IME_RE = Regex("""(?i)key_pos_|inputmethod|keyboard_view""")
    private val HHMM_RE = Regex("""^(\d{1,2}):(\d{2})$""")
    private val ISO_DATE_RE = Regex("""^(\d{4})-(\d{2})-(\d{2})$""")
    private val END_ROLE_RE = Regex("""(?i)(?:^|[^a-z0-9])(?:end|ends|until|stop)(?:$|[^a-z0-9])""")
    private val START_ROLE_RE = Regex("""(?i)(?:^|[^a-z0-9])(?:start|starts|begin|begins|from|time)(?:$|[^a-z0-9])""")
    private val NEXT_MONTH_RE = Regex("""(?i)(?:next\s+month|(?:^|[_:/])next$)""")
    private val PREV_MONTH_RE = Regex("""(?i)(?:prev(?:ious)?\s+month|(?:^|[_:/])prev$)""")

    private val MONTH_MAP: Map<String, Int> = mapOf(
        "january" to 1, "jan" to 1,
        "february" to 2, "feb" to 2,
        "march" to 3, "mar" to 3,
        "april" to 4, "apr" to 4,
        "may" to 5,
        "june" to 6, "jun" to 6,
        "july" to 7, "jul" to 7,
        "august" to 8, "aug" to 8,
        "september" to 9, "sep" to 9, "sept" to 9,
        "october" to 10, "oct" to 10,
        "november" to 11, "nov" to 11,
        "december" to 12, "dec" to 12,
    )
    private val MONTH_ALT = MONTH_MAP.keys.sortedByDescending { it.length }.joinToString("|")
    private val DAY_DESC_DMY_RE = Regex("""(?i)\b(\d{1,2})\s+($MONTH_ALT)\.?\s+(\d{4})\b""")
    private val DAY_DESC_MDY_RE = Regex("""(?i)\b($MONTH_ALT)\.?\s+(\d{1,2}),?\s+(\d{4})\b""")
    private val DAY_DESC_ISO_RE = Regex("""\b(\d{4})-(\d{2})-(\d{2})\b""")

    data class TargetTimes(val start24: String, val end24: String)

    fun resolveTargetDateIso(params: Map<String, String>): String {
        val raw = (params["start_date"] ?: params["date"]).orEmpty().trim()
        return if (ISO_DATE_RE.matches(raw)) raw else ""
    }

    fun resolveTargetTimes(params: Map<String, String>): TargetTimes? {
        val rawStart = (params["start_time"] ?: params["time"]).orEmpty().trim()
        val ms = HHMM_RE.matchEntire(rawStart) ?: return null
        val sh = ms.groupValues[1].toIntOrNull() ?: return null
        val sm = ms.groupValues[2].toIntOrNull() ?: return null
        if (sh !in 0..23 || sm !in 0..59) return null
        val start24 = String.format(Locale.US, "%02d:%02d", sh, sm)
        var end24 = ""
        val rawEnd = params["end_time"].orEmpty().trim()
        HHMM_RE.matchEntire(rawEnd)?.let { me ->
            val eh = me.groupValues[1].toIntOrNull()
            val em = me.groupValues[2].toIntOrNull()
            if (eh != null && em != null && eh in 0..23 && em in 0..59) {
                end24 = String.format(Locale.US, "%02d:%02d", eh, em)
            }
        }
        if (end24.isEmpty()) {
            val dur = Regex("""(\d+)""").find(params["duration"].orEmpty())?.groupValues?.get(1)?.toIntOrNull()
            if (dur != null && dur in 1..1440) {
                val total = (sh * 60 + sm + dur) % 1440
                end24 = String.format(Locale.US, "%02d:%02d", total / 60, total % 60)
            }
        }
        return TargetTimes(start24 = start24, end24 = if (end24 == start24) "" else end24)
    }

    fun isTimePickerOpen(obs: Observation?): Boolean {
        if (obs == null) return false
        var hasTime = false
        for (n in visibleNonIme(obs.tree)) {
            val blob = "${n.type} ${n.id}"
            if (DATE_PICKER_RE.containsMatchIn(blob)) return false
            if (TIME_PICKER_RE.containsMatchIn(blob)) hasTime = true
        }
        return hasTime
    }

    fun isDatePickerOpen(obs: Observation?): Boolean {
        if (obs == null) return false
        return visibleNonIme(obs.tree).any { DATE_PICKER_RE.containsMatchIn("${it.type} ${it.id}") }
    }

    fun visibleNonIme(root: ObservationNode): List<ObservationNode> {
        val out = ArrayList<ObservationNode>(64)
        fun walk(node: ObservationNode, depth: Int) {
            if (depth > 32 || out.size >= 256 || !node.visible) return
            if (IME_RE.containsMatchIn(node.id)) return
            out += node
            for (c in node.children) walk(c, depth + 1)
        }
        walk(root, 0)
        return out
    }

    internal fun parseDayDescYmd(desc: String): Triple<Int, Int, Int>? {
        DAY_DESC_ISO_RE.find(desc)?.let {
            return Triple(it.groupValues[1].toInt(), it.groupValues[2].toInt(), it.groupValues[3].toInt())
        }
        DAY_DESC_DMY_RE.find(desc)?.let {
            val m = MONTH_MAP[it.groupValues[2].lowercase(Locale.US)] ?: return null
            return Triple(it.groupValues[3].toInt(), m, it.groupValues[1].toInt())
        }
        DAY_DESC_MDY_RE.find(desc)?.let {
            val m = MONTH_MAP[it.groupValues[1].lowercase(Locale.US)] ?: return null
            return Triple(it.groupValues[3].toInt(), m, it.groupValues[2].toInt())
        }
        return null
    }

    internal fun tapOf(node: ObservationNode): Action = Action(
        kind = "ui.tap",
        ref = node.ref.ifBlank { null },
        x = center(node.bounds, 0),
        y = center(node.bounds, 1),
    )

    internal fun center(bounds: List<Int>?, axis: Int): Int? {
        if (bounds == null || bounds.size < 4) return null
        val v = if (axis == 0) (bounds[0] + bounds[2]) / 2 else (bounds[1] + bounds[3]) / 2
        return v.takeIf { it > 0 }
    }

    internal fun inferOpenerRole(lastTapLabel: String, lastTapId: String): String {
        val blob = "$lastTapLabel $lastTapId"
        if (END_ROLE_RE.containsMatchIn(blob)) return "end"
        if (START_ROLE_RE.containsMatchIn(blob)) return "start"
        return ""
    }

    internal fun findDateOk(nodes: List<ObservationNode>): ObservationNode? {
        var fallback: ObservationNode? = null
        for (n in nodes) {
            val idLow = n.id.lowercase(Locale.US)
            val txt = n.text.ifBlank { n.description }.trim().lowercase(Locale.US)
            if (idLow.contains("confirm_button") || idLow.endsWith("button1")) return n
            if (fallback == null && (txt == "ok" || txt == "save") && n.clickable) fallback = n
        }
        return fallback
    }

    internal fun findTimeOk(nodes: List<ObservationNode>): ObservationNode? {
        var fallback: ObservationNode? = null
        for (n in nodes) {
            val idLow = n.id.lowercase(Locale.US)
            val txt = n.text.ifBlank { n.description }.trim().lowercase(Locale.US)
            if (idLow.contains("material_timepicker_ok_button") || (idLow.contains("timepicker") && idLow.contains("ok"))) return n
            if (fallback == null && txt == "ok" && n.clickable) fallback = n
        }
        return fallback
    }

    internal fun findMonthNav(nodes: List<ObservationNode>, direction: String): ObservationNode? {
        val pat = if (direction == "next") NEXT_MONTH_RE else PREV_MONTH_RE
        return nodes.firstOrNull { n ->
            val tail = n.id.substringAfterLast(":id/")
            (n.description.isNotBlank() && pat.containsMatchIn(n.description)) ||
                (tail.isNotBlank() && pat.containsMatchIn(tail))
        }
    }

    internal fun findPeriodButton(nodes: List<ObservationNode>, wantPm: Boolean): Pair<ObservationNode, Boolean>? {
        val ridKey = if (wantPm) "pm_button" else "am_button"
        val txtKey = if (wantPm) "pm" else "am"
        for (n in nodes) {
            val rid = n.id.lowercase(Locale.US)
            val txt = n.text.ifBlank { n.description }.trim().lowercase(Locale.US)
            if ((rid.contains(ridKey) && rid.contains("material_clock_period")) ||
                (rid.contains("period") && txt == txtKey)
            ) {
                return n to n.checked
            }
        }
        return null
    }
}

/** Per-goal state machine driving standard Android/Material DatePicker dialogs. */
class DatePickerSession {
    private var tappedTargetIso: String = ""
    private var stepsInSession: Int = 0

    fun reset() {
        tappedTargetIso = ""
        stepsInSession = 0
    }

    fun planNext(obs: Observation?, params: Map<String, String>): Pair<Action, String>? {
        if (!HybridPickerHelpers.isDatePickerOpen(obs) || obs == null) {
            reset()
            return null
        }
        val targetIso = HybridPickerHelpers.resolveTargetDateIso(params)
        if (targetIso.isEmpty() || stepsInSession >= 12) return null
        val (ty, tm, td) = targetIso.split("-").map { it.toInt() }
        val nodes = HybridPickerHelpers.visibleNonIme(obs.tree)

        val dayHit = nodes.firstOrNull { n ->
            HybridPickerHelpers.parseDayDescYmd(n.description) == Triple(ty, tm, td)
        }
        if (dayHit != null) {
            if (tappedTargetIso == targetIso || dayHit.checked) {
                val ok = HybridPickerHelpers.findDateOk(nodes) ?: return null
                stepsInSession++
                tappedTargetIso = ""
                return HybridPickerHelpers.tapOf(ok) to "confirm date $targetIso"
            }
            tappedTargetIso = targetIso
            stepsInSession++
            return HybridPickerHelpers.tapOf(dayHit) to "select date $targetIso"
        }

        val counts = HashMap<Pair<Int, Int>, Int>()
        for (n in nodes) {
            val num = n.text.trim().toIntOrNull() ?: continue
            if (num !in 1..31) continue
            val parsed = HybridPickerHelpers.parseDayDescYmd(n.description) ?: continue
            val ym = parsed.first to parsed.second
            counts[ym] = (counts[ym] ?: 0) + 1
        }
        val dispYm = counts.maxByOrNull { it.value }?.key ?: return null
        val cmp = compareValuesBy(ty to tm, dispYm, { it.first }, { it.second })
        if (cmp == 0) return null
        val dir = if (cmp > 0) "next" else "prev"
        val nav = HybridPickerHelpers.findMonthNav(nodes, dir) ?: return null
        stepsInSession++
        return HybridPickerHelpers.tapOf(nav) to "navigate $dir month toward $targetIso"
    }
}

/** Per-goal state machine driving standard Material TimePicker dialogs via text input. */
class TimePickerSession {
    private var activeRole: String = ""
    private var toggledTextMode: Boolean = false
    private var typedHour: Boolean = false
    private var typedMinute: Boolean = false
    private var focusedMinute: Boolean = false
    private var tappedPeriod: Boolean = false
    private var stepsInSession: Int = 0
    private val completedRoles: MutableSet<String> = mutableSetOf()

    fun reset() {
        clearDialog()
        completedRoles.clear()
    }

    private fun clearDialog() {
        activeRole = ""
        toggledTextMode = false
        typedHour = false
        typedMinute = false
        focusedMinute = false
        tappedPeriod = false
        stepsInSession = 0
    }

    fun planNext(
        obs: Observation?,
        params: Map<String, String>,
        lastTapLabel: String = "",
        lastTapId: String = "",
    ): Pair<Action, String>? {
        if (!HybridPickerHelpers.isTimePickerOpen(obs) || obs == null) {
            clearDialog()
            return null
        }
        val targets = HybridPickerHelpers.resolveTargetTimes(params) ?: return null
        if (activeRole.isEmpty()) {
            var role = HybridPickerHelpers.inferOpenerRole(lastTapLabel, lastTapId)
            if (role.isEmpty()) {
                role = if ("start" in completedRoles && targets.end24.isNotEmpty()) "end" else "start"
            }
            if (role == "end" && targets.end24.isEmpty()) return null
            clearDialog()
            activeRole = role
        }
        if (stepsInSession >= 6) return null

        val hhmm = if (activeRole == "end") targets.end24 else targets.start24
        if (hhmm.isEmpty()) return null
        val (th, tm) = hhmm.split(":").map { it.toInt() }
        val targetMin = String.format(Locale.US, "%02d", tm)

        val nodes = HybridPickerHelpers.visibleNonIme(obs.tree)
        val sw = obs.screenSize.width.takeIf { it > 0 } ?: 1080
        val (hourNode, minNode) = findTimeInputs(nodes, sw)
        if (hourNode == null && minNode == null) {
            if (!toggledTextMode) {
                val toggle = HybridHelpers.timePickerModeToggleAction(obs) ?: return null
                toggledTextMode = true
                stepsInSession++
                return toggle to "switch $activeRole time picker to text input"
            }
            return null
        }

        val wantPm = th >= 12
        val periodHit = HybridPickerHelpers.findPeriodButton(nodes, wantPm)
        val targetHour = if (periodHit != null) {
            String.format(Locale.US, "%02d", if (th % 12 == 0) 12 else th % 12)
        } else {
            String.format(Locale.US, "%02d", th)
        }

        if (hourNode != null) {
            val curH = hourNode.text.trim().toIntOrNull()
            val hOk = curH != null && curH == targetHour.toInt()
            if (!typedHour && !hOk) {
                typedHour = true
                stepsInSession++
                return Action(kind = "ui.type", ref = hourNode.ref.ifBlank { null }, text = targetHour) to
                    "set $activeRole hour to $targetHour"
            }
            if (minNode == null && !typedMinute && !focusedMinute && tm != 0) {
                val b = hourNode.bounds
                if (b != null && b.size >= 4 && b[2] > b[0] && b[3] > b[1]) {
                    val hw = b[2] - b[0]
                    val mx = minOf((sw * 0.85).roundToInt(), maxOf(sw / 2 + 10, (b[2] + hw * 0.75).roundToInt()))
                    val my = (b[1] + b[3]) / 2
                    typedHour = true
                    focusedMinute = true
                    stepsInSession++
                    return Action(kind = "ui.tap", x = mx, y = my) to "focus $activeRole minute box for $targetMin"
                }
            }
        }

        if (minNode != null) {
            val curM = minNode.text.trim().toIntOrNull()
            val mOk = curM != null && curM == tm
            if (!typedMinute && !mOk) {
                typedMinute = true
                stepsInSession++
                return Action(kind = "ui.type", ref = minNode.ref.ifBlank { null }, text = targetMin) to
                    "set $activeRole minute to $targetMin"
            }
        }

        if (periodHit != null && !tappedPeriod && !periodHit.second) {
            tappedPeriod = true
            stepsInSession++
            return HybridPickerHelpers.tapOf(periodHit.first) to
                "select ${if (wantPm) "PM" else "AM"} for $activeRole time"
        }

        val ok = HybridPickerHelpers.findTimeOk(nodes) ?: return null
        val doneRole = activeRole
        completedRoles += doneRole
        stepsInSession++
        activeRole = ""
        return HybridPickerHelpers.tapOf(ok) to "confirm $doneRole time $hhmm"
    }

    private fun findTimeInputs(nodes: List<ObservationNode>, sw: Int): Pair<ObservationNode?, ObservationNode?> {
        var hour: ObservationNode? = null
        var min: ObservationNode? = null
        val editables = ArrayList<ObservationNode>(4)
        val compact = ArrayList<ObservationNode>(4)
        for (n in nodes) {
            if (!n.type.contains("EditText", ignoreCase = true)) continue
            editables += n
            val blob = "${n.id} ${n.description} ${n.text}".lowercase(Locale.US)
            val txt = n.text.trim()
            val b = n.bounds
            val w = if (b != null && b.size >= 4) b[2] - b[0] else 0
            if ((txt.isEmpty() || txt.all { it.isDigit() }) && (b == null || w <= (sw * 0.45).roundToInt())) {
                compact += n
            }
            if (hour == null && (blob.contains("hour") || blob.contains("material_hour"))) hour = n
            else if (min == null && (blob.contains("minute") || blob.contains("material_minute"))) min = n
        }
        if (hour != null && min != null) return hour to min
        if (compact.size == 2) {
            val ordered = compact.sortedBy { it.bounds?.getOrNull(0) ?: 0 }
            return ordered[0] to ordered[1]
        }
        if (compact.size == 1 && hour == null && min == null) {
            val n = compact[0]
            val mid = HybridPickerHelpers.center(n.bounds, 0) ?: 0
            return if (mid < sw / 2) n to null else null to n
        }
        if (editables.size == 2) {
            val ordered = editables.sortedBy { it.bounds?.getOrNull(0) ?: 0 }
            return ordered[0] to ordered[1]
        }
        return hour to min
    }
}
