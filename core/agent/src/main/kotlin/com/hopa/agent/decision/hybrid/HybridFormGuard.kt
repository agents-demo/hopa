package com.hopa.agent.decision.hybrid

import com.hopa.contracts.wire.ObservationNode
import java.util.Locale

/**
 * Form-fill & commit guards ported from `hopa/integrations/androidworld/form_guard.py`.
 *
 * - Filters unrelated search bars, internal picker inputs, and dropdown/spinner fields
 *   out of deterministic form auto-fill.
 * - Detects explicitly prohibited commit verbs (e.g. `"Do NOT hit save"`).
 * - Blocks duplicate VLM `ui.type` calls that repeat an already auto-filled value.
 */
object HybridFormGuard {
    private val SEARCH_FIELD_TOKENS = setOf("search", "find", "filter", "query", "lookup")
    private val SEARCH_GOAL_RE = Regex("""(?i)\b(?:search|find|filter|look\s+up)\b""")
    private val QUOTED_SPAN_RE = Regex("""["“'‘][^"”’\n]{1,200}?["”’'](?![a-z])""")
    private val PICKER_EXACT_TOKENS = setOf("numberpicker", "timepicker", "datepicker")
    private val PICKER_QUALIFIERS = setOf("date", "time", "number", "hour", "minute", "day", "month", "year")
    private val MATERIAL_PICKER_TOKENS = setOf("hour", "minute", "timepicker", "datepicker")
    private val DROPDOWN_OPTION_TEXTS = setOf("mobile", "home", "work", "other", "custom", "food", "personal")
    private val FREE_TEXT_LABEL_TOKENS = setOf(
        "first", "last", "middle", "given", "family", "title", "note", "body", "email", "address",
    )
    private val CAMEL_RE = Regex("""([a-z0-9])([A-Z])""")
    private val NON_ALNUM_RE = Regex("""[^a-z0-9]+""")

    private val NEG_COMMIT_RE = Regex(
        """(?i)\b(?:do\s+not|don'?t|never|without)\s+(?:(?:hit|hitting|press|pressing|tap|tapping|click|clicking)\s+)?(save|send|submit|delete|remove|confirm|post|publish)\b""",
    )
    private val COMMIT_LABEL_RE = Regex(
        """(?i)\b(save|done|submit|send|confirm|ok|create|add|delete|remove|post|publish)\b""",
    )

    fun fieldLabel(n: ObservationNode): String =
        listOf(n.text, n.description, n.id).filter { it.isNotBlank() }.joinToString(" ")

    fun labelTokens(label: String): Set<String> {
        val out = LinkedHashSet<String>()
        for (raw in label.split(' ')) {
            val part = raw.substringAfterLast(":id/").replace(CAMEL_RE, "$1 $2").lowercase(Locale.US)
            NON_ALNUM_RE.split(part).filter { it.isNotEmpty() }.forEach { out += it }
        }
        return out
    }

    /** True when [node] is a search/filter input and [goal] does not ask to search. */
    fun isUnrelatedSearchField(goal: String, node: ObservationNode): Boolean {
        val unquoted = QUOTED_SPAN_RE.replace(goal, " ")
        if (SEARCH_GOAL_RE.containsMatchIn(unquoted)) return false
        return (labelTokens(fieldLabel(node)) intersect SEARCH_FIELD_TOKENS).isNotEmpty()
    }

    /** True when [node] is an internal Android date/time/number picker input. */
    fun isPickerInput(node: ObservationNode): Boolean {
        val toks = labelTokens(fieldLabel(node))
        if ((toks intersect PICKER_EXACT_TOKENS).isNotEmpty()) return true
        if ("picker" in toks && (toks intersect PICKER_QUALIFIERS).isNotEmpty()) return true
        if ("material" in toks && (toks intersect MATERIAL_PICKER_TOKENS).isNotEmpty()) return true
        return false
    }

    /** True when [node] is a dropdown/spinner selector (never `ui.type` directly into it). */
    fun isDropdownField(node: ObservationNode): Boolean {
        val clsLow = node.type.lowercase(Locale.US)
        val ridLow = node.id.lowercase(Locale.US)
        if ("spinner" in clsLow || "dropdown" in ridLow) return true
        val toks = labelTokens(fieldLabel(node))
        val isSelector = ("label" in toks) || ("category" in toks) || ("phone_type" in ridLow)
        if (!isSelector || (toks intersect FREE_TEXT_LABEL_TOKENS).isNotEmpty()) return false
        return node.text.trim().lowercase(Locale.US) in DROPDOWN_OPTION_TEXTS
    }

    /** Verbs the goal explicitly forbids (e.g. `"Do NOT hit save"` -> `{"save"}`). */
    fun prohibitedCommitVerbs(goal: String): Set<String> =
        NEG_COMMIT_RE.findAll(goal).map { it.groupValues[1].lowercase(Locale.US) }.toSet()

    /** True when a button label matches one of [verbs] explicitly forbidden by the goal. */
    fun matchesProhibitedCommit(label: String, verbs: Set<String>): Boolean {
        if (verbs.isEmpty() || label.isBlank()) return false
        val low = label.trim().lowercase(Locale.US)
        return verbs.any { v -> Regex("""\b${Regex.escape(v)}\b""").containsMatchIn(low) }
    }

    /** True when [label] looks like a commit/save/submit button. */
    fun isCommitLabel(label: String): Boolean = COMMIT_LABEL_RE.containsMatchIn(label)

    /** Find an explicit Save button node when saving is NOT forbidden by [goal]. */
    fun findSafeSaveNode(obs: com.hopa.contracts.wire.Observation?, goal: String): ObservationNode? {
        if (obs == null || prohibitedCommitVerbs(goal).isNotEmpty()) return null
        return HybridPickerHelpers.visibleNonIme(obs.tree).firstOrNull { n ->
            if (!n.clickable) return@firstOrNull false
            val idTail = n.id.substringAfterLast(":id/").lowercase(Locale.US)
            val txt = n.text.ifBlank { n.description }.trim().lowercase(Locale.US)
            idTail == "action_save" || idTail == "save" || idTail == "btn_save" || idTail == "fab_save" ||
                txt == "save"
        }
    }

    /** True when VLM [text] merely repeats a value already entered by deterministic auto-fill. */
    fun isDuplicateFillText(text: String?, filledValues: Set<String>): Boolean {
        val norm = text?.trim()?.lowercase(Locale.US).orEmpty()
        if (norm.isEmpty() || filledValues.isEmpty()) return false
        return filledValues.any { it.trim().lowercase(Locale.US) == norm }
    }
}
