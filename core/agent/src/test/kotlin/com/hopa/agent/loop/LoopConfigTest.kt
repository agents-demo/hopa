package com.hopa.agent.loop

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class LoopConfigTest {
    @Test
    fun `the core default step budget is 50`() {
        assertEquals(50, LoopConfig().maxSteps)
    }
}
