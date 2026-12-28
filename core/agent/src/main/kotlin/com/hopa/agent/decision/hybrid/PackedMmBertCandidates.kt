package com.hopa.agent.decision.hybrid

import com.hopa.contracts.wire.Action
import com.hopa.contracts.wire.Observation
import com.hopa.contracts.wire.ObservationNode
import java.util.Locale

/**
 * Exact Kotlin port of `hopa/integrations/androidworld/train_prep/shared_policy.py`
 * and `scorer_client.node_text` — the EXACT input format `c1_last_f32.gguf` was
 * trained on (fixes the old ONNX/AndroidControl `"click X"` mismatch).
 *
 * - Node text: `text | content_description | resource-id tail` (≤200 chars),
 *   excluding textless nodes and scroll-only containers.
 * - Fixed rows: the 7 trained actions (`action: scroll up`, ..., `action: open app`).
 *   `finish` is rule-only, never a scored row.
 * - Screen text: scored node texts joined by `" ; "`, capped at 800 chars.
 * - History text: `" | prior_actions: "` + last 6 compact sorted JSON actions joined by `" ; "`.
 */
object PackedMmBertCandidates {

    const val HIST_PREFIX = " | prior_actions: "
    const val MAX_NODE_TEXT = 200
    const val MAX_SCREEN = 800
    const val HIST_N = 6
    const val MASK_NEG = -1e30f

    /** The 7 trained fixed rows in `shared_policy.py`'s exact order. */
    val FIXED_ROWS: List<String> = listOf(
        "action: scroll up",
        "action: scroll down",
        "action: scroll left",
        "action: scroll right",
        "action: navigate back",
        "action: navigate home",
        "action: open app",
    )

    private val SAVE_BTN_RE = Regex("""(?i)^(?:save|done|submit|create|confirm)\b""")
    private val EDITABLE_TYPE_RE = Regex("""(?i)(?:edittext|textfield|autocomplete|searchview)""")
    private val DATE_ROW_RE = Regex("""(?i)\b(?:date|start_date|end_date|event_start_date|event_end_date)\b""")
    private val TIME_ROW_RE = Regex("""(?i)\b(?:time|start_time|end_time|event_start_time|event_end_time)\b""")
    private val PICKER_RID_RE = Regex(
        """(?i)(?:date_?picker|time_?picker|numberpicker|material_timepicker|material_calendar|mtrl_(?:picker|calendar)|day_picker|radial_picker)""",
    )

    enum class Kind { NODE, SCROLL_UP, SCROLL_DOWN, SCROLL_LEFT, SCROLL_RIGHT, BACK, HOME, OPEN_APP }

    data class Row(
        val text: String,
        val kind: Kind,
        val node: ObservationNode? = null,
    ) {
        val label: String get() = text
    }

    data class View(
        val rows: List<Row>,
        val screen: String,
        val nodeCount: Int,
    ) {
        val labels: List<String> get() = rows.map { it.text }
    }

    /** Exact `scorer_client.node_text` mirror (up to 200 chars). */
    fun nodeText(node: ObservationNode): String {
        val parts = ArrayList<String>(4)
        node.text.trim().takeIf { it.isNotEmpty() }?.let { parts += it }
        node.description.trim().takeIf { it.isNotEmpty() }?.let { parts += it }
        node.id.substringAfterLast('/').trim().takeIf { it.isNotEmpty() }?.let { parts += it }
        return parts.joinToString(" | ").take(MAX_NODE_TEXT)
    }

    /** Build canonical scored rows + ` ; `-joined screen text from [observation]. */
    fun build(observation: Observation, maxNodes: Int = 48): View {
        val nodeRows = ArrayList<Row>(maxNodes)
        val screenParts = ArrayList<String>(maxNodes)

        fun visit(node: ObservationNode, depth: Int) {
            if (!node.visible || depth > 32 || nodeRows.size >= maxNodes) return
            val isEditable = EDITABLE_TYPE_RE.containsMatchIn(node.type)
            val tapEligible = node.clickable || isEditable
            if (tapEligible) {
                val nt = nodeText(node)
                if (nt.isNotEmpty()) {
                    nodeRows += Row(text = nt, kind = Kind.NODE, node = node)
                    screenParts += nt
                }
            }
            for (child in node.children) {
                if (nodeRows.size >= maxNodes) return
                visit(child, depth + 1)
            }
        }

        visit(observation.tree, 0)

        val fixed = listOf(
            Row(FIXED_ROWS[0], Kind.SCROLL_UP),
            Row(FIXED_ROWS[1], Kind.SCROLL_DOWN),
            Row(FIXED_ROWS[2], Kind.SCROLL_LEFT),
            Row(FIXED_ROWS[3], Kind.SCROLL_RIGHT),
            Row(FIXED_ROWS[4], Kind.BACK),
            Row(FIXED_ROWS[5], Kind.HOME),
            Row(FIXED_ROWS[6], Kind.OPEN_APP),
        )
        return View(
            rows = nodeRows + fixed,
            screen = screenParts.joinToString(" ; ").take(MAX_SCREEN),
            nodeCount = nodeRows.size,
        )
    }

    /** Compact JSON representation matching `json.dumps(x, separators=(",", ":"), sort_keys=True)`. */
    fun formatActionJson(action: Action): String = when (action.kind) {
        "ui.tap", "ui.click" -> buildString {
            append("{\"action_type\":\"click\"")
            action.x?.let { append(",\"x\":").append(it) }
            action.y?.let { append(",\"y\":").append(it) }
            append('}')
        }
        "ui.type" -> {
            val escaped = escapeJson(action.text.orEmpty().take(60))
            "{\"action_type\":\"input_text\",\"text\":\"$escaped\"}"
        }
        "ui.scroll", "ui.swipe" -> {
            val dir = escapeJson((action.direction ?: "down").lowercase(Locale.US))
            "{\"action_type\":\"scroll\",\"direction\":\"$dir\"}"
        }
        "ui.back" -> "{\"action_type\":\"navigate_back\"}"
        "ui.home" -> "{\"action_type\":\"navigate_home\"}"
        "ui.launch" -> {
            val app = escapeJson(action.app.orEmpty())
            "{\"action_type\":\"open_app\",\"app_name\":\"$app\"}"
        }
        else -> "{\"action_type\":\"${escapeJson(action.kind)}\"}"
    }

    /** Format `" | prior_actions: "` + last 6 JSON actions joined by `" ; "` (never empty!). */
    fun formatHistory(recentJsonActions: List<String>): String =
        HIST_PREFIX + recentJsonActions.takeLast(HIST_N).joinToString(" ; ")

    /**
     * Rank-time masking mirroring `aw_agent_mai_fallback.py:1576-1611`:
     * - Mask satisfied date/time rows to `-1e30` so mmBERT stops re-opening them.
     * - When unsatisfied date/time rows exist and Save is the raw argmax, mask Save
     *   and return `true` to signal the caller should hand off to the local VLM.
     */
    fun applyRankTimeMasks(
        view: View,
        scores: FloatArray,
        goal: String,
        extractedParams: Map<String, String>,
    ): Boolean {
        val targetDate = HybridPickerHelpers.resolveTargetDateIso(extractedParams)
        val targetTimes = HybridPickerHelpers.resolveTargetTimes(extractedParams)
        if (targetDate.isEmpty() && targetTimes == null) return false

        val satisfied = mutableSetOf<Int>()
        val unsatisfied = mutableSetOf<Int>()
        val saveIndices = mutableSetOf<Int>()

        for ((idx, row) in view.rows.withIndex()) {
            if (idx >= scores.size || row.kind != Kind.NODE || row.node == null) continue
            val n = row.node
            val idLow = n.id.substringAfterLast('/').lowercase(Locale.US)
            val txt = n.text.trim()
            val label = txt.ifBlank { n.description.trim() }

            if (targetDate.isNotEmpty() && DATE_ROW_RE.containsMatchIn(idLow)) {
                if (HybridGenericGuards.dateTextMatchesIso(txt, targetDate)) satisfied += idx
                else unsatisfied += idx
            }
            if (targetTimes != null && TIME_ROW_RE.containsMatchIn(idLow)) {
                val want = if (idLow.contains("end") && targetTimes.end24.isNotEmpty()) targetTimes.end24 else targetTimes.start24
                if (HybridGenericGuards.timeTextMatchesHhmm(txt, want)) satisfied += idx
                else unsatisfied += idx
            }
            if (SAVE_BTN_RE.containsMatchIn(label) || idLow == "action_save" || idLow == "save" || idLow == "btn_save") {
                saveIndices += idx
            }
        }

        for (i in satisfied) scores[i] = MASK_NEG

        if (unsatisfied.isNotEmpty() && saveIndices.isNotEmpty()) {
            val rawArgmax = scores.indices.maxByOrNull { scores[it] } ?: -1
            for (i in saveIndices) scores[i] = MASK_NEG
            val postArgmax = scores.indices.maxByOrNull { scores[it] } ?: -1
            if (rawArgmax in saveIndices && postArgmax !in unsatisfied) {
                return true
            }
        }
        return false
    }

    /** True when the tapped node looks like an internal picker control (suppresses commit-finish). */
    fun isPickerTap(id: String): Boolean = PICKER_RID_RE.containsMatchIn(id)

    /** Map a scored [Row] to a safe [Action] (or `null` when risky / unsupported / unresolved). */
    fun toAction(row: Row, goal: String, targetAppPkg: String?, alreadyLaunched: Set<String>): Action? = when (row.kind) {
        Kind.SCROLL_UP -> Action(kind = "ui.scroll", direction = "up")
        Kind.SCROLL_DOWN -> Action(kind = "ui.scroll", direction = "down")
        Kind.SCROLL_LEFT -> Action(kind = "ui.scroll", direction = "left")
        Kind.SCROLL_RIGHT -> Action(kind = "ui.scroll", direction = "right")
        Kind.BACK -> Action(kind = "ui.back")
        Kind.HOME -> Action(kind = "ui.home")
        Kind.OPEN_APP -> {
            if (targetAppPkg != null && targetAppPkg !in alreadyLaunched) {
                Action(kind = "ui.launch", app = targetAppPkg)
            } else {
                null
            }
        }
        Kind.NODE -> {
            val n = row.node ?: return null
            if (EDITABLE_TYPE_RE.containsMatchIn(n.type)) {
                val payload = com.hopa.agent.decision.tree.TreeCandidates.typePayload(goal)
                if (HybridHelpers.isRawGoalEcho(payload, goal)) {
                    // Don't dump raw goal text — tap to focus or defer to VLM/autofill.
                    null
                } else {
                    Action(kind = "ui.type", ref = n.ref.ifBlank { null }, text = payload)
                }
            } else {
                val cx = HybridPickerHelpers.center(n.bounds, 0)
                val cy = HybridPickerHelpers.center(n.bounds, 1)
                Action(kind = "ui.tap", ref = n.ref.ifBlank { null }, x = cx, y = cy)
            }
        }
    }

    private fun escapeJson(s: String): String = buildString(s.length) {
        for (ch in s) {
            when (ch) {
                '\\' -> append("\\\\")
                '"' -> append("\\\"")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                '\t' -> append("\\t")
                else -> append(ch)
            }
        }
    }
}
