package com.hopa.decision.classifier

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * The words the instant-command rung understands, kept in a resource so the
 * Kotlin source stays English. The shipped book carries every language the
 * product speaks; [english] is a safety net for a build that lost the resource,
 * where losing the shortcut is better than crashing a turn.
 */
@Serializable
data class CommandPhrases(
    val version: Int = 1,
    val fold: List<Fold> = emptyList(),
    val polite: List<String> = emptyList(),
    /** Polite words that run into the next word, as Chinese does. */
    val politePrefixes: List<String> = emptyList(),
    val appPrefixes: List<String> = emptyList(),
    val appSuffixes: List<String> = emptyList(),
    val launchVerbs: List<String> = emptyList(),
    val back: List<String> = emptyList(),
    val home: List<String> = emptyList(),
    val scrollDown: List<String> = emptyList(),
    val scrollUp: List<String> = emptyList(),
    val wait: List<String> = emptyList(),
) {
    /** One letter normalization, e.g. a Cyrillic yo folded to ye. */
    @Serializable
    data class Fold(val from: String, val to: String)

    companion object {
        private const val RESOURCE = "/com/hopa/decision/classifier/commands.json"

        /** One instance for the classifier and the text fold. */
        val default: CommandPhrases by lazy { load() }

        fun load(): CommandPhrases {
            val stream = CommandPhrases::class.java.getResourceAsStream(RESOURCE)
                ?: return english()
            return runCatching {
                stream.use {
                    Json { ignoreUnknownKeys = true }
                        .decodeFromString<CommandPhrases>(it.readBytes().decodeToString())
                }
            }.getOrDefault(english())
        }

        /** English-only fallback; the ordered verbs and sets still work. */
        fun english(): CommandPhrases = CommandPhrases(
            polite = listOf("please", "could", "would", "can", "you"),
            appPrefixes = listOf("app "),
            launchVerbs = listOf("open", "launch", "start"),
            back = listOf("back", "go back"),
            home = listOf("home", "go home", "home screen"),
            scrollDown = listOf("scroll down"),
            scrollUp = listOf("scroll up"),
            wait = listOf("wait", "wait a moment", "wait a second"),
        )
    }
}
