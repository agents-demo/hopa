package com.hopa.capabilities.accessibility.overlay

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class GuideCardPlacementTest {

    @Test
    fun `a card that already clears the target stays put`() {
        val y = GuideCardPlacement.y(200, 300, 1000, 1100, 2000, 8)

        assertEquals(200, y)
        assertClears(y, 300, 1000, 1100, 2000, 8)
    }

    @Test
    fun `a card over the target moves above it`() {
        val y = GuideCardPlacement.y(700, 300, 1000, 1100, 2000, 8)

        assertEquals(692, y)
        assertClears(y, 300, 1000, 1100, 2000, 8)
    }

    @Test
    fun `no room above puts the card below`() {
        val y = GuideCardPlacement.y(50, 300, 100, 180, 2000, 8)

        assertEquals(188, y)
        assertClears(y, 300, 100, 180, 2000, 8)
    }

    @Test
    fun `a target that fills the screen uses the roomier edge`() {
        val y = GuideCardPlacement.y(950, 300, 100, 1900, 2000, 8)

        assertEquals(0, y)
        assertClears(y, 300, 100, 1900, 2000, 8)
    }

    @Test
    fun `a card taller than the screen is pinned to the top`() {
        val y = GuideCardPlacement.y(0, 600, 100, 200, 500, 8)

        assertEquals(0, y)
        assertClears(y, 600, 100, 200, 500, 8)
    }

    @Test
    fun `a card just below the top edge is moved below the target`() {
        val y = GuideCardPlacement.y(0, 300, 100, 180, 2000, 8)

        assertEquals(188, y)
        assertClears(y, 300, 100, 180, 2000, 8)
    }

    /**
     * The card must never cover the target: it either ends at or before
     * `targetTop - gap`, or starts at or after `targetBottom + gap`. The only
     * exception is a card taller than the space on both sides, where no
     * position can clear the target.
     */
    private fun assertClears(
        y: Int,
        cardHeight: Int,
        targetTop: Int,
        targetBottom: Int,
        screenHeight: Int,
        gap: Int,
    ) {
        val endsAbove = y + cardHeight <= targetTop - gap
        val startsBelow = y >= targetBottom + gap
        val cannotFit =
            cardHeight > targetTop - gap && cardHeight > screenHeight - targetBottom - gap
        assertTrue(endsAbove || startsBelow || cannotFit)
    }
}
