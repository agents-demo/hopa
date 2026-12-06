package com.hopa.spaces

import com.hopa.contracts.model.ModelPort
import com.hopa.contracts.model.ModelReply
import com.hopa.contracts.model.ModelRequest
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ModelSpaceGeneratorTest {
    @Test
    fun `a fenced page is parsed and sanitized`() = runBlocking {
        val page = "<!doctype html><html><head></head><body><button>Play</button></body></html>"
        val draft = ModelSpaceGenerator(FakeModel("Here:\n```html\n$page\n```\n")).generate("a tap game")

        assertTrue(draft.html.startsWith("<!doctype html>"))
        assertTrue(draft.html.contains("Content-Security-Policy"))
    }

    @Test
    fun `prose around a raw page is tolerated`() = runBlocking {
        val page = "<!doctype html><html><body><button>Next</button></body></html>"
        val draft = ModelSpaceGenerator(FakeModel("Sure! $page")).generate("a tracker")

        assertTrue(draft.html.contains("<button>Next</button>"))
    }

    @Test
    fun `an unsafe page is refused`() {
        val page = "<!doctype html><html><body><button>x</button><iframe></iframe></body></html>"
        assertThrows(IllegalArgumentException::class.java) {
            runBlocking { ModelSpaceGenerator(FakeModel(page)).generate("unsafe") }
        }
    }

    @Test
    fun `a page without controls is sent back once`() = runBlocking {
        val model = FakeModel(
            "<!doctype html><html><body><h1>Coming soon</h1></body></html>",
            "<!doctype html><html><body><button id=\"start\">Start</button></body></html>",
        )
        val stages = mutableListOf<SpaceStage>()

        val draft = ModelSpaceGenerator(model).generate("a quiz") { stages += it }

        assertTrue(draft.html.contains("id=\"start\""))
        assertEquals(listOf(SpaceStage.GENERATING, SpaceStage.REPAIRING, SpaceStage.VALIDATING), stages)
        assertEquals(2, model.calls)
    }

    @Test
    fun `two broken pages fail with the reason`() {
        val page = "<!doctype html><html><body><h1>Nothing</h1></body></html>"
        val error = assertThrows(IllegalArgumentException::class.java) {
            runBlocking { ModelSpaceGenerator(FakeModel(page, page)).generate("a game") }
        }
        assertTrue(error.message!!.contains("nothing to tap"))
    }

    private class FakeModel(vararg answers: String) : ModelPort {
        private val replies = answers.toMutableList()
        var calls = 0
        private var lastAnswer = answers.last()

        override suspend fun complete(request: ModelRequest): ModelReply {
            calls++
            if (replies.isNotEmpty()) lastAnswer = replies.removeAt(0)
            return ModelReply(lastAnswer)
        }
    }
}
