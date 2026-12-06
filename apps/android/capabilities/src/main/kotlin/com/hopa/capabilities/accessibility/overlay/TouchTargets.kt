package com.hopa.capabilities.accessibility.overlay

/**
 * The smallest comfortable hit area, in dp, independent of a control's visual
 * size: a 36dp send circle keeps its look and still gets a 48dp target.
 */
object TouchTargets {
    const val MIN_DP = 48

    fun around(visualDp: Int): Int = maxOf(visualDp, MIN_DP)
}
