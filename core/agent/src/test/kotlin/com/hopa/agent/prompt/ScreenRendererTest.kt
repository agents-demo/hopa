package com.hopa.agent.prompt

import com.hopa.contracts.wire.Observation
import com.hopa.contracts.wire.ObservationNode
import com.hopa.contracts.wire.ScreenSize
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ScreenRendererTest {
    @Test
    fun `controls show their refs, bounds and switch state`() {
        val observation = Observation(
            id = "obs",
            timestamp = 1L,
            screenSize = ScreenSize(1080, 2400),
            text = "Wi-Fi",
            tree = ObservationNode(
                type = "root",
                children = listOf(
                    ObservationNode(type = "LinearLayout", clickable = false),
                    ObservationNode(
                        ref = "e2",
                        type = "Switch",
                        description = "Wi-Fi",
                        bounds = listOf(820, 400, 1040, 520),
                        clickable = true,
                        checked = false,
                    ),
                ),
            ),
        )

        val text = ScreenRenderer().render(observation)

        assertTrue(text.contains("SCREEN TREE:"))
        assertTrue(text.contains("e2 Switch Wi-Fi [820,400,1040,520]"))
        assertTrue(text.contains("clickable"))
        assertTrue(text.contains("OFF"))
        assertFalse(text.contains("LinearLayout"))
    }
}
