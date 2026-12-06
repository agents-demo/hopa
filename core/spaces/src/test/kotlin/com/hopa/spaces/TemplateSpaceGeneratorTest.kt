package com.hopa.spaces

import com.hopa.contracts.model.ModelPort
import com.hopa.contracts.model.ModelReply
import com.hopa.contracts.model.ModelRequest
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class TemplateSpaceGeneratorTest {
    @Test
    fun `tic-tac-toe uses a complete local board`() = runBlocking {
        val draft = TemplateSpaceGenerator(exploding()).generate("Build tic-tac-toe against a simple AI")

        assertEquals("Tic-Tac-Toe", draft.title)
        assertNull(SpaceValidator.problem(draft.html))
        assertEquals(9, Regex("class=\"cell\"").findAll(draft.html).count())
        assertTrue(draft.html.contains("addEventListener"))
    }

    @Test
    fun `memory and mole use their own templates`() = runBlocking {
        val generator = TemplateSpaceGenerator(exploding())
        val memory = generator.generate("A memory card game with emoji")
        val mole = generator.generate("A 60-second tap-the-mole game")

        assertEquals("Emoji Match", memory.title)
        assertTrue(memory.html.contains("id=\"board\""))
        assertEquals("Mole Rush", mole.title)
        assertTrue(mole.html.contains("id=\"field\""))
        assertTrue(mole.html.contains("id=\"start\""))
    }

    @Test
    fun `an unknown prompt still uses the model`() = runBlocking {
        val page = "<!doctype html><html><body><button>model</button></body></html>"
        val draft = TemplateSpaceGenerator(
            ModelSpaceGenerator(
                object : ModelPort {
                    override suspend fun complete(request: ModelRequest): ModelReply = ModelReply(page)
                },
            ),
        ).generate("a space shooter")

        assertTrue(draft.html.contains("<button>model</button>"))
    }

    private fun exploding(): SpaceGenerator = object : SpaceGenerator {
        override suspend fun generate(prompt: String, onStage: (SpaceStage) -> Unit): SpaceDraft {
            error("the model must not be called for a template")
        }
    }
}
