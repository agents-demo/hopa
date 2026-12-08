package com.hopa.capabilities.creative

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class AlphaMaskTest {
    /** A 10x10 mask with a 2x2 blob at (1,1) and a single pixel at (8,8). */
    private fun mask(): ByteArray {
        val data = ByteArray(100)
        listOf(1 to 1, 2 to 1, 1 to 2, 2 to 2).forEach { (x, y) ->
            data[y * 10 + x] = 255.toByte()
        }
        data[8 * 10 + 8] = 255.toByte()
        return data
    }

    @Test
    fun `coverage counts the subject only`() {
        val coverage = AlphaMask.coverage(mask())
        assertEquals(5f / 100f, coverage, 0.001f)
    }

    @Test
    fun `bounds includes both blobs`() {
        val bounds = AlphaMask.bounds(mask(), 10, 10)
        assertNotNull(bounds)
        assertEquals(1, bounds!!.left)
        assertEquals(9, bounds.right)
    }

    @Test
    fun `keep largest drops the stray pixel`() {
        val cleaned = AlphaMask.keepLargest(mask(), 10, 10)
        assertEquals(4f / 100f, AlphaMask.coverage(cleaned), 0.001f)
        assertNull(AlphaMask.bounds(cleaned, 10, 10)?.takeIf { it.right > 5 })
    }

    @Test
    fun `erode shrinks and dilate grows`() {
        val mask = mask()
        val eroded = AlphaMask.erode(mask, 10, 10, 1)
        val dilated = AlphaMask.dilate(mask, 10, 10, 1)
        assertTrue(AlphaMask.coverage(eroded) < AlphaMask.coverage(mask))
        assertTrue(AlphaMask.coverage(dilated) > AlphaMask.coverage(mask))
    }

    @Test
    fun `feather softens the edge without moving the middle`() {
        val mask = ByteArray(25 * 25)
        for (y in 8 until 17) for (x in 8 until 17) mask[y * 25 + x] = 255.toByte()
        val soft = AlphaMask.feather(mask, 25, 25, 1)
        assertEquals(255, soft[12 * 25 + 12].toInt() and 0xFF)
        val edge = AlphaMask.bounds(soft, 25, 25, threshold = 1)
        assertNotNull(edge)
    }

    @Test
    fun `keep central prefers the middle even when the edge blob is bigger`() {
        val width = 40
        val height = 40
        val mask = ByteArray(width * height)
        // A big band along the top edge.
        for (y in 0 until 6) for (x in 0 until width) mask[y * width + x] = 255.toByte()
        // A smaller square in the middle.
        for (y in 17 until 23) for (x in 17 until 23) mask[y * width + x] = 255.toByte()
        val kept = AlphaMask.keepMostCentral(mask, width, height)
        val bounds = AlphaMask.bounds(kept, width, height)
        assertNotNull(bounds)
        assertTrue(bounds!!.top >= 10, "kept the top band: $bounds")
        assertEquals(36f / 1600f, AlphaMask.coverage(kept), 0.005f)
    }

    @Test
    fun `erase removes the blob under the seed and nothing else`() {
        val width = 10
        val height = 10
        val mask = ByteArray(width * height)
        for (y in 1..3) for (x in 1..3) mask[y * width + x] = 255.toByte()
        mask[8 * width + 8] = 255.toByte()
        val erased = AlphaMask.eraseComponent(mask, width, height, 2, 2)
        assertEquals(1f / 100f, AlphaMask.coverage(erased), 0.001f)
        assertEquals(255, erased[8 * width + 8].toInt() and 0xFF)
    }

    @Test
    fun `erase on background changes nothing`() {
        val mask = ByteArray(100)
        mask[5 * 10 + 5] = 255.toByte()
        val erased = AlphaMask.eraseComponent(mask, 10, 10, 0, 0)
        assertEquals(AlphaMask.coverage(mask), AlphaMask.coverage(erased), 0.0001f)
    }

    @Test
    fun `trimap marks a band around the subject`() {
        val mask = ByteArray(25 * 25)
        for (y in 8 until 17) for (x in 8 until 17) mask[y * 25 + x] = 255.toByte()
        val trimap = AlphaMask.trimap(mask, 25, 25, bandRadius = 2)
        assertEquals(255, trimap[12 * 25 + 12].toInt() and 0xFF)
        assertEquals(0, trimap[0].toInt() and 0xFF)
        val band = trimap.count { (it.toInt() and 0xFF) == 128 }
        assertTrue(band > 0, "expected an unknown band")
    }
}
