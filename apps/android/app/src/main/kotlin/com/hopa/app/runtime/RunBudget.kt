package com.hopa.app.runtime

/**
 * How long a turn may run. The overlay pins a run to one app on the screen the
 * person is watching, so an ask there may carry its own budget; every other
 * caller keeps today's defaults exactly.
 */
object RunBudget {
    /** The budget a run carries, or the default for a typed/chained vs single-app turn. */
    fun timeoutMillis(typed: Boolean, chained: Boolean, budgetMillis: Long?): Long =
        budgetMillis ?: if (typed || chained) 180_000 else 120_000
}
