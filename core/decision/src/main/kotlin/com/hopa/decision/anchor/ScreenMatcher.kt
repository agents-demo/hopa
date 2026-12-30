package com.hopa.decision.anchor

import com.hopa.contracts.wire.ObservationNode

/**
 * Which state the screen is in, and which node a selector means. Same
 * semantics as `landmarks_hold`, `identify`, `resolve` and
 * `resolve_recipient` in `anchor/anchor_replay.py`.
 */
object ScreenMatcher {
    private val address = Regex("""[^\s,;<>()"']+@[^\s,;<>()"']+""")
    private val variable = Regex("""\$\{(\w+)\}""")
    const val ADD_RECIPIENT = "Add recipient"

    /** What the observation producer shows for a redacted email address. */
    const val REDACTED_EMAIL = "[email]"

    fun flatten(root: ObservationNode): List<FlatNode> {
        val out = ArrayList<FlatNode>()
        fun walk(node: ObservationNode, parent: Int) {
            val index = out.size
            out += FlatNode(node, index, parent)
            node.children.forEach { walk(it, index) }
        }
        walk(root, -1)
        return out
    }

    fun fill(text: String, variables: Map<String, String>): String = variable.replace(text) { m ->
        variables[m.groupValues[1]] ?: m.value
    }

    fun addresses(text: String): Set<String> = address.findAll(text).map { it.value.lowercase().trimEnd('.') }.toSet()

    /** Gmail's prefilled body editor carries a trailing NBSP; compare trimmed text. */
    fun normalize(text: String): String = text.replace('\u00a0', ' ').trim()

    /** Like [normalize] but keeps newlines and outer whitespace for exact prefixes. */
    fun raw(text: String): String = text.replace('\u00a0', ' ')

    fun squash(text: String): String = normalize(text).replace(Regex("\\s+"), "").lowercase()

    fun holds(conditions: List<Condition>, nodes: List<FlatNode>, variables: Map<String, String>): Boolean =
        conditions.all { holds(it, nodes, variables) }

    fun holds(cond: Condition, all: List<FlatNode>, variables: Map<String, String>): Boolean {
        val values = cond.values.map { fill(it, variables) }
        val nodes = (if (cond.id != null) all.filter { it.node.id.endsWith(cond.id) } else all).map { it.node }
        return when (cond.kind) {
            "clickable_desc" -> nodes.any { n -> n.clickable && values.any { n.description == it } }
            "desc" -> nodes.any { n -> values.any { n.description == it } }
            "desc_prefix" -> nodes.any { n -> values.any { n.description.startsWith(it) } }
            "desc_has_address" -> nodes.any { n ->
                val found = addresses(n.description)
                values.any { it.isNotEmpty() && it.lowercase() in found }
            }
            "exactly_one_id" -> values.all { v -> all.count { it.node.id.endsWith(v) } == 1 }
            "text", "text_any" -> nodes.any { n -> values.any { normalize(n.text) == normalize(it) } }
            "multiple_text" -> nodes.count { n -> values.any { normalize(n.text) == normalize(it) } } >= 2
            "text_count_at_least" -> nodes.count { n -> values.any { normalize(n.text) == normalize(it) } } >= cond.count
            "text_prefix" -> nodes.any { n -> values.any { normalize(n.text).startsWith(normalize(it)) } }
            "text_prefix_exact" -> nodes.any { n -> values.any { raw(n.text).startsWith(raw(it)) } }
            "text_contains" -> nodes.any { n ->
                values.any { it.isNotEmpty() && normalize(n.text).lowercase().contains(normalize(it).lowercase()) }
            }
            "text_squashed" -> nodes.any { n -> values.any { it.isNotEmpty() && squash(n.text) == squash(it) } }
            "text_regex" -> nodes.any { n ->
                values.any { v ->
                    v.isNotEmpty() && runCatching { Regex(v).containsMatchIn(normalize(n.text)) }.getOrDefault(false)
                }
            }
            "focused_text" -> nodes.any { n -> n.focused && values.any { normalize(n.text) == normalize(it) } }
            "none_text" -> nodes.none { n -> values.any { normalize(n.text) == normalize(it) } }
            "none_desc" -> nodes.none { n -> values.any { n.description == it } }
            "none_desc_prefix" -> nodes.none { n -> values.any { n.description.startsWith(it) } }
            "has_id" -> nodes.any { n -> values.any { n.id.endsWith(it) } }
            "none_id" -> nodes.none { n -> values.any { n.id.endsWith(it) } }
            "enabled_id" -> nodes.any { n -> n.enabled && values.any { n.id.endsWith(it) } }
            "disabled_id" -> nodes.any { n -> !n.enabled && values.any { n.id.endsWith(it) } }
            "checked_id" -> nodes.any { n -> n.checked && values.any { n.id.endsWith(it) } }
            "unchecked_id" -> nodes.any { n -> !n.checked && values.any { n.id.endsWith(it) } }
            "checked_text" -> nodes.any { n -> n.checked && values.any { normalize(n.text) == normalize(it) } }
            "unchecked_text" -> nodes.any { n -> !n.checked && values.any { normalize(n.text) == normalize(it) } }
            "focused_id" -> nodes.any { n -> n.focused && values.any { n.id.endsWith(it) } }
            "none_focused_id" -> nodes.none { n -> n.focused && values.any { n.id.endsWith(it) } }
            else -> false
        }
    }

    /** Highest-priority state whose landmarks all hold; null when none does. */
    fun identify(
        graph: AnchorGraph,
        nodes: List<FlatNode>,
        variables: Map<String, String>,
        kind: String? = null,
    ): String? =
        graph.states.values
            .filter {
                it.priority > 0 && it.conditions.isNotEmpty() &&
                    (kind == null || it.kinds.isEmpty() || kind in it.kinds)
            }
            .sortedByDescending { it.priority }
            .firstOrNull { holds(it.conditions, nodes, variables) }
            ?.id

    /**
     * The node a selector means, or an error. Never a guess between two nodes.
     * Selector kinds: resource-id / text / desc / class / point, the same as
     * `resolve` in `anchor/anchor_replay.py` - "class" matches the Android
     * widget class, "point" is a fixed tap point for controls the tree cannot
     * see at all (Agoda's WebView field). Nodes with an empty bounds area are
     * never targeted.
     */
    private fun matches(find: Selector, nodes: List<FlatNode>, variables: Map<String, String>): List<FlatNode> {
        val value = fill(find.value, variables)
        fun field(n: ObservationNode) = when (find.by) {
            "resource-id" -> n.id
            "desc" -> n.description
            "class" -> n.type
            else -> n.text
        }
        var hits = nodes.filter { f ->
            val v = field(f.node)
            when (find.match) {
                "exact" -> v == value
                "iexact" -> v.equals(value, ignoreCase = true)
                "prefix" -> v.startsWith(value)
                "endswith" -> v.endsWith(value)
                "icontains" -> value.isNotEmpty() && v.lowercase().contains(value.lowercase())
                "regex" -> value.isNotEmpty() && runCatching { Regex(value).containsMatchIn(v) }.getOrDefault(false)
                else -> value.isNotEmpty() && v.contains(value)
            }
        }
        find.widgetClass?.let { wanted -> hits = hits.filter { f -> f.node.type == wanted } }
        find.ancestorText?.let { wanted ->
            val text = fill(wanted, variables)
            hits = hits.filter { f ->
                var up = f.parent
                while (up != -1 && nodes[up].node.text != text) up = nodes[up].parent
                up != -1
            }
        }
        fun inRow(f: FlatNode, predicate: (ObservationNode) -> Boolean): Boolean {
            var row = f.parent
            while (row != -1 && !nodes[row].node.clickable) row = nodes[row].parent
            if (row == -1) return false
            return nodes.any { other ->
                if (!predicate(other.node)) return@any false
                var up = other.parent
                while (up != -1 && up != row) up = nodes[up].parent
                up == row
            }
        }
        find.rowText?.let { wanted ->
            val target = normalize(fill(wanted, variables))
            val idSuffix = find.rowTextId
            hits = hits.filter { f ->
                inRow(f) { n ->
                    (idSuffix == null || n.id.endsWith(idSuffix)) && normalize(n.text) == target
                }
            }
        }
        find.rowTextPrefix?.let { wanted ->
            val prefix = normalize(fill(wanted, variables))
            hits = hits.filter { f -> inRow(f) { n -> normalize(n.text).startsWith(prefix) } }
        }
        find.rowTextRegex?.let { wanted ->
            val regex = runCatching { Regex(fill(wanted, variables)) }.getOrNull()
            hits = if (regex == null) emptyList() else hits.filter { f ->
                inRow(f) { n -> regex.containsMatchIn(normalize(n.text)) }
            }
        }
        find.precedingId?.let { suffix ->
            val regex = Regex(fill(find.precedingTextRegex.orEmpty(), variables))
            hits = hits.filter { f ->
                var j = f.index - 1
                while (j >= 0 && !nodes[j].node.id.endsWith(suffix)) j--
                j >= 0 && regex.containsMatchIn(normalize(nodes[j].node.text))
            }
        }
        if (find.clickableOnly) hits = hits.filter { it.node.clickable }
        if (find.duplicateRow) {
            val rowId = find.duplicateRowId
            fun rowOf(f: FlatNode): Int {
                var row = f.parent
                if (rowId != null) {
                    while (row != -1 && !nodes[row].node.id.endsWith(rowId)) row = nodes[row].parent
                } else {
                    while (row != -1 && !nodes[row].node.clickable) row = nodes[row].parent
                }
                return row
            }
            fun signature(row: Int): String {
                val parts = ArrayList<String>()
                for (other in nodes) {
                    var up = other.parent
                    while (up != -1 && up != row) up = nodes[up].parent
                    if (up == row) normalize(other.node.text).takeIf { it.isNotEmpty() }?.let { parts += it }
                }
                return parts.joinToString("|")
            }
            val signatures = hits.map { f -> rowOf(f).takeIf { it != -1 }?.let(::signature).orEmpty() }
            val counts = signatures.filter { it.isNotEmpty() }.groupingBy { it }.eachCount()
            val minGroup = find.duplicateRowMin.coerceAtLeast(2)
            hits = hits.filterIndexed { i, f -> rowOf(f) != -1 && (counts[signatures[i]] ?: 0) >= minGroup }
        }
        find.nearestColorTarget?.let { rawTarget ->
            val targetHex = fill(rawTarget, variables)
            val target = hexRgb(targetHex)
            if (target != null) {
                val palette = nodes.filter { f ->
                    val desc = f.node.description
                    desc.startsWith("color ", ignoreCase = true) && hexRgb(desc) != null
                }
                val best = palette.minByOrNull { f ->
                    val rgb = hexRgb(f.node.description)!!
                    val dr = rgb[0] - target[0]
                    val dg = rgb[1] - target[1]
                    val db = rgb[2] - target[2]
                    dr * dr + dg * dg + db * db
                }
                hits = if (best == null) emptyList() else listOf(best)
            }
        }
        find.subtreeText?.let { wanted ->
            val target = normalize(fill(wanted, variables))
            hits = hits.filter { f ->
                nodes.any { other ->
                    if (normalize(other.node.text) != target) return@any false
                    var up = other.parent
                    while (up != -1 && up != f.index) up = nodes[up].parent
                    up == f.index
                }
            }
        }
        fun top(f: FlatNode): Int? = f.node.bounds?.getOrNull(1)
        find.minY?.let { limit -> hits = hits.filter { f -> (top(f) ?: return@filter false) >= limit } }
        find.maxY?.let { limit -> hits = hits.filter { f -> (top(f) ?: return@filter false) < limit } }
        hits = hits.filter { f ->
            val b = f.node.bounds ?: return@filter true
            (b.getOrNull(2) ?: 0) > (b.getOrNull(0) ?: 0) && (b.getOrNull(3) ?: 0) > (b.getOrNull(1) ?: 0)
        }
        if (find.withinIds.isNotEmpty()) {
            hits = hits.filter { f -> find.withinIds.any { f.node.id.endsWith(it) } }
        }
        val wantedIndex = find.childIndex
            ?: find.childIndexTemplate?.let { fill(it, variables).trim().toIntOrNull() }
        wantedIndex?.let { i -> hits = if (hits.size > i) listOf(hits[i]) else emptyList() }
        if (find.last && hits.isNotEmpty()) hits = listOf(hits.last())
        find.limit?.let { n -> if (n >= 0) hits = hits.take(n) }
        return hits
    }

    private fun hexRgb(text: String): IntArray? {
        val match = Regex("#([0-9a-fA-F]{6})").find(text) ?: return null
        val value = match.groupValues[1].toIntOrNull(16) ?: return null
        return intArrayOf((value shr 16) and 0xff, (value shr 8) and 0xff, value and 0xff)
    }

    fun resolve(find: Selector, nodes: List<FlatNode>, variables: Map<String, String>): Pair<FlatNode?, String?> {
        find.point?.let { (x, y) ->
            val node = ObservationNode(bounds = listOf(x - 10, y - 10, x + 10, y + 10))
            return FlatNode(node, -1, -1) to null
        }
        var hits = matches(find, nodes, variables)
        if (hits.size > 1) {
            val clickable = hits.filter { it.node.clickable }
            if (clickable.size == 1) hits = clickable
        }
        return if (hits.size == 1) hits[0] to null else null to "selector matched ${hits.size} nodes"
    }

    /** Every node the selector matches, preserving screen order (used by state capture all). */
    fun resolveAll(find: Selector, nodes: List<FlatNode>, variables: Map<String, String>): List<String> =
        matches(find, nodes, variables).mapNotNull { f ->
            val text = if (find.by == "desc") f.node.description else f.node.text
            text.trim().takeIf { it.isNotEmpty() }
        }

    /**
     * The rows of a mail list on this screen, top to bottom: field -> text.
     * Same semantics as `list_rows` in `anchor/anchor_replay.py`.
     */
    fun listRows(nodes: List<FlatNode>, spec: ListSpec): List<Map<String, String>> {
        val keyId = spec.fields[spec.key] ?: return emptyList()
        val rows = LinkedHashMap<Int, LinkedHashMap<String, String>>()
        for (flat in nodes) {
            if (!flat.node.id.endsWith(keyId)) continue
            var row = flat.parent
            while (row != -1 && !nodes[row].node.clickable) row = nodes[row].parent
            if (row != -1) rows.getOrPut(row) { LinkedHashMap() }
        }
        for (flat in nodes) {
            var up = flat.parent
            while (up != -1 && up !in rows) up = nodes[up].parent
            if (up == -1) continue
            val text = flat.node.text.trim()
            if (text.isEmpty()) continue
            for ((name, id) in spec.fields) {
                if (flat.node.id.endsWith(id)) rows.getValue(up).putIfAbsent(name, text)
            }
        }
        return rows.values.toList()
    }

    /**
     * The scalar values a finished screen carries (maps' ETA at the transit
     * terminals): slot name -> the matched node's text, or its description
     * for a desc selector. When the matched node's own text is blank, the
     * first non-blank text among its descendants is the value (the trip
     * card's id sits on a container). A missing or blank value is absent,
     * never guessed. Same semantics as `collect_values` in
     * `anchor/anchor_replay.py`.
     */
    fun collectValues(spec: ValueSpec, nodes: List<FlatNode>, variables: Map<String, String>): Map<String, String> {
        val out = LinkedHashMap<String, String>()
        for ((name, selectors) in spec.fields) {
            // The first selector that resolves wins; the others cover other
            // interface generations of the same app. A missing or blank
            // value is absent, never guessed.
            var value = ""
            for (find in selectors) {
                val hit = resolve(find, nodes, variables).first ?: continue
                value = if (find.by == "desc") {
                    hit.node.description
                } else {
                    textWithDescendants(hit, nodes)
                }
                if (value.isNotBlank()) break
            }
            if (value.isNotBlank()) out[name] = value.trim()
        }
        return out
    }

    /** The node's own text, or the first non-blank text among its descendants. */
    private fun textWithDescendants(hit: FlatNode, nodes: List<FlatNode>): String {
        if (hit.node.text.isNotBlank()) return hit.node.text
        for (other in nodes) {
            var up = other.parent
            while (up != -1 && up != hit.index) up = nodes[up].parent
            if (up == hit.index && other.node.text.isNotBlank()) return other.node.text
        }
        return ""
    }

    /** The node to tap: the match itself, or its nearest clickable ancestor (a list row). */
    fun tapTarget(hit: FlatNode, nodes: List<FlatNode>, ancestor: Boolean): FlatNode {
        if (!ancestor) return hit
        var index = hit.parent
        while (index != -1) {
            if (nodes[index].node.clickable) return nodes[index]
            index = nodes[index].parent
        }
        return hit
    }

    /**
     * Fingerprint of the Sent rows that match the proof spec, as the whole
     * text of their clickable row.
     *
     * Two shapes of the same list are supported: older Gmail builds carry a
     * subject node with its own resource id ([rowTextId] + [rowText]); current
     * builds merge recipient, subject, snippet and date into one text on the
     * clickable conversation row and expose no subject id, so [rowTextContains]
     * matches a substring of that merged row. Gmail groups same-subject mails
     * into one conversation, so a new send may update a row instead of adding
     * one: the rows' whole text is compared, not their number. Same semantics
     * as `sent_rows` in `anchor/anchor_replay.py`.
     */
    fun sentRows(
        nodes: List<FlatNode>,
        rowTextId: String?,
        rowText: String,
        rowTextContains: String? = null,
    ): List<String> {
        val rows = LinkedHashSet<String>()
        val wanted = rowTextContains?.lowercase()?.takeIf { it.isNotBlank() }
        for (flat in nodes) {
            val text = normalize(flat.node.text)
            val byId = rowTextId != null && flat.node.id.endsWith(rowTextId) && text == normalize(rowText)
            val byContains = wanted != null && text.lowercase().contains(wanted.trim())
            if (!byId && !byContains) continue
            var index = flat.parent
            while (index != -1 && !nodes[index].node.clickable) index = nodes[index].parent
            val row = if (index != -1) nodes[index] else flat
            val value = row.node.text.ifBlank { row.node.description }
            if (value.isNotBlank()) rows += value
        }
        return rows.sorted()
    }

    /**
     * The one suggestion row for [wanted]: an exact address, or an exact contact
     * name (never the "Add recipient" row, whose address is the typed text).
     * Returns (row node, address, error); two addresses for one name is an error.
     */
    fun resolveRecipient(nodes: List<FlatNode>, wanted: String): Triple<FlatNode?, String?, String?> {
        val byEmail = MissionParser.EMAIL.matches(wanted)
        val hits = ArrayList<Pair<FlatNode, String>>()
        for (method in nodes) {
            if (!method.node.id.endsWith("peoplekit_listview_contact_method")) continue
            val nameNode = nodes.firstOrNull {
                it.parent == method.parent && it.node.id.endsWith("peoplekit_listview_contact_name")
            }?.node
            val name = nameNode?.text?.ifBlank { nameNode.description }.orEmpty()
            val addr = method.node.text.ifBlank { method.node.description }.trim()
            val ok = if (byEmail) {
                addr.equals(wanted, ignoreCase = true)
            } else {
                name.trim().equals(wanted, ignoreCase = true) && name != ADD_RECIPIENT &&
                    MissionParser.EMAIL.matches(addr)
            }
            if (ok) hits += method to addr
        }
        if (hits.isEmpty() && byEmail) {
            // The observation tree is redacted ([email]) before the anchor
            // sees it, so the row's text cannot prove the exact address. One
            // suggestion row for the typed address is still unambiguous - but
            // only when its method text is actually the redaction placeholder:
            // an unredacted tree showing one different address must not be
            // tapped and recorded as the wanted one.
            val rows = nodes.filter { method ->
                method.node.id.endsWith("peoplekit_listview_contact_method") &&
                    (method.node.text.ifBlank { method.node.description }).trim() == REDACTED_EMAIL &&
                    nodes.none { sibling ->
                        sibling.parent == method.parent &&
                            sibling.node.id.endsWith("peoplekit_listview_contact_name") &&
                            (sibling.node.text.ifBlank { sibling.node.description }).trim() == ADD_RECIPIENT
                    }
            }
            if (rows.size == 1) return Triple(rows[0], wanted, null)
        }
        val distinct = hits.map { it.second.lowercase() }.toSortedSet()
        return when {
            hits.isEmpty() -> Triple(null, null, "no suggestion is exactly '$wanted'")
            distinct.size > 1 -> Triple(null, null, "'$wanted' matches several addresses: ${distinct.joinToString()}")
            else -> Triple(hits[0].first, hits[0].second, null)
        }
    }
}
