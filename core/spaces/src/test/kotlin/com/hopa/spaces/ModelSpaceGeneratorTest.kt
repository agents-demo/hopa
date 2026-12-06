package com.hopa.spaces

import com.hopa.contracts.model.ModelPort
import com.hopa.contracts.model.ModelReply
import com.hopa.contracts.model.ModelRequest
import kotlinx.coroutines.runBlocking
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
        val page = "<!doctype html><html><body>ok</body></html>"
        val draft = ModelSpaceGenerator(FakeModel("Sure! $page")).generate("a tracker")

        assertTrue(draft.html.contains("<body>ok</body>"))
    }

    @Test
    fun `an unsafe page is refused`() {
        val page = "<!doctype html><html><body><iframe></iframe></body></html>"
        assertThrows(IllegalArgumentException::class.java) {
            runBlocking { ModelSpaceGenerator(FakeModel(page)).generate("unsafe") }
        }
    }

    private class FakeModel(private val answer: String) : ModelPort {
        override suspend fun complete(request: ModelRequest): ModelReply = ModelReply(answer)
    }
}
