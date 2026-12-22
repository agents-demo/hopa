package com.hopa.agent.plan

import com.hopa.contracts.model.ModelPort
import com.hopa.contracts.model.ModelReply
import com.hopa.contracts.model.ModelRequest
import com.hopa.contracts.model.ModelUsage
import com.hopa.decision.task.AppTaskTool
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * The model break prompt turns a single-app request into the tool's
 * `{app, task, arguments}` contract using the catalog digest; a multi-app
 * request says so, and invalid or unlisted tasks never become a task.
 */
class SingleAppTaskBreakerTest {
    private class ScriptedModel(private val reply: String) : ModelPort {
        val requests = mutableListOf<ModelRequest>()

        override suspend fun complete(request: ModelRequest): ModelReply {
            requests += request
            return ModelReply(reply, ModelUsage(totalTokens = 7))
        }
    }

    private fun breaker(reply: String): Pair<SingleAppTaskBreaker, ScriptedModel> {
        val model = ScriptedModel(reply)
        return SingleAppTaskBreaker(model, AppTaskTool()) to model
    }

    @Test
    fun `a single app request becomes a validated catalog task`() = runBlocking {
        val (prompt, model) = breaker(
            """{"app":"gmail","task":"send","arguments":{"to":"a@b.com","subject":"Lunch","body":"see you at 1"}}""",
        )
        val result = prompt.breakTask("email a@b.com about lunch")
        assertEquals("gmail", result.task?.app)
        assertEquals("send", result.task?.task)
        assertEquals("a@b.com", result.task?.arguments?.get("to"))
        assertEquals(7, result.usage.totalTokens)
        val system = model.requests.single().messages.first().content
        assertTrue(system.contains("CATALOG:"), system)
        assertTrue(system.contains("- gmail — Gmail"), system)
        assertTrue(system.contains("send(to: recipient, subject: text, body: text)"), system)
        // The model is never asked to write actions, URLs or intents.
        assertTrue(system.contains("Do not write URLs"), system)
        assertFalse(system.contains("https://wa.me"), system)
    }

    @Test
    fun `a multi-app request is handed to the orchestrator`() = runBlocking {
        val (prompt, _) = breaker("""{"multi":true}""")
        val result = prompt.breakTask("find a route and email the ETA")
        assertNull(result.task)
        assertTrue(result.multi)
        assertTrue(result.reason.isEmpty())
    }

    @Test
    fun `an unlisted app or task never becomes a task`() = runBlocking {
        val (unknownApp, _) = breaker("""{"app":"not-an-app","task":"send","arguments":{}}""")
        assertNull(unknownApp.breakTask("do something").task)
        val (unknownTask, _) = breaker("""{"app":"gmail","task":"fly","arguments":{}}""")
        assertNull(unknownTask.breakTask("do something").task)
    }

    @Test
    fun `invalid arguments are rejected before the tool runs`() = runBlocking {
        val (prompt, _) = breaker(
            """{"app":"maps","task":"navigate","arguments":{"src":"Haifa","dst":"Tel Aviv","mode":"helicopter"}}""",
        )
        val result = prompt.breakTask("fly from Haifa to Tel Aviv")
        assertNull(result.task)
        assertTrue(result.reason.contains("mode"), result.reason)
    }

    @Test
    fun `a non-json reply is a miss, not a crash`() = runBlocking {
        val (prompt, _) = breaker("I think you should open Gmail.")
        val result = prompt.breakTask("check mail")
        assertNull(result.task)
        assertTrue(result.reason.contains("JSON"), result.reason)
    }
}
