package com.hopa.agent.turn

/**
 * Detects a request the person is only saying to the assistant, not asking it
 * to change the phone. "Say OK", a greeting or a plain question should get one
 * text answer, never a screen observation and an action loop.
 *
 * The rule is deliberately conservative: any device noun or action verb sends
 * the goal down the normal device path. A missed match costs nothing (the
 * model still answers in the loop); a wrong match could hide a real task.
 */
object TextOnlyGoal {
    private val actions = listOf(
        "open", "launch", "start", "play", "pause", "resume", "stop", "send", "text",
        "message", "call", "dial", "email", "reply to", "set", "turn", "enable",
        "disable", "toggle", "connect", "disconnect", "install", "uninstall", "delete",
        "remove", "create", "add", "edit", "rename", "move", "copy", "share", "upload",
        "download", "search", "find", "navigate", "book", "buy", "order", "pay", "scan",
        "take", "record", "tap", "click", "type", "scroll", "swipe", "press", "show",
        "read", "list", "clear", "mark", "favorite", "screenshot", "unlock", "lock",
        "открой", "запусти", "включи", "выключи", "отправь", "позвони", "напиши",
        "найди", "поставь", "удали", "создай", "добавь", "покажи", "нажми",
    )

    private val deviceWords = listOf(
        "screen", "app", "phone", "wifi", "wi-fi", "bluetooth", "battery", "alarm",
        "timer", "calendar", "event", "reminder", "notification", "contact", "photo",
        "picture", "camera", "file", "folder", "music", "song", "video", "location",
        "map", "settings", "whatsapp", "telegram", "gmail", "youtube", "chrome",
        "экран", "приложение", "телефон", "настройки", "будильник", "календарь",
        "контакт", "фото", "файл", "музыка", "карта", "сообщение",
    )

    private val directStarts = listOf(
        "say", "repeat", "tell me", "tell us", "write", "spell", "translate", "define",
        "explain", "describe", "answer", "reply", "respond", "calculate", "compute",
        "solve", "summarize", "paraphrase", "what is", "what's", "what are", "who is",
        "who's", "who are", "why ", "how ", "when ",
        "скажи", "повтори", "расскажи", "объясни", "переведи", "напиши", "ответь",
        "что такое", "кто такой", "почему", "как ",
    )

    private val smallTalk = listOf(
        "hi", "hello", "hey", "good morning", "good afternoon", "good evening",
        "thanks", "thank you", "who are you", "what can you do", "how are you",
        "привет", "здравствуй", "спасибо", "кто ты", "как дела",
    )

    fun matches(goal: String): Boolean {
        val text = goal.trim().lowercase().trimEnd('.', '!', '?', ',')
        if (text.isEmpty()) return false
        if (actions.any { hasWord(text, it) } || deviceWords.any { hasWord(text, it) }) {
            return false
        }
        if (smallTalk.any { text == it || text.startsWith("$it ") || text.startsWith("$it,") }) {
            return true
        }
        if (directStarts.any { start ->
                text == start.trim() || text.startsWith(start) && boundaryAfter(text, start)
            }
        ) {
            // "Say hi to mom" is a message task, not an echo.
            if (text.startsWith("say ") && Regex("""\b(to|on|via)\s+""").containsMatchIn(text)) {
                return false
            }
            return true
        }
        if (!text.endsWith("?")) return false
        return text.startsWith("is ") ||
            text.startsWith("are ") ||
            text.startsWith("can ") ||
            text.startsWith("do ") ||
            text.startsWith("does ")
    }

    private fun hasWord(text: String, word: String): Boolean =
        Regex("(?<![\\p{L}\\p{N}])${Regex.escape(word)}(?![\\p{L}\\p{N}])")
            .containsMatchIn(text)

    private fun boundaryAfter(text: String, phrase: String): Boolean {
        if (text.length == phrase.trim().length) return true
        val next = text.getOrNull(phrase.trim().length) ?: return true
        return !next.isLetterOrDigit()
    }
}
