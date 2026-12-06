package com.hopa.agent.loop

import com.hopa.agent.action.ActionExecutor
import com.hopa.agent.action.ApprovalPolicy
import com.hopa.agent.decision.model.ModelDecisionPolicy
import com.hopa.agent.decision.model.ModelStepPolicy
import com.hopa.catalog.testing.TestCatalog
import com.hopa.contracts.model.ModelMessage
import com.hopa.contracts.model.ModelPort
import com.hopa.contracts.model.ModelReply
import com.hopa.contracts.model.ModelRequest
import com.hopa.contracts.model.ModelUsage
import com.hopa.contracts.ports.BrowserPort
import com.hopa.contracts.testing.FakeApproval
import com.hopa.contracts.testing.FakeClock
import com.hopa.contracts.testing.FakeDevice
import com.hopa.contracts.turn.TurnContext
import com.hopa.runlog.record.RunRecordFactory
import com.hopa.runlog.store.InMemoryRunRecorder
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class AgentLoopWebGuardTest {

    @Test
    fun a_web_action_is_refused_when_the_run_has_no_web_surface() {
        val model = ScriptedModel(listOf(WEB_NAVIGATE, "Done."))
        val browser = FakeBrowser()
        val harness = Harness(model = model, browser = browser, webAvailable = false)

        val result = runBlocking {
            harness.loop.run("run-web", "trace-web", TurnContext("open ynet")) { false }
        }

        assertTrue(result.records.isEmpty(), "a refused web action must not be recorded")
        assertEquals(0, browser.navigations)
        assertEquals(2, model.calls)
        assertTrue(
            model.messages.any { message -> message.content.contains("no web surface") },
            "the model must be told why the action was refused",
        )
    }

    @Test
    fun a_web_action_runs_when_the_run_has_a_web_surface() {
        val model = ScriptedModel(listOf(WEB_NAVIGATE, "Done."))
        val browser = FakeBrowser()
        val harness = Harness(model = model, browser = browser, webAvailable = true)

        val result = runBlocking {
            harness.loop.run("run-web", "trace-web", TurnContext("open ynet")) { false }
        }

        assertTrue(result.records.single().executed)
        assertEquals(1, browser.navigations)
    }

    private class Harness(
        model: ScriptedModel,
        browser: BrowserPort,
        webAvailable: Boolean,
    ) {
        val recorder = InMemoryRunRecorder()
        val clock = FakeClock()
        val device = FakeDevice()
        val loop = AgentLoop(
            policy = ModelDecisionPolicy(
                steps = ModelStepPolicy(model),
                knowledge = { TestCatalog.value },
            ),
            device = device,
            executor = ActionExecutor(
                device = device,
                browser = browser,
                system = null,
                sandbox = null,
                policy = { ApprovalPolicy() },
                approval = FakeApproval(),
                recorder = recorder,
                factory = RunRecordFactory(clock),
                clock = clock,
            ),
            recorder = recorder,
            clock = clock,
            knowledge = TestCatalog.value,
            webAvailable = webAvailable,
        )
    }

    private class ScriptedModel(private val replies: List<String>) : ModelPort {
        var calls = 0
        val messages = mutableListOf<ModelMessage>()

        override suspend fun complete(request: ModelRequest): ModelReply {
            messages += request.messages
            val text = replies.getOrElse(calls) { replies.lastOrNull().orEmpty() }
            calls += 1
            return ModelReply(text = text, usage = ModelUsage())
        }
    }

    private class FakeBrowser : BrowserPort {
        var navigations = 0

        override suspend fun navigate(url: String): String {
            navigations += 1
            return "loaded $url"
        }

        override suspend fun read(): String = "page"
        override suspend fun click(ref: String) = Unit
        override suspend fun type(text: String, ref: String?) = Unit
    }

    private companion object {
        const val WEB_NAVIGATE =
            """{"schemaVersion":"1","kind":"web.navigate","url":"https://ynet.co.il","timeoutMs":3000}"""
    }
}
