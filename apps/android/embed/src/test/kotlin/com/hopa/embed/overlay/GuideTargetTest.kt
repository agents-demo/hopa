package com.hopa.embed.overlay

import com.hopa.contracts.wire.Action
import com.hopa.contracts.wire.Observation
import com.hopa.contracts.wire.ObservationNode
import com.hopa.contracts.wire.ScreenSize
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class GuideTargetTest {
    private fun observation(tree: ObservationNode) = Observation(
        id = "obs",
        timestamp = 0L,
        screenSize = ScreenSize(width = 0, height = 0),
        tree = tree,
    )

    @Test
    fun `an x y point returns null so the caller highlights a point`() {
        val action = Action(kind = "ui.tap", x = 100, y = 200)
        val result = GuideTarget.find(action, observation(ObservationNode(ref = "root")))
        assertNull(result)
    }

    @Test
    fun `matches the root ref`() {
        val action = Action(kind = "ui.tap", ref = "root")
        val tree = ObservationNode(ref = "root", bounds = listOf(0, 0, 10, 10))
        assertEquals(tree, GuideTarget.find(action, observation(tree)))
    }

    @Test
    fun `matches a nested ref`() {
        val nested = ObservationNode(ref = "c", bounds = listOf(5, 5, 20, 20))
        val tree = ObservationNode(
            ref = "root",
            children = listOf(
                ObservationNode(ref = "a"),
                ObservationNode(ref = "b", children = listOf(nested)),
            ),
        )
        assertEquals(nested, GuideTarget.find(Action(kind = "ui.tap", ref = "c"), observation(tree)))
    }

    @Test
    fun `a ref that matches nothing returns null`() {
        val tree = ObservationNode(ref = "root", children = listOf(ObservationNode(ref = "a")))
        assertNull(GuideTarget.find(Action(kind = "ui.tap", ref = "missing"), observation(tree)))
    }

    @Test
    fun `a missing ref without a point returns null`() {
        val tree = ObservationNode(ref = "root")
        assertNull(GuideTarget.find(Action(kind = "ui.tap"), observation(tree)))
    }

    @Test
    fun `bounds returns the node bounds`() {
        val node = ObservationNode(ref = "a", bounds = listOf(1, 2, 3, 4))
        assertEquals(listOf(1, 2, 3, 4), GuideTarget.bounds(node))
    }

    @Test
    fun `bounds is null for a null node`() {
        assertNull(GuideTarget.bounds(null))
    }
}
