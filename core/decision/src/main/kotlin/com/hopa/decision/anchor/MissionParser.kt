package com.hopa.decision.anchor

/**
 * Reads a prompt with an app's mission patterns and checks every field before
 * anything runs. Same semantics as `parse_mission` in `anchor/anchor_replay.py`;
 * `spec/anchors/<app>/prompts.json` holds the shared cases.
 */
object MissionParser {
    val EMAIL = Regex("""^[A-Za-z0-9._+-]+@[A-Za-z0-9-]+(\.[A-Za-z0-9-]+)*\.[A-Za-z]{2,}$""")
    private val name = Regex("""^[A-Za-z][A-Za-z .'-]{0,59}$""")
    private val typable = Regex("""^[ -~]*$""")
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
        if ('"' in value) return "$field contains a double quote"
        if (kind in setOf("text", "email", "recipient")) {
            if (!typable.matches(value)) return "$field has characters that cannot be typed (English text only)"
            if ('%' in value) return "$field contains '%', which typing changes"
            if (value.length > 500) return "$field is longer than 500 characters"
        }
        return null
    }

    fun parse(app: AnchorApp, mission: String): ParsedMission {
        // tabs and runs of spaces are layout, not content (AitW prompts carry tabs)
        val text = mission.trim().split(Regex("\\s+")).joinToString(" ")
        if (!typable.matches(text)) return ParsedMission("NEEDS_USER", reason = "only English text is supported")
        for (spec in app.missions) {
            val match = spec.pattern.matchEntire(text) ?: continue
            val tokens = AnchorEngine.words(quoted.replace(text, " "))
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
                match.groups[group]?.value?.let { variables[group] = it.trim() }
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
            if (problems.isNotEmpty()) {
                return ParsedMission("NEEDS_USER", spec.kind, variables, problems.joinToString("; "))
            }
            return ParsedMission("OK", spec.kind, variables)
        }
        return ParsedMission("NEEDS_MODEL", reason = "the prompt matches none of the ${app.name} patterns")
    }
}
