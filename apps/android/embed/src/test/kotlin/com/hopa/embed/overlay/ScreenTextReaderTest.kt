package com.hopa.embed.overlay

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ScreenTextReaderTest {
    @Test
    fun `builds app label and visible texts in reading order`() {
        val reader = ScreenTextReader {
            listOf(
                ScreenTextNode(
                    text = "Recipe",
                    children = listOf(
                        ScreenTextNode(text = "Flour"),
                        ScreenTextNode(description = "Add ingredient"),
                    ),
                ),
            )
        }

        assertEquals("Recipe app\nRecipe\nFlour\nAdd ingredient", reader.read("Recipe app"))
    }

    @Test
    fun `password and sensitive nodes are skipped with their subtrees`() {
        val reader = ScreenTextReader {
            listOf(
                ScreenTextNode(
                    text = "Login",
                    children = listOf(
                        ScreenTextNode(text = "secret-password", password = true),
                        ScreenTextNode(text = "card 4242", sensitive = true),
                        ScreenTextNode(description = "Username"),
                    ),
                ),
            )
        }

        val text = reader.read(null)!!

        assertEquals("Login\nUsername", text)
        assertFalse(text.contains("secret"))
        assertFalse(text.contains("4242"))
    }

    @Test
    fun `text is capped at 4000 characters`() {
        val reader = ScreenTextReader {
            listOf(ScreenTextNode(text = "a".repeat(5_000)))
        }

        val text = reader.read(null)!!

        assertEquals(ScreenTextReader.MAX_CHARS, text.length)
        assertEquals(4_000, text.length)
    }

    @Test
    fun `an unreadable screen returns null`() {
        assertNull(ScreenTextReader { null }.read("App"))
        assertNull(ScreenTextReader { emptyList() }.read(null))
    }

    @Test
    fun `empty texts are omitted`() {
        val reader = ScreenTextReader {
            listOf(ScreenTextNode(text = "  ", description = "Go"))
        }
        assertTrue(reader.read("App") == "App\nGo")
    }
}
