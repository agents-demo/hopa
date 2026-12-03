package com.hopa.catalog.routing

/**
 * Detects a request that explicitly asks for a declared app function. Such a
 * request must reach the model with the typed catalogue, not be answered by an
 * instant command or a stored graph ("Opened Alarms" says nothing about the
 * function's result).
 */
object AppFunctionIntent {

    private val PHRASES = listOf(
        "app function",
        "typed function",
        "function call",
        "call the function",
        "invoke the function",
        "use the function",
    )

    fun asks(goal: String): Boolean {
        val text = goal.lowercase()
        if (PHRASES.any { text.contains(it) }) {
            return true
        }
        return text.contains("function") &&
            (text.contains("call") || text.contains("invoke") || text.contains("use"))
    }
}
