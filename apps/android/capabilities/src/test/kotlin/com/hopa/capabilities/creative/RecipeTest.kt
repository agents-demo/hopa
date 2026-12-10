package com.hopa.capabilities.creative

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class RecipeTest {
    private fun recipe() = CreativeRecipe.initial(sourceHash = "abc", style = CreativeStyle.PAPER)

    @Test
    fun `round trips through json`() {
        val original = recipe().copy(
            crop = RecipeCrop(0.1f, 0.1f, 0.9f, 0.9f),
            strokes = listOf(
                BrushStroke(BrushMode.ADD, 0.02f, listOf(RecipePoint(0.5f, 0.5f))),
            ),
        )
        val decoded = RecipeCodec.decode(RecipeCodec.encode(original)).getOrThrow()
        assertEquals(original, decoded)
    }

    @Test
    fun `rejects an unknown version`() {
        val text = RecipeCodec.encode(recipe()).replace("\"version\":1", "\"version\":99")
        assertTrue(RecipeCodec.decode(text).isFailure)
    }

    @Test
    fun `rejects a blank source`() {
        assertTrue(runCatching { CreativeRecipe.initial(sourceHash = " ") }.isFailure)
    }

    @Test
    fun `style change keeps the source`() {
        val changed = recipe().withStyle(CreativeStyle.CLEAR)
        assertEquals("abc", changed.sourceHash)
        assertEquals(CreativeStyle.CLEAR, changed.style)
    }

    @Test
    fun `export defaults are sane`() {
        assertEquals(2048, ExportSpec().maxEdge)
        assertEquals(ExportFormat.PNG, ExportSpec().format)
    }

    @Test
    fun `source hash is stable and short`() {
        val first = RecipeCodec.sourceHash("hello".toByteArray())
        val second = RecipeCodec.sourceHash("hello".toByteArray())
        assertEquals(first, second)
        assertTrue(first.length < 17)
    }
}
