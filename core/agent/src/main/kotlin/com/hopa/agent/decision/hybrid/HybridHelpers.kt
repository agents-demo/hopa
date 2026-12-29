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

    data class AutoFillPick(
        val slot: String,
        val value: String,
        val action: Action,
        val fieldLabel: String,
    )

    private val EDITABLE_TYPE_RE = Regex("""(?i)(?:edittext|textfield|autocomplete|searchview)""")
    private val SEARCH_FIELD_RE = Regex("""(?i)(?:search|query|filter)""")
    private val PASSWORD_FIELD_RE = Regex("""(?i)(?:password|passwd|pin_input|otp|cvv)""")
    private val NON_TEXT_FORM_SLOTS: Set<String> = setOf("date", "start_date", "end_date", "start_time", "end_time", "time", "duration")

    /**
     * Deterministic form-filling fast path: match a visible editable field against
     * unused extracted goal slots using [HybridParamExtractor.matchFieldSlot].
     * Skips already-filled fields, password/OTP inputs, search bars, and date/time slots
     * (which are handled by [DatePickerSession] / [TimePickerSession]).
     */
    fun nextAutoFillAction(
        obs: Observation?,
        extracted: Map<String, String>,
        usedSlots: Set<String>,
        filledRefs: Set<String>,
        goal: String = "",
    ): AutoFillPick? {
        if (obs == null || extracted.isEmpty()) return null
        val remaining = extracted.filterKeys { it !in usedSlots && it !in NON_TEXT_FORM_SLOTS }
        if (remaining.isEmpty()) return null
        val nodes = HybridPickerHelpers.visibleNonIme(obs.tree)
        for (n in nodes) {
            if (!EDITABLE_TYPE_RE.containsMatchIn(n.type)) continue
            val ref = n.ref.takeIf { it.isNotBlank() } ?: continue
            if (ref in filledRefs) continue
            val idTail = n.id.substringAfterLast(":id/")
            val meta = "$idTail ${n.description} ${n.text}"
            if (PASSWORD_FIELD_RE.containsMatchIn(meta)) continue
            if (goal.isNotEmpty() && HybridFormGuard.isUnrelatedSearchField(goal, n)) continue
            if (goal.isEmpty() && SEARCH_FIELD_RE.containsMatchIn("$idTail ${n.description}")) continue
            if (HybridFormGuard.isPickerInput(n) || HybridFormGuard.isDropdownField(n)) continue
            val label = n.text.ifBlank { n.description }.ifBlank { idTail }
            val match = HybridParamExtractor.matchFieldSlot(label, idTail, remaining) ?: continue
            val (slot, value) = match
            if (value.isBlank()) continue
            val curText = n.text.trim()
            if (curText.equals(value.trim(), ignoreCase = true)) continue
            // If node text already holds a different previously-typed slot value, don't overwrite it.
            if (curText.isNotEmpty() && extracted.values.any { it.equals(curText, ignoreCase = true) }) continue
            return AutoFillPick(
                slot = slot,
                value = value,
                action = Action(kind = "ui.type", ref = ref, text = value),
                fieldLabel = label.take(32),
            )
        }
        return null
    }

    /**
     * Find a visible editable node containing `(px, py)` (or nearest bounding-box edge
     * within `maxDistPx`). Used to resolve VLM coordinate-targeted `type` calls into
     * concrete `ui.type(ref=...)`.
     */
    fun findEditableAt(obs: Observation?, px: Int, py: Int, maxDistPx: Int = 120): ObservationNode? {
        if (obs == null) return null
        val editables = HybridPickerHelpers.visibleNonIme(obs.tree)
            .filter { EDITABLE_TYPE_RE.containsMatchIn(it.type) && it.ref.isNotBlank() && it.bounds != null && it.bounds!!.size >= 4 }
        // Exact bounding-box hit first (prefer smallest box if nested).
        editables.filter { n ->
            val b = n.bounds!!
            px in b[0]..b[2] && py in b[1]..b[3]
        }.minByOrNull { n ->
            val b = n.bounds!!
            (b[2] - b[0]).toLong() * (b[3] - b[1]).toLong()
        }?.let { return it }
        // Nearest bounding-box edge distance within tolerance (handles wide single-line EditTexts).
        var best: ObservationNode? = null
        var bestDistSq = maxDistPx.toLong() * maxDistPx.toLong()
        for (n in editables) {
            val b = n.bounds!!
            val dx = when {
                px < b[0] -> (b[0] - px).toLong()
                px > b[2] -> (px - b[2]).toLong()
                else -> 0L
            }
            val dy = when {
                py < b[1] -> (b[1] - py).toLong()
                py > b[3] -> (py - b[3]).toLong()
                else -> 0L
            }
            val dSq = dx * dx + dy * dy
            if (dSq <= bestDistSq) {
                bestDistSq = dSq
                best = n
            }
        }
        return best
    }

    /** Return the sole focused visible editable node on screen, if unambiguous. */
    fun singleFocusedEditable(obs: Observation?): ObservationNode? {
        if (obs == null) return null
        val focused = HybridPickerHelpers.visibleNonIme(obs.tree)
            .filter { it.focused && EDITABLE_TYPE_RE.containsMatchIn(it.type) && it.ref.isNotBlank() }
        return focused.singleOrNull()
    }

    /**
     * Snap result from [snapTapToNode], mirroring `mai_ui_fallback.py:snap_point_to_element`.
     */
    data class SnappedTap(
        val x: Int,
        val y: Int,
        val ref: String?,
        val label: String,
    )

    /**
     * Snap a raw pixel tap to the smallest visible interactable element containing
     * or within [maxDistPx] of `(px, py)`. Preserves exact `(px, py)` for `SeekBar`
     * widgets so slider positions are never pulled back to center.
     */
    fun snapTapToNode(
        obs: Observation?,
        px: Int,
        py: Int,
        maxDistPx: Int = 24,
    ): SnappedTap {
        if (obs == null) return SnappedTap(px, py, null, "")
        val w = obs.screenSize.width.takeIf { it > 0 } ?: 1080
        val h = obs.screenSize.height.takeIf { it > 0 } ?: 2400
        val screenArea = w.toLong() * h.toLong()
        val nodes = HybridPickerHelpers.visibleNonIme(obs.tree)
        val interactable = nodes.filter { n ->
            val b = n.bounds
            b != null && b.size >= 4 && b[2] > b[0] && b[3] > b[1] &&
                (n.clickable || n.focused || n.checked || EDITABLE_TYPE_RE.containsMatchIn(n.type) ||
                    n.type.contains("SeekBar", ignoreCase = true))
        }
        val containing = interactable.mapNotNull { n ->
            val b = n.bounds!!
            if (px in b[0]..b[2] && py in b[1]..b[3]) {
                val area = (b[2] - b[0]).toLong() * (b[3] - b[1]).toLong()
                // Ignore full-screen container frames when smaller controls exist.
                if (screenArea > 0 && area > (screenArea * 9L) / 10L) null else area to n
            } else {
                null
            }
        }.sortedBy { it.first }

        val match = containing.firstOrNull()?.second ?: run {
            var best: ObservationNode? = null
            var bestDistSq = maxDistPx.toLong() * maxDistPx.toLong()
            for (n in interactable) {
                val b = n.bounds!!
                val dx = when {
                    px < b[0] -> (b[0] - px).toLong()
                    px > b[2] -> (px - b[2]).toLong()
                    else -> 0L
                }
                val dy = when {
                    py < b[1] -> (b[1] - py).toLong()
                    py > b[3] -> (py - b[3]).toLong()
                    else -> 0L
                }
                val dSq = dx * dx + dy * dy
                if (dSq <= bestDistSq) {
                    bestDistSq = dSq
                    best = n
                }
            }
            best
        } ?: return SnappedTap(px, py, null, "")

        val b = match.bounds!!
        val isSlider = match.type.contains("SeekBar", ignoreCase = true)
        val sx = if (isSlider) px else (b[0] + b[2]) / 2
        val sy = if (isSlider) py else (b[1] + b[3]) / 2
        val label = match.text.ifBlank { match.description }.ifBlank { match.id.substringAfterLast('/') }
        return SnappedTap(
            x = sx,
            y = sy,
            ref = if (isSlider) null else match.ref.takeIf { it.isNotBlank() },
            label = label.take(64),
        )
    }

    /**
     * Compact list of up to [maxItems] visible interactive elements with normalized
     * `[0..1000]` center coordinates to ground single-screenshot VLM actions.
     */
    fun compactElementHints(obs: Observation?, maxItems: Int = 12): List<String> {
        if (obs == null || maxItems <= 0) return emptyList()
        val w = obs.screenSize.width.takeIf { it > 0 } ?: 1080
        val h = obs.screenSize.height.takeIf { it > 0 } ?: 2400
        val out = ArrayList<String>(maxItems)
        for (n in HybridPickerHelpers.visibleNonIme(obs.tree)) {
            if (out.size >= maxItems) break
            val isActionable = n.clickable || EDITABLE_TYPE_RE.containsMatchIn(n.type) || n.checked ||
                n.type.contains("SeekBar", ignoreCase = true)
            if (!isActionable) continue
            val b = n.bounds
            if (b == null || b.size < 4 || b[2] <= b[0] || b[3] <= b[1]) continue
            val label = n.text.ifBlank { n.description }.ifBlank { n.id.substringAfterLast('/') }
                .trim().replace(Regex("\\s+"), " ").take(40)
            if (label.isEmpty()) continue
            val nx = (((b[0] + b[2]) / 2.0) / w * 1000.0).toInt().coerceIn(0, 1000)
            val ny = (((b[1] + b[3]) / 2.0) / h * 1000.0).toInt().coerceIn(0, 1000)
            val kind = n.type.substringAfterLast('.')
            out += "$label ($kind) @ [$nx,$ny]"
        }
        return out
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
