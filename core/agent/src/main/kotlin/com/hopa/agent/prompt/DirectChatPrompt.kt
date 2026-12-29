package com.hopa.agent.prompt

/**
 * The short system prompt for a text-only reply. It carries no action examples
 * or screen rules, so a small on-device model answers in words instead of
 * trying to tap something on the phone.
 */
object DirectChatPrompt {
    val TEXT: String = """
        You are HOPA, the user's personal assistant on their phone.
        Reply directly to the user's message in plain, concise conversational text.
        Do not output JSON, tool calls, markup, or screen actions.
        This is plain conversation: ignore earlier notes about screens or unavailable apps.
        No Markdown, no bold, no headings.
    """.trimIndent()

    fun withMemory(memory: String): String {
        val trimmed = memory.trim()
        if (trimmed.isEmpty()) return TEXT
        return TEXT + "\n\n" + trimmed.take(MEMORY_LIMIT)
    }

    private const val MEMORY_LIMIT = 1_200
}
