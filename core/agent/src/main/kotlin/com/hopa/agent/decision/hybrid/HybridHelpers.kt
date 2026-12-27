package com.hopa.agent.decision.hybrid

import com.hopa.contracts.wire.Action
import com.hopa.contracts.wire.Observation
import com.hopa.contracts.wire.ObservationNode
import java.util.Locale

/**
 * Runtime helpers ported from `hopa/integrations/androidworld/` for Tier 2 Hybrid:
 * 1. Launcher detection + target-app package resolution (`open_app` fast path before mmBERT).
 * 2. Material `TimePicker` radial-to-keyboard text-input switching helper (`picker_rule.py`).
 * 3. Raw-goal prompt-echo guard preventing `TYPE` actions from pasting the whole instruction.
 */
object HybridHelpers {

    private val PICKER_TOGGLE_RE = Regex(
        """(?i)(?:material_timepicker_mode_button|toggle_mode|switch to text input|text input mode)""",
    )
    private val PICKER_CLOCK_MODE_DESC_RE = Regex(
        """(?i)(?:switch to clock|clock mode)""",
    )
    private val TIME_PICKER_TEXT_INPUT_RE = Regex(
        """(?i)(?:material_hour_text_input|material_minute_text_input|material_timepicker_text_input)""",
    )
    private val TIME_PICKER_RE = Regex(
        """(?i)(?:material_timepicker|material_clock|radial_picker|time_?picker)""",
    )
    private val DATE_PICKER_RE = Regex(
        """(?i)(?:date_?picker|material_calendar)""",
    )

    /** Ordered from most-specific multi-word app names to generic single-word hints. */
    private val APP_PATTERNS: List<Pair<Regex, String>> = listOf(
        Regex("""(?i)\bsimple\s+calendar(?:\s+pro)?\b""") to "com.simplemobiletools.calendar.pro",
        Regex("""(?i)\bsimple\s+gallery(?:\s+pro)?\b""") to "com.simplemobiletools.gallery.pro",
        Regex("""(?i)\bsimple\s+draw(?:\s+pro)?\b""") to "com.simplemobiletools.draw.pro",
        Regex("""(?i)\bsimple\s+sms(?:\s+messenger)?\b""") to "com.simplemobiletools.smsmessenger",
        Regex("""(?i)\bpro\s+expense\b""") to "com.arduia.expense",
        Regex("""(?i)\baudio\s+recorder\b""") to "com.dimowner.audiorecorder",
        Regex("""(?i)\bretro\s+music\b""") to "code.name.monkey.retromusic",
        Regex("""(?i)\bopen\s*tracks\b""") to "de.dennisguse.opentracks",
        Regex("""(?i)\bmarkor\b""") to "net.gsantner.markor",
        Regex("""(?i)\bjoplin\b""") to "net.cozic.joplin",
        Regex("""(?i)\bbroccoli\b|\brecipe\b""") to "com.flauschcode.broccoli",
        Regex("""(?i)\bvlc\b""") to "org.videolan.vlc",
        Regex("""(?i)\bosmand\b""") to "net.osmand",
        Regex("""(?i)\btasks\s+app\b|\bin\s+tasks\b""") to "org.tasks",
        Regex("""(?i)\bcontacts?\b""") to "com.google.android.contacts",
        Regex("""(?i)\bcamera\b|\btake\s+(?:one\s+)?(?:photo|video)\b""") to "com.android.camera2",
        Regex("""(?i)\bchrome\b""") to "com.android.chrome",
        Regex("""(?i)\bstopwatch\b|\btimer\b|\balarm\b|\bclock\b""") to "com.google.android.deskclock",
        Regex("""(?i)\bsettings\b|\bwi-?fi\b|\bbluetooth\b|\bbrightness\b|\bairplane\s+mode\b""") to "com.android.settings",
        Regex("""(?i)\bfile\s+manager\b|\bfiles\s+app\b|\bdownloads?\s+folder\b""") to "com.google.android.documentsui",
    )

    /**
     * True when [packageName] is an Android home-screen launcher (or empty when
     * `foreground()` returns blank, allowing launch recovery on broken observations).
     */
    fun isLauncherApp(packageName: String): Boolean {
        val low = packageName.lowercase(Locale.US)
        return low.isEmpty() ||
            low.contains("nexuslauncher") ||
            low.contains("pixel.launcher") ||
            low.contains("trebuchet") ||
            low.endsWith(".launcher") ||
            low.contains(".launcher3")
    }

    /** Return the target Android package implied by [goal], or null when ambiguous/unknown. */
    fun resolveTargetAppPackage(goal: String): String? {
        for ((pat, pkg) in APP_PATTERNS) {
            if (pat.containsMatchIn(goal)) return pkg
        }
        return null
    }

    /**
     * When a Material TimePicker radial clock dialog is open and exposes a text-input
     * mode toggle (`material_timepicker_mode_button`), return a tap action to switch
     * into keyboard hour/minute entry mode (small VLMs struggle with radial clocks).
     */
    fun timePickerModeToggleAction(obs: Observation?): Action? {
        if (obs == null) return null
        val nodes = visibleNodes(obs.tree)
        val hasTime = nodes.any { TIME_PICKER_RE.containsMatchIn("${it.type} ${it.id}") }
        val hasDate = nodes.any { DATE_PICKER_RE.containsMatchIn("${it.type} ${it.id}") }
        if (!hasTime || hasDate) return null
        // Already in keyboard/text-input mode — never toggle back to radial clock!
        val alreadyTextMode = nodes.any { TIME_PICKER_TEXT_INPUT_RE.containsMatchIn(it.id) } ||
            hasEditTextInsideTimePicker(obs.tree)
        if (alreadyTextMode) return null
        val toggle = nodes.firstOrNull { n ->
            val blob = "${n.id} ${n.description} ${n.text}"
            n.clickable && PICKER_TOGGLE_RE.containsMatchIn(blob) &&
                !PICKER_CLOCK_MODE_DESC_RE.containsMatchIn(blob) &&
                !n.id.lowercase(Locale.US).contains("keyboard")
        } ?: return null
        return Action(
            kind = "ui.tap",
            ref = toggle.ref.ifBlank { null },
            x = center(toggle.bounds, 0),
            y = center(toggle.bounds, 1),
        )
    }

    /**
     * True when [candidateText] looks like a raw copy/prefix of [goal] rather than an
     * extracted field value (prevents pasting instructions into `Phone:` / `EditText`).
     */
    fun isRawGoalEcho(candidateText: String?, goal: String): Boolean {
        val c = candidateText?.trim().orEmpty()
        if (c.isEmpty()) return true
        val g = goal.trim()
        if (c.length >= 24 && g.startsWith(c, ignoreCase = true)) return true
        return false
    }

    private fun hasEditTextInsideTimePicker(root: ObservationNode): Boolean {
        fun walk(node: ObservationNode, inPicker: Boolean, depth: Int): Boolean {
            if (depth > 32 || !node.visible) return false
            val nowInPicker = inPicker || TIME_PICKER_RE.containsMatchIn("${node.type} ${node.id}")
            if (nowInPicker && node.type.contains("EditText", ignoreCase = true)) return true
            return node.children.any { walk(it, nowInPicker, depth + 1) }
        }
        return walk(root, inPicker = false, depth = 0)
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

    private fun center(bounds: List<Int>?, axis: Int): Int? {
        if (bounds == null || bounds.size < 4) return null
        val v = if (axis == 0) (bounds[0] + bounds[2]) / 2 else (bounds[1] + bounds[3]) / 2
        return v.takeIf { it > 0 }
    }
}
