package com.hopa.capabilities.accessibility.overlay

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class TouchTargetsTest {

    @Test
    fun `a small visual circle gets the minimum hit area`() {
        assertEquals(48, TouchTargets.around(36))
    }

    @Test
    fun `a control already at the minimum keeps its size`() {
        assertEquals(48, TouchTargets.around(48))
    }

    @Test
    fun `a larger control is not shrunk`() {
        assertEquals(56, TouchTargets.around(56))
    }
}
