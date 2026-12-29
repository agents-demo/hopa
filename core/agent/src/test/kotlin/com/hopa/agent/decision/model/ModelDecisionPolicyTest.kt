package com.hopa.agent.decision.model

import com.hopa.agent.decision.DecisionInput
import com.hopa.agent.decision.DecisionOutcome
import com.hopa.agent.decision.StepPolicy
import com.hopa.catalog.testing.TestCatalog
import com.hopa.contracts.model.ModelReply
import com.hopa.contracts.model.ModelRequest
import com.hopa.contracts.ports.InstalledApp
import com.hopa.contracts.turn.PlanStep
import com.hopa.contracts.turn.TurnContext
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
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
    fun a_compact_prompt_names_the_routed_app_package() = runBlocking {
        val capture = Capture("""{"kind":"ui.launch","app":"com.jiuwen.digitalmate.debug"}""")
        val policy = ModelDecisionPolicy(
            steps = capture,
            knowledge = { TestCatalog.value },
            compact = true,
        )
        val apps = listOf(InstalledApp("com.jiuwen.digitalmate.debug", "DigitalMate"))
        val context = TurnContext(
            goal = "Open DigitalMate and describe what you see on the screen.",
            installedApps = apps,
            platform = "android",
        )

        policy.decide(DecisionInput(context = context, observation = null, step = 0))

        val system = capture.last!!.messages.first().content
        assertTrue(system.contains("ROUTER SUGGESTION"))
        assertTrue(system.contains("com.jiuwen.digitalmate.debug"))
        assertTrue(system.contains("launch the named app first"))
    }

    @Test
    fun a_compact_prompt_keeps_every_installed_app_label_and_package() = runBlocking {
        val capture = Capture("""{"kind":"ui.launch","app":"com.example.last"}""")
        val policy = ModelDecisionPolicy(
            steps = capture,
            knowledge = { TestCatalog.value },
            compact = true,
        )
        val many = (1..80).map { index ->
            InstalledApp("com.example.app$index", "Example App $index")
        } + InstalledApp("com.example.last", "Zebra Notes")
        val context = TurnContext(
            goal = "open my notes app",
            installedApps = many,
            platform = "android",
        )

        policy.decide(DecisionInput(context = context, observation = null, step = 0))

        val system = capture.last!!.messages.first().content
        assertTrue(system.contains("Example App 1 - com.example.app1"))
        assertTrue(system.contains("Zebra Notes - com.example.last"))
    }

    @Test
    fun a_compact_prompt_routes_files_to_an_oem_files_app_by_label_words() = runBlocking {
        val empty = com.hopa.catalog.data.CatalogTarget(id = "", detail = "", verified = false)
        val knowledge = com.hopa.catalog.store.CatalogSnapshot(
            version = "test",
            catalog = listOf(
                com.hopa.catalog.data.CatalogApp(
                    id = "files",
                    display = "Files",
                    aliases = emptyList(),
                    purpose = "",
                    actions = emptyList(),
                    harmonyos = empty,
                    android = com.hopa.catalog.data.CatalogTarget(
                        "com.google.android.documentsui",
                        "",
                        false,
                    ),
                    windows = empty,
                ),
            ),
            sites = emptyList(),
            approval = com.hopa.catalog.data.ApprovalPolicyData,
            promptRules = emptyList(),
        )
        val capture = Capture("""{"kind":"ui.launch","app":"com.sec.android.app.myfiles"}""")
        val policy = ModelDecisionPolicy(steps = capture, knowledge = { knowledge }, compact = true)
        val context = TurnContext(
            goal = "Open Files and navigate to Downloads folder",
            installedApps = listOf(InstalledApp("com.sec.android.app.myfiles", "My Files")),
            platform = "android",
        )

        policy.decide(DecisionInput(context = context, observation = null, step = 0))

        val system = capture.last!!.messages.first().content
        assertTrue(system.contains("ROUTER SUGGESTION"))
        assertTrue(system.contains("\"app\":\"com.sec.android.app.myfiles\""))
    }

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

    @Test
    fun a_planned_step_still_carries_the_full_goal() = runBlocking {
        val capture = Capture("""{"kind":"ui.tap","ref":"e1"}""")
        val policy = ModelDecisionPolicy(steps = capture, knowledge = { TestCatalog.value })
        val context = TurnContext(
            goal = "tap the + button",
            taskGoal = "Create an event titled Lunch on 2023-10-29 at 13:00",
            installedApps = installed,
            platform = "android",
        )

        policy.decide(DecisionInput(context = context, observation = null, step = 0))

        val prompt = capture.last!!.messages.first { it.role == "user" }.content
        assertTrue(prompt.contains("FULL GOAL: Create an event titled Lunch"))
        assertTrue(prompt.contains("CURRENT STEP: tap the + button"))
    }

    @Test
    fun the_router_reason_explains_only_a_launch_of_the_routed_app() = runBlocking {
        val apps = listOf(InstalledApp("com.Qunar", "Qunar"))
        val routed = outcome(
            goal = "book a hotel",
            reply = """{"kind":"ui.launch","app":"COM.QUNAR","say":"Booking a hotel."}""",
            apps = apps,
        )
        val routedWhy = routed.why.orEmpty()
        assertTrue(routedWhy.contains("Qunar"))
        assertTrue(routedWhy.contains("hotel"))

        val other = outcome(
            goal = "book a hotel",
            reply = """{"kind":"ui.launch","app":"com.android.gallery","say":"Opening Gallery."}""",
            apps = apps,
        )
        assertEquals("Opening Gallery.", other.why)
    }

    @Test
    fun a_launch_of_the_routed_target_without_a_verified_bundle_uses_the_router_reason() = runBlocking {
        val routed = outcome(
            goal = "book a hotel",
            reply = """{"kind":"ui.launch","app":"com.qunar","say":"Opening Qunar."}""",
            apps = emptyList(),
        )
        val routedWhy = routed.why.orEmpty()
        assertTrue(routedWhy.contains("Qunar"))
        assertTrue(routedWhy.contains("store page"))
    }

    private suspend fun outcome(goal: String, reply: String, apps: List<InstalledApp>): DecisionOutcome {
        val policy = ModelDecisionPolicy(steps = Capture(reply), knowledge = { TestCatalog.value })
        return policy.decide(
            DecisionInput(
                context = TurnContext(goal = goal, installedApps = apps, platform = "android"),
                observation = null,
                step = 0,
            ),
        )
    }
}
