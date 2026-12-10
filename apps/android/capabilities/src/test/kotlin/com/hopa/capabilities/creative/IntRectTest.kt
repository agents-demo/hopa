package com.hopa.capabilities.creative

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class IntRectTest {
    @Test
    fun `union covers both`() {
        val union = IntRect.union(IntRect(0, 0, 10, 10), IntRect(5, 5, 20, 20))
        assertEquals(IntRect(0, 0, 20, 20), union)
    }

    @Test
    fun `grow clamps to the frame`() {
        val grown = IntRect(10, 10, 30, 30).grow(0.5f, 40, 40)
        assertEquals(0, grown.left)
        assertEquals(40, grown.right)
    }

    @Test
    fun `contains is half open`() {
        val rect = IntRect(0, 0, 4, 4)
        assertTrue(rect.contains(3, 3))
        assertTrue(!rect.contains(4, 3))
    }

    @Test
    fun `shrink keeps at least one pixel`() {
        val shrunk = IntRect(0, 0, 4, 4).shrink(0.9f)
        assertTrue(shrunk.width >= 1)
        assertTrue(shrunk.height >= 1)
    }
}
