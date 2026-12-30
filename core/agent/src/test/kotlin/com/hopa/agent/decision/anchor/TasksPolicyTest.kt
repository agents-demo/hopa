package com.hopa.agent.decision.anchor

import com.hopa.agent.decision.Decision
import com.hopa.agent.decision.DecisionInput
import com.hopa.contracts.turn.TurnContext
import com.hopa.contracts.wire.Observation
import com.hopa.contracts.wire.ObservationNode
import com.hopa.contracts.wire.ScreenSize
import com.hopa.decision.anchor.AnchorCatalog
import com.hopa.decision.anchor.MissionParser
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.LocalDate

/** Tasks.org query prompts, date mapping, and list captures on the shipped graph. */
class TasksPolicyTest {
    private val app = AnchorCatalog.load(listOf("tasks")).single()
    private val now = LocalDate.of(2023, 10, 15)

    private fun screen(vararg children: ObservationNode) = Observation(
        id = "obs",
        timestamp = 0,
        screenSize = ScreenSize(1080, 2400),
        app = "org.tasks",
        tree = ObservationNode(ref = "root", type = "root", children = children.toList()),
    )

    private fun node(
        ref: String,
        text: String = "",
        desc: String = "",
        id: String = "",
        clickable: Boolean = false,
    ) = ObservationNode(
        ref = ref,
        type = "android.widget.TextView",
        text = text,
        description = desc,
        id = if (id.isBlank()) "" else if (id.startsWith("org.tasks:")) id else "org.tasks:id/$id",
        clickable = clickable,
    )

    private fun row(ref: String, title: String, due: String) = ObservationNode(
        ref = ref,
        type = "android.widget.LinearLayout",
        clickable = true,
        children = listOf(
            node("${ref}_title", text = title, id = "title"),
            node("${ref}_due", text = due, id = "due_date"),
        ),
    )

    private fun list(vararg rows: ObservationNode, header: String? = null) = screen(
        node("recycler", id = "recycler_view"),
        node("row_body_marker", id = "rowBody"),
        node("new_task", desc = "Create new task", clickable = true),
        node("sort", desc = "Sort", clickable = true),
        *rows.toList().toTypedArray(),
        *(listOfNotNull(header?.let { node("header", text = it, id = "header") }).toTypedArray()),
    )

    private fun decide(goal: String, observation: Observation): Decision = runBlocking {
        AnchorDecisionPolicy(goal, listOf(app), now = now).decide(
            DecisionInput(context = TurnContext(goal = goal), observation = observation, step = 0),
        ).decision
    }

    @Test
    fun `all AndroidWorld Tasks prompts parse with their mission kinds and raw date fields`() {
        val cases = mapOf(
            "What tasks do I have due October 24 2023 in Tasks app? Answer with the titles only. If there are multiples titles, format your answer in a comma separated list." to
                ("tasks_due_on_date" to "October 24 2023"),
            "What incomplete tasks do I have still have to do by today in Tasks app? Answer with the titles only. If there are multiples titles, format your answer in a comma separated list." to
                ("tasks_due_on_date" to "today"),
            "What are my high priority tasks in Tasks app? Answer with the titles only. If there are multiples titles, format your answer in a comma separated list." to
                ("tasks_high_priority" to ""),
            "Which tasks with high priority are due October 18 2023 in the Tasks app? Answer with the title only. If there are multiples titles, format your answer in a comma separated list." to
                ("tasks_high_priority_due_on_date" to "October 18 2023"),
            "How many tasks do I have due next week in Tasks app? Assume the week starts from Monday. Express your answer as a single integer." to
                ("tasks_due_next_week" to ""),
            "Which tasks have I completed for October 16 2023 in Tasks app? Answer with the titles only. If there are multiples titles, format your answer in a comma separated list." to
                ("tasks_completed_for_date" to "October 16 2023"),
        )
        for ((goal, expected) in cases) {
            val parsed = MissionParser.parse(app, goal)
            assertEquals("OK", parsed.status, "$goal: ${parsed.reason}")
            assertEquals(expected.first, parsed.kind, goal)
            if (expected.second.isNotEmpty()) assertEquals(expected.second, parsed.variables["date"], goal)
        }
        assertEquals("NEEDS_MODEL", MissionParser.parse(app, "Open the Tasks app.").status)
    }

    @Test
    fun `relative Tasks date prompts map to the app labels for the device date`() {
        val goal = "What incomplete tasks do I have still have to do by the tuesday after next in Tasks app? " +
            "Answer with the titles only. If there are multiples titles, format your answer in a comma separated list."
        val done = decide(
            goal,
            list(
                row("r1", "Plan team outing", "Oct 24"),
                row("r2", "Call client", "Oct 25"),
            ),
        )
        assertTrue(done is Decision.Say, "decision=$done")
        val answer = (done as Decision.Say).answer
        assertTrue(answer.contains("Plan team outing"), answer)
        assertTrue(!answer.contains("Call client"), answer)
    }

    @Test
    fun `due-date query answers only the titles whose due label matches`() {
        val goal = "What tasks do I have due October 24 2023 in Tasks app? Answer with the titles only. If there are multiples titles, format your answer in a comma separated list."
        val done = decide(
            goal,
            list(
                row("r1", "Plan team outing", "Oct 24"),
                row("r2", "Call client", "Oct 25"),
                row("r3", "Prepare slides", "Oct 24"),
            ),
        )
        assertTrue(done is Decision.Say, "decision=$done")
        val answer = (done as Decision.Say).answer
        assertTrue(answer.contains("Plan team outing"), answer)
        assertTrue(answer.contains("Prepare slides"), answer)
        assertTrue(!answer.contains("Call client"), answer)
    }

    @Test
    fun `high priority query opens the sort menu`() {
        val goal = "What are my high priority tasks in Tasks app? Answer with the titles only. If there are multiples titles, format your answer in a comma separated list."
        val act = decide(
            goal,
            list(
                row("r1", "Call client for follow-up", "Oct 17"),
                row("r2", "Prepare slides", "Oct 18"),
            ),
        )
        assertTrue(act is Decision.Act, "decision=$act")
        assertEquals("ui.tap", (act as Decision.Act).action.kind)
        assertEquals("sort", act.action.ref)
    }
}
