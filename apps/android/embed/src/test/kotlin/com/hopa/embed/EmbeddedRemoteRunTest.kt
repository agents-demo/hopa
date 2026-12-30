package com.hopa.embed

import com.hopa.agent.action.ApprovalPolicy
import com.hopa.catalog.data.ApprovalPolicyData
import com.hopa.catalog.store.CatalogSnapshot
import com.hopa.contracts.approval.ApprovalGateway
import com.hopa.contracts.approval.ApprovalRequest
import com.hopa.contracts.error.ErrorCodes
import com.hopa.contracts.model.ModelPort
import com.hopa.contracts.model.ModelReply
import com.hopa.contracts.model.ModelRequest
import com.hopa.contracts.model.ModelUsage
import com.hopa.contracts.ports.Clock
import com.hopa.contracts.ports.DevicePort
import com.hopa.contracts.ports.InstalledApp
import com.hopa.contracts.wire.Observation
import com.hopa.contracts.wire.ObservationNode
import com.hopa.contracts.wire.ScreenSize
import com.hopa.embed.link.remote.RemoteRunRequest
import com.hopa.observation.source.ScreenSource
import com.hopa.observation.source.ScreenSourceDevice
import com.hopa.runlog.record.RunRecordFactory
import com.hopa.runlog.store.InMemoryRunRecorder
import com.hopa.runlog.trail.InMemoryDecisionTrail
import com.hopa.stores.AppSettings
import com.hopa.stores.TokenBudget
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** The embedded remote path keeps the old app-side settings and cost controls. */
class EmbeddedRemoteRunTest {
    private class FakeClock : Clock {
        override fun nowMillis(): Long = 1_000L

        override suspend fun sleep(millis: Long) = Unit
    }

    private class ScriptedModel(
        private val replies: List<String>,
        private val usage: ModelUsage = ModelUsage(totalTokens = 5),
    ) : ModelPort {
        var calls = 0
            private set

        override suspend fun complete(request: ModelRequest): ModelReply {
            val text = replies[minOf(calls, replies.lastIndex)]
            calls += 1
            return ModelReply(text, usage)
        }
    }

    private object AllowAll : ApprovalGateway {
        override suspend fun approve(request: ApprovalRequest): Boolean = true
    }

    private class StubDevice : DevicePort {
        override suspend fun observe(): Observation = Observation(
            id = "obs-test",
            timestamp = 0,
            screenSize = ScreenSize(width = 1080, height = 2400),
            tree = ObservationNode(type = "root"),
        )

        override suspend fun tap(ref: String?, x: Int?, y: Int?) = Unit
        override suspend fun type(text: String, ref: String?) = Unit
        override suspend fun swipe(fromX: Int, fromY: Int, toX: Int, toY: Int, velocity: Int) = Unit
        override suspend fun pressBack() = Unit
        override suspend fun pressHome() = Unit
        override suspend fun launch(packageName: String) = Unit
        override suspend fun stop(packageName: String) = Unit
        override suspend fun foreground(): String = "com.android.settings"
        override suspend fun screenshot(): ByteArray? = null
        override suspend fun apps(): List<InstalledApp> = emptyList()
    }

    private val snapshot = CatalogSnapshot(
        version = "test",
        catalog = emptyList(),
        sites = emptyList(),
        approval = ApprovalPolicyData,
        promptRules = emptyList(),
    )

    private fun container(model: ModelPort): EngineContainer {
        val clock = FakeClock()
        return EngineContainer(
            model = model,
            policy = { ApprovalPolicy() },
            approval = AllowAll,
            recorder = InMemoryRunRecorder(),
            factory = RunRecordFactory(clock),
            clock = clock,
            knowledge = { snapshot },
            treeScorer = { null },
            treeRankerEnabled = { false },
            trail = InMemoryDecisionTrail(),
            installedApps = { emptyList() },
        )
    }

    private suspend fun request(settings: AppSettings): RemoteRunRequest {
        val device = StubDevice()
        val surface = ScreenSourceDevice(
            sources = listOf(ScreenSource("accessibility", device, budgetMs = 50)),
            fallback = device,
        )
        surface.observe()
        return RemoteRunRequest(
            goal = "open settings",
            device = surface,
            settings = settings,
            runId = "run-1",
            traceId = "trace-1",
        )
    }

    @Test
    fun `the embedded request follows the person's current settings`() = runBlocking {
        val container = container(ScriptedModel(listOf(done("Done."))))
        val settings = AppSettings(
            provider = "openai",
            endpoint = "https://api.example.com/v1",
            model = "test-model",
            replaySkills = false,
            instantCommands = false,
            stepSource = "model",
            vision = true,
            cloudFallback = true,
            screenPath = "auto",
            accessibilityAllowed = true,
        )
        val budget = TokenBudget(perTurn = 123, perDay = 1_000)

        val turn = EmbeddedRemoteRun.requestFor(
            container = container,
            config = EngineConfig(cloudFallback = false),
            request = request(settings),
            tokenBudget = budget,
        )

        assertFalse(turn.replay)
        assertFalse(turn.instantCommands)
        assertFalse(turn.useGraphs)
        assertTrue(turn.graphFallback)
        assertFalse(turn.scenarioPlans)
        assertTrue(turn.vision)
        assertTrue(turn.cloudFallback)
        assertEquals(123, turn.maxTokensPerTurn)
        assertEquals("accessibility", turn.surfaceName)
        assertTrue(turn.surfaceAvailable)
        assertEquals(true, turn.phoneAccess)
    }

    @Test
    fun `an exhausted daily budget refuses before the model runs`() = runBlocking {
        val model = ScriptedModel(listOf(done("should not run")))
        val container = container(model)
        val budget = TokenBudget(perTurn = 100, perDay = 1)
        budget.record(1)
        val trail = InMemoryDecisionTrail()

        val result = EmbeddedRemoteRun.execute(
            container = container,
            config = EngineConfig(),
            request = request(AppSettings(screenPath = "auto", accessibilityAllowed = true)),
            tokenBudget = budget,
            decisionTrail = trail,
        )

        assertEquals(0, model.calls)
        assertEquals(ErrorCodes.BUDGET, result.error?.code)
        assertTrue(result.answer.contains("daily token budget"))
        assertEquals(1, budget.usage().today)
        assertTrue(trail.of("run-1").isNotEmpty())
    }

    @Test
    fun `a finished run records usage and enforces the per-turn cap`() = runBlocking {
        val model = ScriptedModel(
            listOf(done("Done.")),
            ModelUsage(totalTokens = 5),
        )
        val container = container(model)
        val budget = TokenBudget(perTurn = 3, perDay = 100)

        val result = EmbeddedRemoteRun.execute(
            container = container,
            config = EngineConfig(),
            request = request(AppSettings(screenPath = "auto", accessibilityAllowed = true)),
            tokenBudget = budget,
        )

        assertEquals(1, model.calls)
        assertEquals(ErrorCodes.BUDGET, result.error?.code)
        assertTrue(result.answer.contains("token budget"))
        assertEquals(5, budget.usage().today)
    }

    @Test
    fun `a run near the daily cap keeps the warning suffix`() = runBlocking {
        val model = ScriptedModel(
            listOf(done("Done.")),
            ModelUsage(totalTokens = 5),
        )
        val container = container(model)
        val budget = TokenBudget(perTurn = 100, perDay = 10)
        budget.record(3)

        val result = EmbeddedRemoteRun.execute(
            container = container,
            config = EngineConfig(),
            request = request(AppSettings(screenPath = "auto", accessibilityAllowed = true)),
            tokenBudget = budget,
        )

        assertNull(result.error)
        assertEquals("Done.\n\nToken budget: 8 of 10 used today.", result.answer)
        assertEquals(8, budget.usage().today)
    }

    private fun done(say: String): String =
        """{"say":"$say","done":true,"needUser":false}"""
}
