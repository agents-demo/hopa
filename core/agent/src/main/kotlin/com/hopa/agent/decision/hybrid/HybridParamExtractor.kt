package com.hopa.agent.decision.hybrid

import java.time.LocalDate
import java.util.Locale

/**
 * Deterministic, zero-I/O structured parameter extractor ported from
 * `hopa/integrations/androidworld/param_extractor.py` (covers key-value forms,
 * pipe-delimited rows, named note/body goals, relative dates, and 12h/24h times).
 *
 * Supplies exact grounded field values to:
 * - [HybridVlmDecisionPolicy] (`handoffNote` grounding for lazy VLM)
 * - [HybridHelpers] (`TimePicker` hour/minute filling)
 * - `safeActionFor` (preventing raw-goal prompt echoing into `EditText` fields)
 */
object HybridParamExtractor {

    private val NON_ALNUM_RE = Regex("""[^a-z0-9]+""")
    private val CAMEL_RE = Regex("""([a-z0-9])([A-Z])""")
    private val NOTE_NAMED_BODY_RE = Regex(
        """(?is)\bnamed\s+"?([^\s",]+)"?\s+with\s+(?:the\s+)?(?:following\s+)?text:\s*(.+?)(?:\.\s*(?:share|save|send|then)\b|$)""",
    )
    private val QUOTED_TITLE_RE = Regex("""(?i)\btitle(?:d)?\s+['"]([^'"]+)['"]""")
    private val QUOTED_DESC_RE = Regex("""(?i)\bdescription\s+['"]([^'"]+)['"]""")
    private val DURATION_MINS_RE = Regex("""(?i)\b(?:last(?:s|ing)?\s+for|duration[:\s]+)\s*(\d{1,4})\s*min(?:ute)?s?\b""")
    private val EMAIL_RE = Regex("""\b[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\.[A-Za-z]{2,}\b""")
    private val PHONE_RE = Regex("""(?<![\w/])(\+?\d[\d\s().-]{6,}\d)(?!\w)""")
    private val DATE_LIKE_RE = Regex("""^(?:\d{4}[-/]\d{1,2}[-/]\d{1,2}|\d{1,2}[-/]\d{1,2}[-/]\d{2,4})$""")
    private val KV_LINE_RE = Regex(
        """(?im)^\s*(first\s*name|last\s*name|phone\s*label|phone|number|email|title|description|expense|name|amount(?:_dollars)?|category(?:_name)?|note|notes|subject|body|text|message|folder|filename|date|start_time|end_time|duration)\s*:\s*(.+?)\s*$""",
    )
    private val INLINE_KV_RE = Regex(
        """(?i)\b(first\s*name|last\s*name|phone\s*label|phone|email|title|description|category|note)\s*:\s*([^,.\n]+?)(?=(?:,\s*[a-z ]+\s*:|\.\s*(?:do\s+not|save|hit|then|$)|\s*$))""",
    )

    private val KEY_ALIASES: Map<String, String> = mapOf(
        "first name" to "first_name",
        "last name" to "last_name",
        "phone label" to "phone_label",
        "phone" to "phone",
        "number" to "phone",
        "email" to "email",
        "title" to "title",
        "name" to "title",
        "expense" to "title",
        "description" to "description",
        "amount" to "amount",
        "amount_dollars" to "amount",
        "category" to "category",
        "category_name" to "category",
        "note" to "note",
        "notes" to "note",
        "subject" to "title",
        "body" to "body",
        "text" to "body",
        "message" to "body",
        "folder" to "folder",
        "filename" to "filename",
        "date" to "date",
        "start_time" to "start_time",
        "end_time" to "end_time",
        "duration" to "duration",
    )

    private val SYNONYM_GROUPS: List<Set<String>> = listOf(
        setOf("first", "given", "fname"),
        setOf("last", "family", "surname", "lname"),
        setOf("name", "filename", "file", "folder", "title", "subject", "heading", "expense"),
        setOf("body", "content", "text", "message", "msg", "editor", "description", "desc", "details"),
        setOf("phone", "number", "mobile", "tel", "recipient", "contact"),
        setOf("email", "mail"),
        setOf("amount", "price", "cost", "total", "dollars"),
        setOf("category", "categories", "group", "tag"),
        setOf("date", "day"),
        setOf("start", "starts", "begin", "begins"),
        setOf("end", "ends", "until"),
        setOf("time", "hour", "hours"),
        setOf("duration", "length", "mins", "minutes"),
        setOf("note", "notes", "memo", "remarks"),
        setOf("label", "type"),
    )

    /** Extract grounded `{slot -> value}` pairs from [goal] (empty map when nothing structured is found). */
    fun extract(goal: String, today: LocalDate = LocalDate.now()): Map<String, String> {
        val g = goal.trim()
        if (g.isEmpty()) return emptyMap()
        val out = LinkedHashMap<String, String>()

        // 1. Pipe-delimited table rows (e.g. ExpenseAddSingle/Multiple).
        val lines = g.lines().map { it.trim() }.filter { it.isNotEmpty() }
        val headerIdx = lines.indexOfFirst { it.contains('|') && it.lowercase(Locale.US).contains("amount") }
        if (headerIdx >= 0 && headerIdx + 1 < lines.size) {
            val headers = lines[headerIdx].split('|').map { normalizeKey(it.trim()) }
            val values = lines[headerIdx + 1].split('|').map { it.trim() }
            for (i in headers.indices) {
                if (i < values.size && values[i].isNotEmpty()) {
                    val slot = KEY_ALIASES[headers[i]] ?: headers[i]
                    out.putIfAbsent(slot, values[i].removePrefix("$").trim())
                }
            }
        }

        // 2. Multi-line `Key: Value` blocks.
        for (m in KV_LINE_RE.findAll(g)) {
            val rawKey = normalizeKey(m.groupValues[1])
            val slot = KEY_ALIASES[rawKey] ?: rawKey
            val value = m.groupValues[2].trim().removePrefix("$").trim()
            if (value.isNotEmpty()) out.putIfAbsent(slot, value)
        }

        // 3. Inline comma-separated `Key: Value` lists (e.g. ContactsNewContactDraft).
        for (m in INLINE_KV_RE.findAll(g)) {
            val rawKey = normalizeKey(m.groupValues[1])
            val slot = KEY_ALIASES[rawKey] ?: rawKey
            val value = m.groupValues[2].trim().removeSuffix(".").trim()
            if (value.isNotEmpty()) out.putIfAbsent(slot, value)
        }

        // 4. `named <filename> with the following text: <body>`.
        NOTE_NAMED_BODY_RE.find(g)?.let { m ->
            out.putIfAbsent("filename", m.groupValues[1].trim())
            out.putIfAbsent("body", m.groupValues[2].trim())
        }

        // 5. Quoted title / description & duration minutes.
        QUOTED_TITLE_RE.find(g)?.let { out.putIfAbsent("title", it.groupValues[1].trim()) }
        QUOTED_DESC_RE.find(g)?.let { out.putIfAbsent("description", it.groupValues[1].trim()) }
        DURATION_MINS_RE.find(g)?.let { out.putIfAbsent("duration", it.groupValues[1].trim()) }

        // 6. Email / phone fallbacks.
        EMAIL_RE.find(g)?.let { out.putIfAbsent("email", it.value) }
        PHONE_RE.findAll(g)
            .map { it.groupValues[1].trim() }
            .firstOrNull { cleaned -> cleaned.count { it.isDigit() } >= 7 && !DATE_LIKE_RE.matches(cleaned) }
            ?.let { out.putIfAbsent("phone", it) }

        // 7. Relative/ISO date & 12h/24h time via HybridGenericGuards.
        HybridGenericGuards.resolveRelativeDateIso(g, today)?.let { out.putIfAbsent("date", it) }
        HybridGenericGuards.extractGoalTimeHhmm(g)?.let { out.putIfAbsent("start_time", it) }

        return out
    }

    /** Match a visible field label/resource-id to the best extracted slot value (or null). */
    fun matchFieldValue(fieldLabel: String, fieldId: String, extracted: Map<String, String>): String? =
        matchFieldSlot(fieldLabel, fieldId, extracted)?.second

    /** Match a visible field label/resource-id to `(slotKey, value)` (or null). */
    fun matchFieldSlot(fieldLabel: String, fieldId: String, extracted: Map<String, String>): Pair<String, String>? {
        if (extracted.isEmpty()) return null
        val rawTokens = cleanTokens("$fieldLabel $fieldId")
        if (rawTokens.isEmpty()) return null
        val expanded = expandTokens(rawTokens)
        var bestKey: String? = null
        var bestScore = 0
        for (key in extracted.keys) {
            val kRaw = cleanTokens(key)
            val kExp = expandTokens(kRaw)
            val score = scoreSlot(rawTokens, expanded, kRaw, kExp)
            if (score > bestScore) {
                bestScore = score
                bestKey = key
            }
        }
        return bestKey?.let { it to extracted.getValue(it) }
    }

    /** Compact one-line summary for VLM prompt grounding. */
    fun formatSummary(extracted: Map<String, String>): String {
        if (extracted.isEmpty()) return ""
        return extracted.entries.take(8).joinToString(", ") { (k, v) -> "$k=${v.take(40)}" }
    }

    private fun scoreSlot(
        lRaw: Set<String>,
        lExp: Set<String>,
        kRaw: Set<String>,
        kExp: Set<String>,
    ): Int {
        // Symmetric disambiguation mirroring param_extractor.py.
        if (("first" in kExp || "given" in kExp) && ("last" in lExp || "family" in lExp || "surname" in lExp)) return 0
        if (("last" in kExp || "family" in kExp || "surname" in kExp) && ("first" in lExp || "given" in lExp)) return 0
        if (("start" in kExp && "end" !in kExp) && ("end" in lExp && "start" !in lExp)) return 0
        if (("end" in kExp && "start" !in kExp) && ("start" in lExp && "end" !in lExp)) return 0
        if (("date" in lExp && "time" !in lExp) && ("time" in kExp && "date" !in kExp)) return 0
        if (("time" in lExp && "date" !in lExp) && ("date" in kExp && "time" !in kExp)) return 0
        val lIsType = ("label" in lRaw || "type" in lRaw)
        val kIsType = ("label" in kRaw || "type" in kRaw)
        val valueKinds = setOf("phone", "email", "address", "first", "last")
        if (lIsType && !kIsType && (valueKinds intersect kExp).isNotEmpty()) return 0
        if (kIsType && !lIsType && (valueKinds intersect lRaw).isNotEmpty()) return 0

        val exact = (lRaw intersect kRaw).size
        val syn = (lExp intersect kExp).size
        return exact * 4 + syn
    }

    private fun normalizeKey(raw: String): String = raw.lowercase(Locale.US).replace(Regex("""\s+"""), " ").trim()

    private fun cleanTokens(text: String): Set<String> {
        val tail = text.substringAfterLast(":id/").replace(CAMEL_RE, "$1 $2")
        return NON_ALNUM_RE.split(tail.lowercase(Locale.US)).filter { it.isNotEmpty() }.toSet()
    }

    private fun expandTokens(tokens: Set<String>): Set<String> {
        val out = LinkedHashSet<String>(tokens)
        for (t in tokens) {
            for (group in SYNONYM_GROUPS) {
                if (t in group) out.addAll(group)
            }
        }
        return out
    }
}
