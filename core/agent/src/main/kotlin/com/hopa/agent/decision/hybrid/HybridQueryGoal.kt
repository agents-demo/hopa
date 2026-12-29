package com.hopa.agent.decision.hybrid

import com.hopa.contracts.wire.Observation
import com.hopa.contracts.wire.ObservationNode

/**
 * Classifies AndroidWorld goals as read-only query (answer) tasks vs UI-action
 * tasks and accumulates deduplicated visible screen text across scrolls.
 *
 * Mirrors `hopa/integrations/androidworld/query_goal.py`: mmBERT has no "answer"
 * candidate, so query goals route to the local VLM once the app is open (`step >= 1`).
 */
object HybridQueryGoal {
    private val QUERY_LEAD = Regex(
        """^(what|when|where|who|how many|how much|which|is|are|do|does|did|why)\b""",
        RegexOption.IGNORE_CASE,
    )
    private val ANSWER_PHRASE = Regex(
        """(answer with|express your answer|format your answer|answer as|answer the question)""",
        RegexOption.IGNORE_CASE,
    )

    fun isQueryGoal(goal: String): Boolean {
        val g = goal.trim()
        return g.isNotEmpty() && (ANSWER_PHRASE.containsMatchIn(g) || QUERY_LEAD.containsMatchIn(g))
    }
}

/**
 * Accumulates unique visible text lines across screens during a query/QA goal
 * so the local VLM can answer accurately after scrolling past earlier items.
 */
class QueryObservationBuffer(
    private val maxLines: Int = 60,
    private val maxChars: Int = 1_200,
) {
    private val seen = LinkedHashSet<String>()

    fun reset() {
        seen.clear()
    }

    fun observe(obs: Observation?) {
        if (obs == null) return
        fun walk(node: ObservationNode, depth: Int) {
            if (depth > 32 || seen.size >= maxLines) return
            if (!node.visible) return
            val t = node.text.trim().replace(Regex("\\s+"), " ")
            if (t.length in 2..120) {
                seen += t
            }
            for (c in node.children) {
                if (seen.size >= maxLines) return
                walk(c, depth + 1)
            }
        }
        walk(obs.tree, 0)
    }

    fun summary(): String {
        if (seen.isEmpty()) return ""
        val sb = StringBuilder()
        for (line in seen) {
            if (sb.isNotEmpty()) sb.append(" | ")
            if (sb.length + line.length > maxChars) {
                val room = maxChars - sb.length
                if (room > 3) sb.append(line.take(room))
                break
            }
            sb.append(line)
        }
        return sb.toString()
    }
}
