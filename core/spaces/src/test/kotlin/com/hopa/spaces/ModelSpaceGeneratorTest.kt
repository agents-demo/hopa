package com.hopa.spaces

import com.hopa.contracts.model.ModelPort
import com.hopa.contracts.model.ModelReply
import com.hopa.contracts.model.ModelRequest
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ModelSpaceGeneratorTest {
    private val page = "<!doctype html><html><head></head><body><button>Play</button></body></html>"

    /** Typed as the interface so the default intent/onStage apply. */
    private fun generator(model: ModelPort): SpaceGenerator = ModelSpaceGenerator(model)

    @Test
    fun `a fenced page is parsed and sanitized`() = runBlocking {
        val draft = generator(FakeModel("Here:\n```html\n$page\n```\n")).generate("a tap game")

        assertTrue(draft.html.startsWith("<!doctype html>"))
        assertTrue(draft.html.contains("Content-Security-Policy"))
    }

    @Test
    fun `prose around a raw page is tolerated`() = runBlocking {
        val good = "<!doctype html><html><body><button>Next</button></body></html>"
        val draft = generator(FakeModel("Sure! $good")).generate("a tracker")

        assertTrue(draft.html.contains("<button>Next</button>"))
    }

    @Test
    fun `an unsafe page is refused`() {
        val unsafe =
            "<!doctype html><html><body><button>x</button><iframe></iframe></body></html>"
        assertThrows(IllegalArgumentException::class.java) {
            runBlocking { generator(FakeModel(unsafe)).generate("unsafe") }
        }
    }

    @Test
    fun `a page without controls is sent back once`() = runBlocking {
        val model = FakeModel(
            "<!doctype html><html><body><h1>Coming soon</h1></body></html>",
            "<!doctype html><html><body><button id=\"start\">Start</button></body></html>",
        )
        val stages = mutableListOf<SpaceStage>()

        val draft = generator(model).generate("a quiz") { stages += it }

        assertTrue(draft.html.contains("id=\"start\""))
        assertEquals(
            listOf(SpaceStage.GENERATING, SpaceStage.REPAIRING, SpaceStage.VALIDATING),
            stages,
        )
        assertEquals(2, model.calls)
    }

    @Test
    fun `two broken pages fail with the reason`() {
        val broken = "<!doctype html><html><body><h1>Nothing</h1></body></html>"
        val error = assertThrows(IllegalArgumentException::class.java) {
            runBlocking { generator(FakeModel(broken, broken)).generate("a game") }
        }
        assertTrue(error.message!!.contains("nothing to tap"))
    }

    @Test
    fun `a tool prompt forbids score and upgrades`() = runBlocking {
        val model = FakeModel(page)

        generator(model).generate("a software factory tracker", intent = SpaceKind.TOOL)

        val system = model.lastRequest!!.messages.first().content
        assertTrue(system.contains("TOOL, not a game"))
        assertTrue(system.contains("No score, timer, combo"))
        assertFalse(system.contains("How to play"))
    }

    @Test
    fun `a game prompt keeps the game rules`() = runBlocking {
        val model = FakeModel(page)

        generator(model).generate("a dice race", intent = SpaceKind.GAME)

        val system = model.lastRequest!!.messages.first().content
        assertTrue(system.contains("This is a GAME"))
        assertTrue(system.contains("How to play"))
        assertFalse(system.contains("TOOL, not a game"))
    }

    @Test
    fun `auto tells the model not to turn a utility into a clicker`() = runBlocking {
        val model = FakeModel(page)

        generator(model).generate("software factory")

        val system = model.lastRequest!!.messages.first().content
        assertTrue(system.contains("If it is unclear, choose the tool"))
        assertTrue(system.contains("no score, timer, combo"))
    }

    private class FakeModel(vararg answers: String) : ModelPort {
        private val replies = answers.toMutableList()
        var calls = 0
        var lastRequest: ModelRequest? = null
        private var lastAnswer = answers.last()

        override suspend fun complete(request: ModelRequest): ModelReply {
            calls++
            lastRequest = request
            if (replies.isNotEmpty()) lastAnswer = replies.removeAt(0)
            return ModelReply(lastAnswer)
        }
    }
}
