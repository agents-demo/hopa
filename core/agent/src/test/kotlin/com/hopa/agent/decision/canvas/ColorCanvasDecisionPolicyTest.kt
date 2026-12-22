package com.hopa.agent.decision.canvas

import com.hopa.agent.decision.Decision
import com.hopa.agent.decision.DecisionInput
import com.hopa.contracts.turn.TurnContext
import com.hopa.contracts.wire.Observation
import com.hopa.contracts.wire.ObservationNode
import com.hopa.contracts.wire.ScreenSize
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ColorCanvasDecisionPolicyTest {
    private fun observation() = Observation(
        id = "obs",
        timestamp = 0,
        screenSize = ScreenSize(1080, 2400),
        app = "com.android.chrome",
        tree = ObservationNode(
            ref = "e0",
            type = "root",
            children = listOf(
                ObservationNode(
                    ref = "e12",
                    type = "TextView",
                    description = "colors #008080, #ff00ff, #000080",
                ),
                ObservationNode(
                    ref = "e14",
                    type = "Image",
                    description = "canvas blank",
                    bounds = listOf(100, 200, 700, 800),
                    clickable = true,
                ),
                ObservationNode(
                    ref = "e18",
                    type = "Button",
                    description = "color #ff0000",
                    clickable = true,
                ),
                ObservationNode(
                    ref = "e19",
                    type = "Button",
                    description = "color #008080",
                    clickable = true,
                ),
                ObservationNode(
                    ref = "e20",
                    type = "Button",
                    description = "color #ff00ff",
                    clickable = true,
                ),
                ObservationNode(
                    ref = "e21",
                    type = "Button",
                    description = "color #000080",
                    clickable = true,
                ),
                ObservationNode(ref = "e44", type = "Button", text = "Submit", clickable = true),
            ),
        ),
    )

    @Test
    fun `draws each target colour and submits`() = runBlocking {
        val policy = ColorCanvasDecisionPolicy()
        val observation = observation()
        suspend fun next(step: Int): Decision =
            policy.decide(DecisionInput(TurnContext("draw"), observation, step)).decision

        assertEquals("e19", (next(0) as Decision.Act).action.ref)
        val first = (next(1) as Decision.Act).action
        assertEquals("ui.swipe", first.kind)
        assertEquals(220, first.x)
        assertEquals(350, first.y)
        assertEquals(580, first.toX)

        assertEquals("e20", (next(2) as Decision.Act).action.ref)
        assertEquals(500, (next(3) as Decision.Act).action.y)
        assertEquals("e21", (next(4) as Decision.Act).action.ref)
        assertEquals(650, (next(5) as Decision.Act).action.y)

        val submit = next(6) as Decision.Act
        assertEquals("e44", submit.action.ref)
        assertTrue(submit.then.orEmpty().contains("submitted"))
    }

    @Test
    fun `a screen without colour controls is left to the model`() = runBlocking {
        val plain = observation().copy(tree = ObservationNode(type = "root"))
        val decision = ColorCanvasDecisionPolicy()
            .decide(DecisionInput(TurnContext("hello"), plain, 0)).decision
        assertEquals(Decision.NoPath, decision)
    }
}
