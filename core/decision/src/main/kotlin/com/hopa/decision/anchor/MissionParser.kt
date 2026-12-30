package com.hopa.decision.anchor

/**
 * Reads a prompt with an app's mission patterns and checks every field before
 * anything runs. Same semantics as `parse_mission` in `anchor/anchor_replay.py`:
 * a launch clause ("open agoda and ...") and an app-name suffix ("... on Agoda")
 * are stripped before matching. `spec/anchors/<app>/prompts.json` holds the
 * shared cases.
 */
object MissionParser {
    val EMAIL = Regex("""^[A-Za-z0-9._+-]+@[A-Za-z0-9-]+(\.[A-Za-z0-9-]+)*\.[A-Za-z]{2,}$""")
    private val name = Regex("""^[A-Za-z][A-Za-z .'-]{0,59}$""")
    private val username = Regex("""^[A-Za-z0-9._]{1,30}$""")
    private val phone = Regex("""^[0-9]{7,15}$""")
    private val url = Regex("""^https://[A-Za-z0-9.-]+(/[^\s]*)?$""")
    private val typable = Regex("""^[ -~]*$""")
    private val typableLatin = Regex("""^[A-Za-z\u00C0-\u00D6\u00D8-\u00F6\u00F8-\u00FF0-9 !-~]*$""")
    private val keepLinesTypable = Regex("""^[A-Za-z\u00C0-\u00D6\u00D8-\u00F6\u00F8-\u00FF0-9 !-~\r\n\t]*$""")
    private val quoted = Regex("\"[^\"]*\"")

    fun checkField(field: String, value: String, kind: String): String? {
        if (value.isBlank()) return "$field is empty"
        if (kind == "email" && !EMAIL.matches(value)) return "$field '$value' is not an email address"
        if (kind == "recipient" && "@" in value && !EMAIL.matches(value)) {
            return "$field '$value' is not an email address"
        }
        if (kind == "recipient" && "@" !in value && !name.matches(value)) {
            return "$field '$value' is neither an email address nor a contact name"
        }
        if (kind == "username" && !username.matches(value)) {
            return "$field '$value' is not an Instagram username"
        }
        if (kind == "phone" && !phone.matches(value)) {
            return "$field '$value' is not digits-only international format"
        }
        if (kind == "url" && !url.matches(value)) {
            return "$field '$value' is not an https URL"
        }
        if (kind == "date") {
            if (!AnchorDates.isRecognizableMissionDate(value)) {
                return "$field '$value' is not a recognizable date"
            }
            return null
        }
        if ('"' in value) return "$field contains a double quote"
        if (kind in setOf("text", "email", "recipient", "username")) {
            if (!typableLatin.matches(value)) return "$field has characters that cannot be typed"
            if ('%' in value) return "$field contains '%', which typing changes"
            if (value.length > 500) return "$field is longer than 500 characters"
        }
        return null
    }

    fun parse(app: AnchorApp, mission: String): ParsedMission {
        // tabs and runs of spaces are layout, not content (AitW prompts carry tabs)
        val text = mission.trim().split(Regex("\\s+")).joinToString(" ")
        val raw = mission.trim().replace("\r\n", "\n")
        // A leading "open agoda and" / "launch agoda to" clause is the launch,
        // not the mission; a trailing "... on Agoda" is the app name. Longest
        // prefixes first, so "open agoda and" strips before "open agoda".
        var stripped = text
        for (prefix in app.stripPrefix.sortedByDescending { it.length }) {
            stripped = Regex("^${Regex.escape(prefix)}\\s+", RegexOption.IGNORE_CASE)
                .replaceFirst(stripped, "")
        }
        for (suffix in app.stripSuffix) {
            stripped = Regex("\\s+${Regex.escape(suffix)}\\s*$", RegexOption.IGNORE_CASE)
                .replaceFirst(stripped, "")
        }
        for (spec in app.missions) {
            val input = if (spec.keepLines) raw else stripped
            if (spec.keepLines) {
                if (!keepLinesTypable.matches(input)) continue
            } else if (!typable.matches(input) && !(spec.allowLatin && typableLatin.matches(input))) {
                continue
            }
            val match = spec.pattern.matchEntire(input) ?: continue
            val tokens = AnchorEngine.words(quoted.replace(input, " "))
            for (word in spec.uniqueWords) {
                val count = tokens.count { it == word }
                if (count != 1) {
                    return ParsedMission(
                        "NEEDS_USER",
                        spec.kind,
                        reason = "the word '$word' appears $count times, so the fields cannot be split " +
                            "safely; put the values in quotes",
                    )
                }
            }
            val variables = LinkedHashMap<String, String>()
            for (group in spec.groups) {
                val regexGroup = spec.groupMap[group] ?: group
                match.groups[regexGroup]?.value?.let { variables[group] = it.trim() }
            }
            // "fill": copy one captured field into others (a search query fills
            // BOTH ${src} and ${dst}, so the shared templated landmarks and
            // selectors apply unchanged) - same as parse_mission in Python.
            for ((target, source) in spec.fill) {
                variables[source]?.let { variables[target] = it }
            }
            for ((field, value) in spec.defaults) {
                if (variables[field].isNullOrBlank()) variables[field] = value
            }
            for ((field, width) in spec.pad) {
                variables[field]?.let { if (it.length < width) variables[field] = it.padStart(width, '0') }
            }
            for ((target, template) in spec.splitDigits) {
                val resolved = Regex("""\$\{(\w+)\}""").replace(template) { m ->
                    variables[m.groupValues[1]] ?: m.value
                }
                resolved.forEachIndexed { i, ch -> variables["$target${i + 1}"] = ch.toString() }
            }
            for ((target, specDerive) in spec.derive) {
                variables[specDerive.source]?.let { sourceValue ->
                    specDerive.values[sourceValue.lowercase()]?.let { variables[target] = it }
                }
            }
            // Defaults may combine derived values (for example a filename built
            // from several derived tokens); expand them once the derived tokens
            // exist.
            for ((field, _) in spec.defaults) {
                val value = variables[field] ?: continue
                if (value.contains("\${")) {
                    variables[field] = Regex("""\$\{(\w+)\}""").replace(value) { m ->
                        variables[m.groupValues[1]] ?: m.value
                    }
                }
            }
            for ((prefix, source) in spec.splitLists) {
                variables[source]?.let { raw ->
                    val items = raw.split(',').map { it.trim() }.filter { it.isNotEmpty() }
                    items.forEachIndexed { i, item -> variables["$prefix${i + 1}"] = item }
                    variables["${prefix}_count"] = items.size.toString()
                }
            }
            val problems = spec.fields.mapNotNull { (field, kind) ->
                checkField(field, variables[field].orEmpty(), kind)
            }.toMutableList()
            // a "choice" field names one of a few screens (a folder): map the prompt's words
            for ((field, choices) in spec.choices) {
                val said = variables[field]?.lowercase().orEmpty()
                if (said.isEmpty()) continue
                val shown = choices[said]
                if (shown != null) {
                    variables[field] = shown
                } else {
                    val known = choices.values.toSortedSet().joinToString()
                    problems += "$field '${variables[field]}' is not one of $known"
                }
            }
            for ((target, range) in spec.rangeRegex) {
                val from = variables[range.start]?.toIntOrNull()
                val to = variables[range.end]?.toIntOrNull()
                if (from == null || to == null || from > to) {
                    problems += "$target: invalid range"
                } else {
                    val options = (from..to).mapNotNull { range.labels[it.toString()] }
                    if (options.isEmpty()) problems += "$target: no labels in range" else variables[target] = options.joinToString("|")
                }
            }
            if (problems.isNotEmpty()) {
                return ParsedMission("NEEDS_USER", spec.kind, variables, problems.joinToString("; "), spec)
            }
            return ParsedMission("OK", spec.kind, variables, spec = spec)
        }
        if (!typable.matches(text)) return ParsedMission("NEEDS_USER", reason = "only English text is supported")
        return ParsedMission("NEEDS_MODEL", reason = "the prompt matches none of the ${app.name} patterns")
    }
}
