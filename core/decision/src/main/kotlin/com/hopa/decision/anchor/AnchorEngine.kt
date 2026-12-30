package com.hopa.decision.anchor

/**
 * Rules vote on the next state; votes for one state are max-aggregated; the
 * top raw vote must reach [threshold] or the engine abstains (ask the model).
 * Same semantics as `predict` in `anchor/anchor_decisions_demo.py`.
 */
object AnchorEngine {
    const val FINISH = "finish"
    const val DEFAULT_THRESHOLD = 0.2
    private val split = Regex("[^a-z0-9_]+")

    fun words(text: String): List<String> = text.lowercase().split(split).filter { it.isNotEmpty() }

    fun fires(
        rule: AnchorRule,
        task: String,
        question: String,
        calls: List<String>,
        options: Set<String>,
        kind: String = "",
        variables: Map<String, String> = emptyMap(),
    ): Boolean {
        var intent = when (rule.intentKind) {
            "task_word" -> words(task).let { tokens -> rule.intentValues.any { it in tokens } }
            "question_word" -> words(question).let { tokens -> rule.intentValues.any { it in tokens } }
            "task_bigram" -> words(task).zipWithNext { a, b -> a + "_" + b }.toSet()
                .let { bigrams -> rule.intentValues.any { it in bigrams } }
            "mission_kind" -> kind in rule.intentValues
            "variable_value" -> rule.variable?.let { variables[it] } in rule.intentValues
            else -> false
        }
        if (intent && rule.intentNone.isNotEmpty()) {
            intent = (words(task) + words(question)).none { it in rule.intentNone }
        }
        // A 'by <word>' / 'on <word>' clause whose method word is not in the
        // rule's valid list cancels the intent: ANY non-valid method counts
        // as a mode mention instead of "no mode mentioned".
        if (intent && rule.intentNoneBy.isNotEmpty()) {
            val valid = rule.intentNoneBy.toSet()
            val bigrams = words(task).zipWithNext { a, b -> a + "_" + b }
            intent = bigrams.none { big ->
                (big.startsWith("by_") || big.startsWith("on_")) && big.substringAfter("_") !in valid
            }
        }
        val progress = when (rule.progressKind) {
            "last_call" -> calls.lastOrNull() == rule.progressValue
            "history_has" -> rule.progressValue in calls
            "history_not_has" -> rule.progressValue !in calls
            "always" -> true
            "variable_empty" -> variables[rule.variable.orEmpty()].isNullOrBlank()
            "variable_set" -> !variables[rule.variable.orEmpty()].isNullOrBlank()
            "last_after" -> rule.progressValue?.split(":")?.takeIf { it.size == 2 }?.let { (last, seen) ->
                calls.lastOrNull() == last && seen in calls
            } == true
            "call_count" -> rule.progressValue?.split(":")?.takeIf { it.size == 2 }?.let { (state, n) ->
                calls.lastOrNull() == state && calls.count { it == state } == n.toIntOrNull()
            } == true
            "no_calls" -> calls.isEmpty()
            else -> false
        }
        return intent && progress && rule.decision in options
    }

    fun predict(
        rules: List<AnchorRule>,
        task: String,
        calls: List<String>,
        options: Set<String>,
        threshold: Double = DEFAULT_THRESHOLD,
        question: String = "",
        kind: String = "",
        variables: Map<String, String> = emptyMap(),
    ): AnchorPrediction {
        val matched = rules.filter { fires(it, task, question, calls, options, kind, variables) }
        val raw = LinkedHashMap<String, Double>()
        for (rule in matched) {
            if (rule.probability > (raw[rule.decision] ?: -1.0)) {
                raw[rule.decision] = rule.probability
            }
        }
        // When two DIFFERENT decisions tie at the top raw vote the engine
        // has no confident winner and abstains; rule order never breaks a
        // tie (same semantics as the Python port).
        val top = raw.values.maxOrNull() ?: 0.0
        val leaders = raw.filterValues { it == top }.keys
        val chosen = leaders.singleOrNull()
        val confidence = chosen?.let { raw.getValue(it) } ?: 0.0
        return AnchorPrediction(chosen, confidence, chosen == null || confidence < threshold, matched)
    }
}
