package com.hopa.capabilities.accessibility.tree

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class SparseOcrPolicyTest {

    @Test
    fun only_a_blind_tree_is_read() {
        assertTrue(SparseOcrPolicy.shouldRead(""))
        assertTrue(SparseOcrPolicy.shouldRead("a".repeat(SparseOcrPolicy.TREE_LIMIT - 1)))
        assertFalse(SparseOcrPolicy.shouldRead("a".repeat(SparseOcrPolicy.TREE_LIMIT)))
        assertFalse(SparseOcrPolicy.shouldRead("a".repeat(500)))
    }

    @Test
    fun a_large_image_is_read_even_when_the_toolbar_has_text() {
        val toolbar = "expenses.jpg Rotate Properties More options Toggle favorite Edit Share Delete " +
            "Slideshow Print Resize Show on map Open with Copy to Move to Rename Hide"
        assertFalse(SparseOcrPolicy.shouldRead(toolbar))
        assertTrue(SparseOcrPolicy.shouldRead(toolbar, largeImage = true))
    }

    @Test
    fun the_ocr_text_is_marked_and_appended() {
        assertEquals(
            "OCR TEXT:\nHello",
            SparseOcrPolicy.merge("", "Hello"),
        )
        assertEquals(
            "Camera\n\nOCR TEXT:\nHello",
            SparseOcrPolicy.merge("Camera\n", "Hello"),
        )
    }

    @Test
    fun blank_ocr_leaves_the_tree_alone() {
        assertEquals("Camera", SparseOcrPolicy.merge("Camera", ""))
        assertEquals("Camera", SparseOcrPolicy.merge("Camera", "   \n"))
    }

    @Test
    fun a_blocked_capture_is_stated_once() {
        val once = SparseOcrPolicy.blocked("Camera")
        assertTrue(once.contains(SparseOcrPolicy.BLOCKED_NOTE))
        assertEquals(once, SparseOcrPolicy.blocked(once))
    }

    @Test
    fun the_merged_text_is_capped() {
        val merged = SparseOcrPolicy.merge("tree", "x".repeat(20_000))
        assertEquals(SparseOcrPolicy.MAX_OBSERVATION_CHARS, merged.length)
        assertTrue(merged.startsWith("tree\n\nOCR TEXT:\n"))
    }
}
