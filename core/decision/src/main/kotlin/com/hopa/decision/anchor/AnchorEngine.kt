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
    ): Boolean {
        val intent = when (rule.intentKind) {
            "task_word" -> words(task).let { tokens -> rule.intentValues.any { it in tokens } }
            "question_word" -> words(question).let { tokens -> rule.intentValues.any { it in tokens } }
            "task_bigram" -> words(task).zipWithNext { a, b -> a + "_" + b }.toSet()
                .let { bigrams -> rule.intentValues.any { it in bigrams } }
            "mission_kind" -> kind in rule.intentValues
            else -> false
        } && (rule.intentNone.isEmpty() || (words(task) + words(question)).none { it in rule.intentNone })
        val progress = when (rule.progressKind) {
            "last_call" -> calls.lastOrNull() == rule.progressValue
            "history_has" -> rule.progressValue in calls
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
    ): AnchorPrediction {
        val matched = rules.filter { fires(it, task, question, calls, options, kind) }
        val raw = LinkedHashMap<String, Double>()
        for (rule in matched) {
            if (rule.probability > (raw[rule.decision] ?: -1.0)) {
                raw[rule.decision] = rule.probability
            }
        }
        // ties keep rule order: the first state to reach the top vote wins
        var chosen: String? = null
        for ((decision, p) in raw) {
            if (chosen == null || p > raw.getValue(chosen)) {
                chosen = decision
            }
        }
        val confidence = chosen?.let { raw.getValue(it) } ?: 0.0
        return AnchorPrediction(chosen, confidence, chosen == null || confidence < threshold, matched)
    }
}
