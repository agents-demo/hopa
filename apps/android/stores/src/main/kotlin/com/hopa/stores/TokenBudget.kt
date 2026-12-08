package com.hopa.stores

import java.io.File

/**
 * A per-turn and per-day token cap. The daily count is persisted because a turn
 * does not survive the process, and the person should not discover a bill the
 * next morning. A cap of zero means "no cap" for that dimension.
 *
 * The budget refuses before a turn that would start over the daily cap. The
 * per-turn cap is enforced by the turn loop after each model reply, so a loop
 * cannot quietly spend several times the cap in one goal.
 */
class TokenBudget(
    private val file: File? = null,
    val perTurn: Int = 500_000,
    val perDay: Int = 2_000_000,
) {
    private var day: Long = Long.MIN_VALUE
    private var today: Int = 0

    data class Usage(
        val today: Int,
        val perTurn: Int,
        val perDay: Int,
    ) {
        val warning: Boolean get() = perDay > 0 && today.toLong() * 5 >= perDay.toLong() * 4
    }

    data class Gate(
        val allowed: Boolean,
        val usage: Usage,
        val reason: String = "",
    )

    /** True and the current usage, or false with a sentence the person can read. */
    fun gate(at: Long = System.currentTimeMillis()): Gate {
        loadFor(at)
        val usage = Usage(today, perTurn, perDay)
        if (perDay <= 0 || today < perDay) {
            return Gate(true, usage)
        }
        return Gate(
            allowed = false,
            usage = usage,
            reason = "The daily token budget ($perDay) is used. It resets tomorrow.",
        )
    }

    /** Count what a finished turn spent; returns the new daily usage. */
    fun record(tokens: Int, at: Long = System.currentTimeMillis()): Usage {
        loadFor(at)
        if (tokens > 0) {
            today += tokens
            save()
        }
        return Usage(today, perTurn, perDay)
    }

    fun usage(at: Long = System.currentTimeMillis()): Usage {
        loadFor(at)
        return Usage(today, perTurn, perDay)
    }

    /** Forget the saved count; the next turn starts a fresh day. */
    fun clear() {
        today = 0
        day = Long.MIN_VALUE
        runCatching { file?.delete() }
    }

    private fun loadFor(at: Long) {
        val key = at / DAY_MS
        if (key == day) {
            return
        }
        day = key
        today = readDay(key)
    }

    private fun readDay(key: Long): Int {
        val saved = runCatching { file?.takeIf { it.exists() }?.readText() }.getOrNull()
            ?: return 0
        val parts = saved.trim().split('\t')
        if (parts.size != 2) {
            return 0
        }
        val savedDay = parts[0].toLongOrNull() ?: return 0
        val savedTokens = parts[1].toIntOrNull() ?: return 0
        return if (savedDay == key) savedTokens.coerceAtLeast(0) else 0
    }

    private fun save() {
        runCatching {
            file?.parentFile?.mkdirs()
            file?.writeText("$day\t$today")
        }
    }

    private companion object {
        const val DAY_MS = 86_400_000L
    }
}
