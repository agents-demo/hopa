package com.hopa.agent.decision.model

import com.hopa.agent.decision.DecisionInput
import com.hopa.agent.decision.StepPolicy
import com.hopa.catalog.testing.TestCatalog
import com.hopa.contracts.model.ModelReply
import com.hopa.contracts.model.ModelRequest
import com.hopa.contracts.ports.InstalledApp
import com.hopa.contracts.turn.PlanStep
import com.hopa.contracts.turn.TurnContext
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ModelDecisionPolicyTest {
    private class Capture(private val reply: String) : StepPolicy {
        var last: ModelRequest? = null

        override suspend fun next(request: ModelRequest): ModelReply {
            last = request
            return ModelReply(reply)
        }
    }

    private val installed = listOf(
        InstalledApp("com.google.android.deskclock", "Clock"),
        InstalledApp("com.google.android.contacts", "Contacts"),
        InstalledApp("com.android.gallery", "Gallery"),
    )

    @Test
    fun a_plan_step_routes_its_own_app() = runBlocking {
        val capture = Capture("""{"kind":"ui.launch","app":"com.google.android.contacts"}""")
        val policy = ModelDecisionPolicy(steps = capture, knowledge = { TestCatalog.value })
        val plan = listOf(
            PlanStep("Open Clock", "com.google.android.deskclock"),
            PlanStep("Open Contacts", "com.google.android.contacts"),
            PlanStep("Open Gallery", "com.android.gallery"),
        )
        val context = TurnContext(
            goal = "Open Clock, then Contacts, then Gallery",
            installedApps = installed,
            platform = "android",
            planSteps = plan,
        )

        policy.decide(
            DecisionInput(
                context = context,
                observation = null,
                step = 1,
                launchedApps = setOf("com.google.android.deskclock"),
            ),
        )

        val system = capture.last!!.messages.first().content
        assertTrue(system.contains("APP PLAN (approved):"))
        assertTrue(system.contains("2) Open Contacts"))
        assertTrue(system.contains("<- current"))
        assertTrue(system.contains("com.google.android.contacts"))
        assertTrue(system.contains("ROUTER SUGGESTION"))
    }
}
