package com.hopa.embed

/**
 * Bounds one service instance's foreground lifetime from its first start.
 *
 * A shortService's clock starts at the first foreground call; later start
 * commands must not extend it while the host app is paused.
 */
internal class RunForegroundBudget(
    private val limitMillis: Long,
) {
    private var startedAt: Long? = null

    /** True only on the first call; later starts keep the original deadline. */
    fun begin(nowMillis: Long): Boolean {
        if (startedAt != null) return false
        startedAt = nowMillis
        return true
    }

    fun remainingMillis(nowMillis: Long): Long? = startedAt?.let { start ->
        (start + limitMillis - nowMillis).coerceAtLeast(0L)
    }

    fun expired(nowMillis: Long): Boolean = remainingMillis(nowMillis)?.let { it <= 0L } ?: false
}
