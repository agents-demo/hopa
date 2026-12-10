package com.hopa.decision.classifier

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * The markers that tell a spoken request's lane apart, kept in a resource so
 * the Kotlin source stays English. A guide marker teaches a task; an act marker
 * asks for the task to be done. [english] is a safety net for a build that lost
 * the resource, where guessing the wrong lane is better than crashing a turn.
 */
@Serializable
data class LanePhrases(
    val version: Int = 1,
    val guide: List<String> = emptyList(),
    val act: List<String> = emptyList(),
) {
    companion object {
        private const val RESOURCE = "/com/hopa/decision/classifier/lanes.json"

        private val json = Json { ignoreUnknownKeys = true }

        /** One instance for every caller that wants the shipped book. */
        val default: LanePhrases by lazy { load() }

        fun load(): LanePhrases {
            val stream = LanePhrases::class.java.getResourceAsStream(RESOURCE)
                ?: return english()
            return runCatching {
                stream.use {
                    json.decodeFromString<LanePhrases>(it.readBytes().decodeToString())
                }
            }.getOrDefault(english())
        }

        /** English-only fallback; the markers still classify a simple phrase. */
        fun english(): LanePhrases = LanePhrases(
            guide = listOf(
                "show me how",
                "how do i",
                "how to",
                "teach me",
                "walk me through",
                "guide me",
                "explain",
                "where do i",
                "help me understand",
            ),
            act = listOf(
                "open",
                "launch",
                "send",
                "find",
                "call",
                "buy",
                "play",
                "book",
                "install",
                "activate",
                "turn on",
                "search",
                "download",
                "order",
            ),
        )
    }
}
