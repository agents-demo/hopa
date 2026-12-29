package com.hopa.agent.decision.calendar

import com.hopa.agent.action.CalendarEventTime
import com.hopa.agent.decision.Decision
import com.hopa.agent.decision.DecisionInput
import com.hopa.agent.decision.DecisionOutcome
import com.hopa.agent.decision.DecisionPolicy
import com.hopa.contracts.ports.InstalledApp
import com.hopa.contracts.wire.Action
import com.hopa.contracts.wire.Observation
import com.hopa.contracts.wire.ObservationNode
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * A calendar event creation goal ("set a meeting for 16:30") that can be
 * satisfied by the system insert editor: open the prefilled event form with
 * `system.addEvent`, tap Save on the next screen, and finish once the editor is
 * gone. No model call is needed for this small, well-defined system flow.
 */
class CalendarEventDecisionPolicy private constructor(
    private val title: String,
    private val startMillis: Long,
    private val calendarPackage: String,
    private val duration: String,
    private val zone: ZoneId,
) : DecisionPolicy {
    override val name: String = "calendar"

    private var stage = 0
    private var saveTaps = 0
    private var waits = 0

    override suspend fun decide(input: DecisionInput): DecisionOutcome {
        val observation = input.observation ?: return noPath()
        if (stage == 0) {
            stage = 1
            val start = Instant.ofEpochMilli(startMillis)
                .atZone(zone)
                .toLocalDateTime()
                .format(DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm"))
            return DecisionOutcome(
                Decision.Act(
                    Action(
                        kind = "system.addEvent",
                        app = calendarPackage,
                        text = "$title|$start|$duration",
                        timeoutMs = 3_000,
                    ),
                ),
                policy = name,
                why = "The event can be created through the calendar insert editor.",
            )
        }
        val inCalendar = calendarPackage.isBlank() ||
            observation.app.equals(calendarPackage, ignoreCase = true) ||
            observation.app.contains("calendar", ignoreCase = true)
        val save = if (inCalendar) saveButton(observation) else null
        // Newer Google Calendar builds can omit the Save control from the
        // accessibility tree (or report it with zero bounds), so the editor
        // is also recognised by its close/drag-handle/title header and Save
        // is tapped at the right side of that header.
        val header = if (inCalendar) editorHeaderBounds(observation.tree) else null
        if (stage == 1) {
            if (save == null && header == null) {
                if (waits >= MAX_WAITS) return noPath()
                waits += 1
                return wait()
            }
            stage = 2
            saveTaps += 1
            return if (save != null) tapSave(save) else tapSaveAt(header!!)
        }
        if (save != null || header != null) {
            if (saveTaps >= MAX_SAVE_TAPS) return noPath()
            saveTaps += 1
            return if (save != null) tapSave(save) else tapSaveAt(header!!)
        }
        val whenText = Instant.ofEpochMilli(startMillis)
            .atZone(zone)
            .toLocalDateTime()
            .format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"))
        return DecisionOutcome(
            Decision.Say("Created \"$title\" in Calendar for $whenText."),
            policy = name,
        )
    }

    private fun wait(): DecisionOutcome = DecisionOutcome(
        Decision.Act(Action(kind = "ui.wait", timeoutMs = 1_500)),
        policy = name,
        why = "Waiting for the calendar editor to open.",
    )

    private fun tapSave(node: ObservationNode): DecisionOutcome = DecisionOutcome(
        Decision.Act(Action(kind = "ui.tap", ref = node.ref, timeoutMs = 3_000)),
        policy = name,
    )

    private fun tapSaveAt(header: List<Int>): DecisionOutcome {
        val left = header[0]
        val top = header[1]
        val right = header[2]
        val bottom = header[3]
        val x = right - (right - left) * SAVE_X_FRACTION / 1000
        val y = top + (bottom - top) * SAVE_Y_FRACTION / 100
        return DecisionOutcome(
            Decision.Act(Action(kind = "ui.tap", x = x, y = y, timeoutMs = 3_000)),
            policy = name,
            why = "Tapping Save at the right side of the event editor header.",
        )
    }

    private fun editorHeaderBounds(root: ObservationNode): List<Int>? {
        var found: List<Int>? = null
        fun containsEditorControls(node: ObservationNode): Boolean {
            val tail = node.id.substringAfterLast('/').lowercase()
            if (tail == "close" || tail == "drag_handle") return true
            return node.children.any(::containsEditorControls)
        }
        fun walk(node: ObservationNode) {
            if (found != null) return
            val tail = node.id.substringAfterLast('/').lowercase()
            if (tail == "header" && node.bounds?.size == 4 && containsEditorControls(node)) {
                found = node.bounds
                return
            }
            node.children.forEach(::walk)
        }
        walk(root)
        return found
    }

    private fun saveButton(observation: Observation): ObservationNode? {
        var found: ObservationNode? = null
        fun walk(node: ObservationNode) {
            if (found != null) return
            val label = node.text.trim().ifEmpty { node.description.trim() }.lowercase()
            val clickable = node.clickable || node.type.contains("Button", ignoreCase = true)
            // Match a Save/Done control even when it has no readable label and
            // is identified only by its resource id.
            val idTail = node.id.substringAfterLast('/').lowercase()
            val byId = idTail in SAVE_IDS
            val onScreen = node.bounds?.let { bounds ->
                bounds.size == 4 && bounds[2] > bounds[0] && bounds[3] > bounds[1]
            } == true
            if (node.enabled && node.ref.isNotBlank() &&
                ((byId && (node.visible || onScreen)) || (node.visible && clickable && label in SAVE_LABELS))
            ) {
                found = node
                return
            }
            node.children.forEach(::walk)
        }
        walk(observation.tree)
        return found
    }

    private fun noPath(): DecisionOutcome = DecisionOutcome(Decision.NoPath, policy = name)

    companion object {
        private val CREATE = Regex("""(?i)\b(add|create|set|schedule|make|book|new)\b""")
        private val EVENT_WORD = Regex(
            """(?i)\b(event|meeting|appointment|lunch|dinner|breakfast|party|call|birthday)\b""",
        )
        private val DENY = Regex("""(?i)\b(delete|remove|cancel|discard|clear)\b""")
        private val QUOTED = Regex("""["'`]([^"'`]{2,80})["'`]""")
        private val TITLE = Regex(
            """(?i)\b(?:add|create|set|schedule|make|book)\s+(?:a\s+|an\s+|the\s+|my\s+)?""" +
                """(?<title>.*?)(?=\s+(?:at|for|on)\s+|\s+(?:today|tomorrow)\b|[.,;!?]|$)""",
        )
        private val DURATION = Regex(
            """(?i)\b(\d+)\s*(minutes?|mins?|m|hours?|hrs?|h)\b""",
        )
        private val SAVE_LABELS = setOf("save", "done")
        private val SAVE_IDS = setOf("save", "save_button", "save_btn", "done", "done_button")
        private const val SAVE_X_FRACTION = 155
        private const val SAVE_Y_FRACTION = 55
        private const val MAX_SAVE_TAPS = 2
        private const val MAX_WAITS = 2

        fun create(
            goal: String,
            installedApps: List<InstalledApp>,
            now: LocalDateTime = LocalDateTime.now(),
            zone: ZoneId = ZoneId.systemDefault(),
        ): CalendarEventDecisionPolicy? {
            val lower = goal.lowercase()
            if (!lower.contains("calendar")) return null
            if (DENY.containsMatchIn(lower)) return null
            if (!CREATE.containsMatchIn(lower) || !EVENT_WORD.containsMatchIn(lower)) return null
            val startMillis = CalendarEventTime.parse(goal, now, zone) ?: return null
            val title = titleOf(goal) ?: return null
            val duration = durationOf(goal)
            val packageName = calendarPackage(goal, installedApps)
            return CalendarEventDecisionPolicy(
                title = title,
                startMillis = startMillis,
                calendarPackage = packageName,
                duration = duration,
                zone = zone,
            )
        }

        private fun titleOf(goal: String): String? {
            QUOTED.find(goal)?.groupValues?.get(1)?.trim()?.takeIf { it.isNotBlank() }
                ?.let { return it }
            val raw = TITLE.find(goal)?.groups?.get("title")?.value?.trim().orEmpty()
            val cleaned = raw
                .replace(Regex("""(?i)^(?:event|meeting|appointment)\s+"""), "")
                .trim()
            if (cleaned.isNotBlank()) {
                val lower = cleaned.lowercase()
                val value = if (EVENT_WORD.containsMatchIn(lower) || raw.isNotBlank()) {
                    cleaned.take(80)
                } else {
                    raw.take(80)
                }
                if (value.isNotBlank()) return value.replaceFirstChar { it.uppercase() }
            }
            val word = EVENT_WORD.find(goal)?.groupValues?.get(1) ?: return null
            return word.replaceFirstChar { it.uppercase() }
        }

        private fun durationOf(goal: String): String {
            val match = DURATION.find(goal) ?: return "60m"
            val amount = match.groupValues[1]
            val unit = match.groupValues[2].lowercase()
            return if (unit.startsWith("h")) "${amount}h" else "${amount}m"
        }

        private fun calendarPackage(goal: String, installed: List<InstalledApp>): String {
            val calendars = installed.filter {
                it.packageName.contains("calendar", ignoreCase = true) ||
                    it.label.contains("calendar", ignoreCase = true)
            }
            if (goal.contains("google", ignoreCase = true)) {
                calendars.firstOrNull { it.packageName == GOOGLE_CALENDAR }?.let { return it.packageName }
            }
            if (goal.contains("samsung", ignoreCase = true)) {
                calendars.firstOrNull { it.packageName == SAMSUNG_CALENDAR }?.let { return it.packageName }
            }
            // Samsung's native calendar is the default on Galaxy phones and
            // exposes its Save control normally to accessibility; prefer it
            // there, keeping Google Calendar as the fallback on other devices.
            return calendars.firstOrNull { it.packageName == SAMSUNG_CALENDAR }?.packageName
                ?: calendars.firstOrNull { it.packageName == GOOGLE_CALENDAR }?.packageName
                ?: calendars.firstOrNull()?.packageName
                ?: ""
        }

        private const val GOOGLE_CALENDAR = "com.google.android.calendar"
        private const val SAMSUNG_CALENDAR = "com.samsung.android.calendar"
    }
}
