package com.hopa.decision.classifier

/**
 * Makes a phrase comparable: lower case, the book's letter folds, punctuation
 * to spaces, politeness removed, whitespace collapsed.
 *
 * The same function normalizes the app labels the classifier matches against,
 * so two spellings of one label become one string.
 */
object CommandText {
    private val punctuation = Regex("[\\p{P}]+")
    private val spaces = Regex("\\s+")

    fun normalize(text: String, phrases: CommandPhrases = CommandPhrases.default): String {
        val folded = stripPolitePrefix(fold(text, phrases), phrases)
        val plain = punctuation.replace(folded, " ")
        val polite = phrases.polite.toSet()
        val words = spaces.split(plain).filter { it.isNotEmpty() && it !in polite }
        return words.joinToString(" ")
    }

    /** Removes one polite opening such as a Chinese "please" written without a space. */
    private fun stripPolitePrefix(text: String, phrases: CommandPhrases): String {
        val value = text.trim()
        for (prefix in phrases.politePrefixes.sortedByDescending { it.length }) {
            if (value.startsWith(prefix)) {
                return value.removePrefix(prefix).trim()
            }
        }
        return value
    }

    /** Lower case plus the book's letter folds; no other normalization. */
    fun fold(text: String, phrases: CommandPhrases = CommandPhrases.default): String {
        var value = text.lowercase()
        for (rule in phrases.fold) {
            value = value.replace(rule.from, rule.to)
        }
        return value
    }
}
