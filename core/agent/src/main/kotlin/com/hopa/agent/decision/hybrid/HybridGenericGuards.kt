package com.hopa.agent.decision.hybrid

import com.hopa.agent.decision.DecisionInput
import com.hopa.contracts.wire.Observation
import com.hopa.contracts.wire.ObservationNode
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Pure, app-agnostic Kotlin port of `hopa/integrations/androidworld/generic_guards.py`
 * covering Tier C form/date/time/editor checks and picker dialog detection:
 * - [resolveRelativeDateIso] (`today`, `tomorrow`, `in N days`, `in N weeks`, `this/next <weekday>`)
 * - [dateTextMatchesIso] (`YYYY-MM-DD`, `MM/DD[/YYYY]`, `October 15`, `15 Oct`)
 * - [timeTextMatchesHhmm] (24h `14:30` and 12h `2:30 PM` / `12:00 AM`)
 * - [isPickerDialogOpen] (Material/Android `DatePicker` / `TimePicker` dialogs)
 * - [hasDirtyEditorWithSave] (active text editor with an unsaved Save/Done/Confirm action)
 * - [hasUnsatisfiedFormState] (default `hasUnsatisfiedFields` hook in [HybridVlmDecisionPolicy])
 */
object HybridGenericGuards {

    private val ISO_YMD_RE = Regex("""^(\d{4})-(\d{2})-(\d{2})$""")
    private val HHMM_24_RE = Regex("""^(\d{2}):(\d{2})$""")
    private val DATE_RID_RE = Regex("""(?i)(?:^|[_:/])(?:event_)?(?:start_)?date$""")
    private val START_TIME_RID_RE = Regex("""(?i)(?:^|[_:/])(?:event_)?start_time$""")
    // Modal picker dialogs only (exclude persistent `calendar_view` month/week screens).
    private val PICKER_RE = Regex(
        """(?i)(?:date_?picker|time_?picker|radial_picker|material_timepicker|material_calendar|numberpicker)""",
    )
    private val SAVE_CONTROL_RE = Regex(
        """(?i)(?:\bsave\b|\bdone\b|\bconfirm\b|action_save|menu_save|save_button|save_note|btn_save)""",
    )
    private val NON_SAVE_NOISE_RE = Regex(
        """(?i)(?:cancel|discard|undo|redo|preview|eye|back|navigate|close|delete|trash)""",
    )
    private val IN_DAYS_RE = Regex("""(?i)\bin\s+(\d{1,3})\s+days?\b""")
    private val IN_WEEKS_RE = Regex("""(?i)\bin\s+(\d{1,2})\s+weeks?\b""")
    private val REL_WEEKDAY_RE = Regex(
        """(?i)\b(this|next)\s+(monday|tuesday|wednesday|thursday|friday|saturday|sunday)\b""",
    )
    private val GOAL_TIME_RE = Regex(
        """(?i)\bat\s+(\d{1,2})(?::(\d{2}))?\s*(am|pm)?\b""",
    )
    private val GOAL_24H_H_RE = Regex("""(?i)\bat\s+(\d{1,2})h(\d{2})?\b""")
    private val ISO_IN_GOAL_RE = Regex("""\b(\d{4}-\d{2}-\d{2})\b""")

    private val MONTH_NAMES: List<List<String>> = listOf(
        listOf("jan", "january"),
        listOf("feb", "february"),
        listOf("mar", "march"),
        listOf("apr", "april"),
        listOf("may", "may"),
        listOf("jun", "june"),
        listOf("jul", "july"),
        listOf("aug", "august"),
        listOf("sep", "sept", "september"),
        listOf("oct", "october"),
        listOf("nov", "november"),
        listOf("dec", "december"),
    )

    private val WEEKDAY_MAP: Map<String, DayOfWeek> = mapOf(
        "monday" to DayOfWeek.MONDAY,
        "tuesday" to DayOfWeek.TUESDAY,
        "wednesday" to DayOfWeek.WEDNESDAY,
        "thursday" to DayOfWeek.THURSDAY,
        "friday" to DayOfWeek.FRIDAY,
        "saturday" to DayOfWeek.SATURDAY,
        "sunday" to DayOfWeek.SUNDAY,
    )

    /**
     * Resolve an explicit or relative date mentioned in [goal] relative to [today].
     * Returns an ISO `YYYY-MM-DD` string, or `null` when no clear date appears.
     */
    fun resolveRelativeDateIso(goal: String, today: LocalDate = LocalDate.now()): String? {
        val g = goal.trim()
        if (g.isEmpty()) return null
        ISO_IN_GOAL_RE.find(g)?.let { m ->
            return runCatching { LocalDate.parse(m.groupValues[1], DateTimeFormatter.ISO_LOCAL_DATE) }
                .getOrNull()
                ?.format(DateTimeFormatter.ISO_LOCAL_DATE)
        }
        val low = g.lowercase(Locale.US)
        if (Regex("""\btomorrow\b""").containsMatchIn(low)) {
            return today.plusDays(1).format(DateTimeFormatter.ISO_LOCAL_DATE)
        }
        if (Regex("""\btoday\b""").containsMatchIn(low)) {
            return today.format(DateTimeFormatter.ISO_LOCAL_DATE)
        }
        IN_DAYS_RE.find(low)?.let { m ->
            val n = m.groupValues[1].toLongOrNull() ?: return null
            return today.plusDays(n).format(DateTimeFormatter.ISO_LOCAL_DATE)
        }
        IN_WEEKS_RE.find(low)?.let { m ->
            val n = m.groupValues[1].toLongOrNull() ?: return null
            return today.plusWeeks(n).format(DateTimeFormatter.ISO_LOCAL_DATE)
        }
        REL_WEEKDAY_RE.find(low)?.let { m ->
            val mod = m.groupValues[1]
            val target = WEEKDAY_MAP[m.groupValues[2]] ?: return null
            var delta = (target.value - today.dayOfWeek.value + 7) % 7
            if (mod == "next") delta += 7
            return today.plusDays(delta.toLong()).format(DateTimeFormatter.ISO_LOCAL_DATE)
        }
        return null
    }

    /** Extract a target `HH:MM` 24-hour time from phrases like `at 3:30 pm`, `at 14:00`, or `at 17h`. */
    fun extractGoalTimeHhmm(goal: String): String? {
        GOAL_24H_H_RE.find(goal)?.let { m ->
            val hh = m.groupValues[1].toIntOrNull() ?: return null
            val mm = m.groupValues[2].toIntOrNull() ?: 0
            if (hh in 0..23 && mm in 0..59) {
                return String.format(Locale.US, "%02d:%02d", hh, mm)
            }
        }
        GOAL_TIME_RE.find(goal)?.let { m ->
            val rawH = m.groupValues[1].toIntOrNull() ?: return null
            val rawM = m.groupValues[2].toIntOrNull() ?: 0
            val ampm = m.groupValues[3].lowercase(Locale.US)
            val hasColon = m.groupValues[2].isNotEmpty()
            if (!hasColon && ampm.isEmpty()) return null
            if (rawM !in 0..59) return null
            val hh = when (ampm) {
                "pm" -> if (rawH in 1..11) rawH + 12 else if (rawH == 12) 12 else return null
                "am" -> if (rawH == 12) 0 else if (rawH in 1..11) rawH else return null
                else -> if (rawH in 0..23) rawH else return null
            }
            return String.format(Locale.US, "%02d:%02d", hh, rawM)
        }
        return null
    }

    /** True when a visible date-row label matches `YYYY-MM-DD` (ISO, slash, or month-name form). */
    fun dateTextMatchesIso(text: String, isoDate: String): Boolean {
        val m = ISO_YMD_RE.matchEntire(isoDate.trim()) ?: return false
        if (text.isBlank()) return false
        val yyyy = m.groupValues[1].toInt()
        val mm = m.groupValues[2].toInt()
        val dd = m.groupValues[3].toInt()
        if (mm !in 1..12 || dd !in 1..31) return false
        val s = text.trim().lowercase(Locale.US)
        if (String.format(Locale.US, "%04d-%02d-%02d", yyyy, mm, dd) in s) return true
        val slash = Regex("""(?<!\d)0?$mm/0?$dd(?:/$yyyy)?(?!\d)""")
        if (slash.containsMatchIn(s)) return true
        val monPat = MONTH_NAMES[mm - 1].joinToString("|") { Regex.escape(it) }
        return Regex("""\b(?:$monPat)\.?\s+0?$dd(?!\d)""").containsMatchIn(s) ||
            Regex("""(?<!\d)0?$dd\s+(?:$monPat)\.?\b""").containsMatchIn(s)
    }

    /** True when a visible time-row label matches target `HH:MM` (24h or 12h form). */
    fun timeTextMatchesHhmm(text: String, hhmm24: String): Boolean {
        val m = HHMM_24_RE.matchEntire(hhmm24.trim()) ?: return false
        if (text.isBlank()) return false
        val hh = m.groupValues[1].toInt()
        val mm = m.groupValues[2].toInt()
        if (hh !in 0..23 || mm !in 0..59) return false
        val s = text.trim().lowercase(Locale.US)
        val t24 = String.format(Locale.US, "%02d:%02d", hh, mm)
        if (Regex("""(?<!\d)${Regex.escape(t24)}(?!\d)""").containsMatchIn(s)) return true
        val h12 = if (hh % 12 == 0) 12 else hh % 12
        val ap = if (hh >= 12) "pm" else "am"
        return Regex("""(?<!\d)$h12:${String.format(Locale.US, "%02d", mm)}\s*$ap\b""").containsMatchIn(s)
    }

    /** True when a visible Material/Android DatePicker or TimePicker modal is currently open. */
    fun isPickerDialogOpen(obs: Observation?): Boolean {
        if (obs == null) return false
        return visibleNodes(obs.tree).any { n ->
            val blob = "${n.type} ${n.id}"
            PICKER_RE.containsMatchIn(blob)
        }
    }

    /**
     * Find a visible Save/Done/Confirm action node while excluding noisy Cancel/Discard/Delete controls.
     */
    fun findSaveControl(obs: Observation?): ObservationNode? {
        if (obs == null) return null
        return visibleNodes(obs.tree).firstOrNull { n ->
            if (!n.clickable && !n.enabled) return@firstOrNull false
            val idTail = n.id.substringAfterLast('/')
            val blob = "$idTail ${n.text} ${n.description}".trim()
            if (blob.isEmpty() || NON_SAVE_NOISE_RE.containsMatchIn(blob)) return@firstOrNull false
            SAVE_CONTROL_RE.containsMatchIn(blob)
        }
    }

    /**
     * True when the screen shows an active editable field alongside an explicit Save/Done/Confirm control
     * — a strong signal that claiming `done` without tapping Save would lose the user's input.
     */
    fun hasDirtyEditorWithSave(obs: Observation?): Boolean {
        if (obs == null) return false
        val nodes = visibleNodes(obs.tree)
        val hasEditableWithText = nodes.any { n ->
            val isEdit = n.type.contains("EditText", ignoreCase = true) ||
                n.type.contains("AutoComplete", ignoreCase = true)
            isEdit && n.text.isNotBlank()
        }
        return hasEditableWithText && findSaveControl(obs) != null
    }

    /**
     * Tier C default check for [HybridVlmDecisionPolicy.hasUnsatisfiedFields]:
     * returns `true` when:
     * 1. A DatePicker / TimePicker modal is still open on screen, OR
     * 2. An editor holds typed text alongside an unpressed Save/Done/Confirm control, OR
     * 3. A visible `start_date`/`date` or `start_time` row disagrees with the date/time named in the goal.
     */
    fun hasUnsatisfiedFormState(
        input: DecisionInput,
        today: LocalDate = LocalDate.now(),
    ): Boolean {
        val obs = input.observation ?: return false
        if (isPickerDialogOpen(obs)) return true
        if (hasDirtyEditorWithSave(obs)) return true
        val goal = input.context.goal
        val targetDate = resolveRelativeDateIso(goal, today)
        val targetTime = extractGoalTimeHhmm(goal)
        if (targetDate == null && targetTime == null) return false

        for (n in visibleNodes(obs.tree)) {
            val ridTail = n.id.substringAfterLast('/').substringAfterLast(":id/")
            val txt = n.text.ifBlank { n.description }
            if (txt.isBlank()) continue
            if (targetDate != null && DATE_RID_RE.containsMatchIn(ridTail) && !dateTextMatchesIso(txt, targetDate)) {
                return true
            }
            if (targetTime != null && START_TIME_RID_RE.containsMatchIn(ridTail) && !timeTextMatchesHhmm(txt, targetTime)) {
                return true
            }
        }
        return false
    }

    private fun visibleNodes(root: ObservationNode): List<ObservationNode> {
        val out = ArrayList<ObservationNode>(64)
        fun walk(node: ObservationNode, depth: Int) {
            if (depth > 32 || out.size >= 256) return
            if (!node.visible) return
            out += node
            for (c in node.children) walk(c, depth + 1)
        }
        walk(root, 0)
        return out
    }
}
