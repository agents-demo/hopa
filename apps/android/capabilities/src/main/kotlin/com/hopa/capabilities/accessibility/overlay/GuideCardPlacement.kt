package com.hopa.capabilities.accessibility.overlay

/**
 * Pure placement math for the guide card, free of Android so the host unit
 * tests drive it directly.
 *
 * The guide's highlight frames the step's target, so the card that names the
 * step must not sit on top of it. [y] picks the nearest vertical position that
 * clears the target, preferring the caller's [preferredY] and falling back to
 * just above, then just below, then whichever edge has more room.
 */
object GuideCardPlacement {
    /**
     * The nearest vertical position for the card that does not overlap the
     * guide target: [preferredY] when that already clears it, otherwise just
     * above the target, otherwise just below, otherwise the roomier edge.
     * All values are screen pixels; [gap] is kept between card and target.
     */
    fun y(
        preferredY: Int,
        cardHeight: Int,
        targetTop: Int,
        targetBottom: Int,
        screenHeight: Int,
        gap: Int,
    ): Int {
        val maxY = (screenHeight - cardHeight).coerceAtLeast(0)
        val bandTop = (targetTop - gap).coerceIn(0, screenHeight)
        val bandBottom = (targetBottom + gap).coerceIn(0, screenHeight)

        fun clears(candidate: Int): Boolean =
            candidate + cardHeight <= bandTop || candidate >= bandBottom

        val current = preferredY.coerceIn(0, maxY)
        if (clears(current)) return current

        val above = (targetTop - gap - cardHeight).coerceIn(0, maxY)
        if (clears(above)) return above

        val below = (targetBottom + gap).coerceIn(0, maxY)
        if (clears(below)) return below

        val aboveRoom = bandTop
        val belowRoom = screenHeight - bandBottom
        return if (aboveRoom >= belowRoom) 0 else maxY
    }
}
