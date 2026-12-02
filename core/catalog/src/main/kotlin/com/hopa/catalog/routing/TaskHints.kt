package com.hopa.catalog.routing

/**
 * What kind of task the goal describes, and which words in an app's catalogue
 * entry make it a candidate.
 *
 * The direct router needs the app's name in the sentence ("open Uber"). This
 * adds the common classes where the person names the task, not the app ("get a
 * taxi"), so a known app can still be suggested. It is a heuristic, not a model:
 * a tie still asks.
 */
internal object TaskHints {

    data class Hint(val id: String, val terms: List<String>)

    private val HINTS = listOf(
        Hint("taxi", listOf("taxi", "cab", "ride", "uber", "bolt", "yandex", "gett", "indriver")),
        Hint("food", listOf("food", "delivery", "pizza", "sushi", "wolt", "ubereats", "doordash", "deliveroo")),
        Hint("hotel", listOf("hotel", "stay", "booking", "airbnb", "hostel")),
        Hint("message", listOf("message", "chat", "whatsapp", "telegram", "sms")),
        Hint("maps", listOf("map", "route", "navigate", "waze", "maps")),
        Hint("music", listOf("music", "song", "playlist", "spotify")),
    )

    fun forGoal(text: String): Hint? =
        HINTS.firstOrNull { hint -> hint.terms.any { text.contains(it) } }

    /**
     * How strongly [target] looks like an app for [hint]. A task hit weighs a
     * little more than a short direct name so "get a taxi" can reach an entry
     * whose purpose says "book a ride".
     */
    fun score(target: RouteTarget, hint: Hint): Int {
        val haystack = (
            listOf(target.name, target.display, target.purpose, target.bundle) +
                target.aliases + target.actions
            ).joinToString(" ").lowercase()
        val hit = hint.terms.firstOrNull { haystack.contains(it) } ?: return 0
        return 2 + hit.length
    }
}
