package com.hopa.agent.decision.hybrid

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class HybridImageTilesTest {

    @Test
    fun computeTileTarget_matches_hopa_reference_dimensions() {
        assertEquals(608 to 1280, HybridImageTiles.computeTileTarget(1080, 2400))
        assertEquals(608 to 1280, HybridImageTiles.computeTileTarget(1440, 3200))
        assertEquals(608 to 1280, HybridImageTiles.computeTileTarget(720, 1600))
        assertEquals(864 to 896, HybridImageTiles.computeTileTarget(1080, 1080))
        assertEquals(512 to 512, HybridImageTiles.computeTileTarget(300, 300))
        assertEquals(1280 to 608, HybridImageTiles.computeTileTarget(2400, 1080))
    }

    @Test
    fun computeTileTarget_respects_alignment_and_pixel_budget() {
        val (w, h) = HybridImageTiles.computeTileTarget(1080, 2400)
        assertEquals(0, w % HybridImageTiles.DEFAULT_PATCH_ALIGN)
        assertEquals(0, h % HybridImageTiles.DEFAULT_PATCH_ALIGN)
        assertTrue(w.toLong() * h.toLong() <= HybridImageTiles.DEFAULT_MAX_PIXELS)
        assertTrue(w.toLong() * h.toLong() >= HybridImageTiles.DEFAULT_MIN_PIXELS)
    }
}
