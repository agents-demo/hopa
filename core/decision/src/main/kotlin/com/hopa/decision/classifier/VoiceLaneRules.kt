package com.hopa.decision.classifier

/**
 * Reads the lane from the words alone, before any model runs.
 *
 * A guide marker wins over an act marker, because "open settings and show me
 * how" is a lesson with a step in it. Anything the book does not recognize
 * returns null, which means "ask the advisor", not "guess".
 */
class VoiceLaneRules(private val lanes: LanePhrases = LanePhrases.default) {
    private val guide = lanes.guide.map { Marker.of(it) }
    private val act = lanes.act.map { Marker.of(it) }

    fun classify(text: String): VoiceLane? {
        val phrase = CommandText.normalize(text)
        if (phrase.isEmpty()) {
            return null
        }
        if (guide.any { it.matches(phrase) }) {
            return VoiceLane.GUIDE
        }
        if (act.any { it.matches(phrase) }) {
            return VoiceLane.ACT
        }
        return null
    }

    /**
     * A Latin marker only matches as a whole word, so "reopen" is not "open".
     * A CJK marker runs into its neighbours, so it matches as a substring.
     */
    private class Marker(private val text: String, private val pattern: Regex?) {
        fun matches(phrase: String): Boolean {
            val pattern = this.pattern
            return if (pattern == null) phrase.contains(text) else pattern.containsMatchIn(phrase)
        }

        companion object {
            private val latin = Regex("[a-z0-9 ]+")

            fun of(marker: String): Marker {
                val text = marker.lowercase()
                val pattern = if (latin.matches(text)) {
                    Regex("(?<![a-z0-9])" + Regex.escape(text) + "(?![a-z0-9])")
                } else {
                    null
                }
                return Marker(text, pattern)
            }
        }
    }
}
