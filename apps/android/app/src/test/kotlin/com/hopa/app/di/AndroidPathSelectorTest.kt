package com.hopa.app.di

import com.hopa.agent.action.PathTier
import com.hopa.contracts.wire.Action
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class AndroidPathSelectorTest {
    private val selector = AndroidPathSelector()

    @Test
    fun `a deep link and a calendar intent are recorded as intent`() {
        assertEquals(
            PathTier.INTENT,
            selector.choose(Action(kind = "system.openLink", url = "https://example.com")).tier,
        )
        assertEquals(PathTier.INTENT, selector.choose(Action(kind = "system.addEvent")).tier)
    }

    @Test
    fun `uia and input actions keep their own tiers`() {
        assertEquals(PathTier.UIA, selector.choose(Action(kind = "ui.tap", ref = "e1")).tier)
        assertEquals(PathTier.INPUT, selector.choose(Action(kind = "ui.tap", x = 1, y = 2)).tier)
        assertEquals(PathTier.UIA, selector.choose(Action(kind = "ui.type", ref = "e2", text = "x")).tier)
        assertEquals(PathTier.INPUT, selector.choose(Action(kind = "ui.type", text = "x")).tier)
        assertEquals(PathTier.API, selector.choose(Action(kind = "system.setTimer")).tier)
    }
}
