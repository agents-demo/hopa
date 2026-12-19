package com.hopa.embed.overlay

import com.hopa.contracts.model.ModelPort
import com.hopa.contracts.model.ModelReply
import com.hopa.contracts.model.ModelRequest
import com.hopa.decision.classifier.VoiceLane
import com.hopa.stores.AppSettings
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class OverlayLaneAdvisorTest {

    private fun advisor(
        reply: String = "ACT",
        provider: String = "deepseek",
        endpoint: String = "https://api.deepseek.com/v1",
        key: String = "sk-test",
        budgetMs: Long = 1_200,
        model: ModelPort? = null,
    ) = OverlayLaneAdvisor(
        model = model ?: object : ModelPort {
            override suspend fun complete(request: ModelRequest) = ModelReply(reply)
        },
        settings = { AppSettings(provider = provider, endpoint = endpoint) },
        modelKey = { key },
        budgetMs = budgetMs,
    )

    @Test
    fun `a one-word reply becomes a lane`() = runBlocking {
        assertEquals(VoiceLane.GUIDE, advisor(reply = " GUIDE\n").choose("hmm"))
        assertEquals(VoiceLane.ACT, advisor(reply = "act").choose("hmm"))
    }

    @Test
    fun `an unparsable reply is no answer`() = runBlocking {
        assertNull(advisor(reply = "I am not sure").choose("hmm"))
    }

    @Test
    fun `the on-device provider never calls the model`() = runBlocking {
        var calls = 0
        val counting = object : ModelPort {
            override suspend fun complete(request: ModelRequest): ModelReply {
                calls++
                return ModelReply("GUIDE")
            }
        }
        assertNull(advisor(provider = "on-device", model = counting).choose("hmm"))
        assertEquals(0, calls)
    }

    @Test
    fun `no key never calls the model`() = runBlocking {
        var calls = 0
        val counting = object : ModelPort {
            override suspend fun complete(request: ModelRequest): ModelReply {
                calls++
                return ModelReply("GUIDE")
            }
        }
        assertNull(advisor(key = "", model = counting).choose("hmm"))
        assertEquals(0, calls)
    }

    @Test
    fun `the demo provider never calls the model`() = runBlocking {
        var calls = 0
        val counting = object : ModelPort {
            override suspend fun complete(request: ModelRequest): ModelReply {
                calls++
                return ModelReply("GUIDE")
            }
        }
        assertNull(advisor(provider = "stub", key = "", model = counting).choose("hmm"))
        assertEquals(0, calls)
    }

    @Test
    fun `a keyless local endpoint never calls the model`() = runBlocking {
        var calls = 0
        val counting = object : ModelPort {
            override suspend fun complete(request: ModelRequest): ModelReply {
                calls++
                return ModelReply("GUIDE")
            }
        }
        assertNull(
            advisor(
                provider = "local",
                endpoint = "http://127.0.0.1:8080/v1",
                key = "",
                model = counting,
            ).choose("hmm"),
        )
        assertEquals(0, calls)
    }

    @Test
    fun `a slow model returns at the budget`() = runBlocking {
        val slow = object : ModelPort {
            override suspend fun complete(request: ModelRequest): ModelReply {
                Thread.sleep(5_000)
                return ModelReply("GUIDE")
            }
        }
        val started = System.currentTimeMillis()
        assertNull(advisor(budgetMs = 50, model = slow).choose("hmm"))
        assertTrue(System.currentTimeMillis() - started < 1_000)
    }

    @Test
    fun `the prompt asks for one token`() = runBlocking {
        var seen: ModelRequest? = null
        val capture = object : ModelPort {
            override suspend fun complete(request: ModelRequest): ModelReply {
                seen = request
                return ModelReply("GUIDE")
            }
        }
        advisor(reply = "GUIDE", model = capture).choose("teach me")
        val request = requireNotNull(seen)
        val messages = request.messages
        assertTrue(messages.size >= 2)
        assertTrue(messages.last().content.contains("teach me"))
        assertEquals(8, request.maxTokens)
    }
}
