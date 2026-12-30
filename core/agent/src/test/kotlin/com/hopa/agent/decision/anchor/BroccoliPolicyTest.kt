package com.hopa.agent.decision.anchor

import com.hopa.agent.decision.Decision
import com.hopa.agent.decision.DecisionInput
import com.hopa.contracts.error.ErrorCodes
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

/** Broccoli recipe prompts, Markor import missions, and the approval-gated delete on the shipped graph. */
class BroccoliPolicyTest {
    private val app = AnchorCatalog.load(listOf("broccoli")).single()
    private val pkg = "com.flauschcode.broccoli"
    private val id = "$pkg:id/"
    private val addCsv = "Add the following recipes into the Broccoli app: title|description|servings|preparationTime|ingredients|directions\n" +
        "Spicy Tuna Wraps|A quick meal|2 servings|20 mins|Tuna|Mix it"
    private val delete = "Delete the following recipes from Broccoli app: Avocado Toast."

    private fun screen(vararg children: ObservationNode) = Observation(
        id = "obs",
        timestamp = 0,
        screenSize = ScreenSize(1080, 2179),
        app = pkg,
        tree = ObservationNode(ref = "root", type = "root", children = children.toList()),
    )

    private fun node(
        ref: String,
        text: String = "",
        desc: String = "",
        nodeId: String = "",
        clickable: Boolean = false,
        children: List<ObservationNode> = emptyList(),
    ) = ObservationNode(
        ref = ref,
        type = if (children.isEmpty()) "android.widget.TextView" else "android.widget.LinearLayout",
        text = text,
        description = desc,
        id = nodeId,
        clickable = clickable,
        children = children,
    )

    private fun list() = screen(
        node("list", nodeId = id + "recycler_view"),
        node("search", nodeId = id + "action_search", clickable = true),
        node("fab", nodeId = id + "fab_recipes", desc = "New Recipe", clickable = true),
    )

    private fun home(title: String) = screen(
        node("list", nodeId = id + "recycler_view"),
        node("fab", nodeId = id + "fab_recipes", clickable = true),
        node(
            "card",
            clickable = true,
            children = listOf(node("card_title", text = title, nodeId = id + "card_text_view_title")),
        ),
    )

    private fun formBlank() = screen(
        node("title", nodeId = id + "new_title", clickable = true),
        node("description", nodeId = id + "new_description", clickable = true),
        node("save", nodeId = id + "button_save_recipe", clickable = true),
    )

    private fun formTitle() = screen(
        node("title", text = "Spicy Tuna Wraps", nodeId = id + "new_title", clickable = true),
        node("description", nodeId = id + "new_description", clickable = true),
        node("save", nodeId = id + "button_save_recipe", clickable = true),
    )

    private fun detail(title: String) = screen(
        node("like", nodeId = id + "action_details_like"),
        node("title", text = title, nodeId = id + "details_title"),
        node("more", desc = "More options", clickable = true),
    )

    private fun overflow() = screen(
        node("delete", text = "Delete", nodeId = id + "title", clickable = true),
        node("edit", text = "Edit", nodeId = id + "title", clickable = true),
        node("share", text = "Share", nodeId = id + "title", clickable = true),
    )

    private fun deleteDialog() = screen(
        node("message", text = "Delete this recipe?", nodeId = "android:id/message"),
        node("delete", text = "DELETE", nodeId = "android:id/button1", clickable = true),
        node("cancel", text = "CANCEL", nodeId = "android:id/button2", clickable = true),
    )

    private fun decide(policy: AnchorDecisionPolicy, observation: Observation, goal: String, step: Int = 0): Decision =
        runBlocking {
            policy.decide(
                DecisionInput(context = TurnContext(goal = goal), observation = observation, step = step),
            ).decision
        }

    private fun settled(
        policy: AnchorDecisionPolicy,
        observation: Observation,
        goal: String,
        step: Int = 0,
    ): Decision {
        var decision = decide(policy, observation, goal, step)
        var rounds = 0
        while (decision is Decision.Act && decision.action.kind == "ui.observe" && rounds < 5) {
            rounds++
            decision = decide(policy, observation, goal, step + rounds)
        }
        return decision
    }

    @Test
    fun `recipe prompts and Markor imports parse, and a header-only plan does not`() {
        val parsed = MissionParser.parse(app, addCsv)
        assertEquals("OK", parsed.status, parsed.reason)
        assertEquals("add_recipe", parsed.kind)
        assertEquals("Spicy Tuna Wraps", parsed.variables["title"])
        assertEquals("20 mins", parsed.variables["prep"])

        val markor = MissionParser.parse(app, "Add the recipes from recipes.txt in Markor to the Broccoli recipe app.")
        assertEquals("OK", markor.status, markor.reason)
        assertEquals("add_recipes_from_markor", markor.kind)

        val prep = MissionParser.parse(app, "Add the recipes from recipes.txt in Markor that take 10 mins to prepare into the Broccoli recipe app.")
        assertEquals("OK", prep.status, prep.reason)
        assertEquals("10 mins", prep.variables["prep"])

        val headerOnly = MissionParser.parse(
            app,
            "Add the following recipes into the Broccoli app: title|description|servings|preparationTime|ingredients|directions",
        )
        assertEquals("NEEDS_MODEL", headerOnly.status)
    }

    @Test
    fun `add recipe opens the form and types the first field`() {
        val policy = AnchorDecisionPolicy(addCsv, listOf(app))
        val open = settled(policy, list(), addCsv, 0) as Decision.Act
        assertEquals("ui.tap", open.action.kind)
        assertEquals("fab", open.action.ref)

        val typed = settled(policy, formBlank(), addCsv, 1) as Decision.Act
        assertEquals("ui.type", typed.action.kind)
        assertEquals("Spicy Tuna Wraps", typed.action.text)
        assertEquals("title", typed.action.ref)
    }

    @Test
    fun `delete recipe asks approval and a No ends the turn as refused`() {
        val store = AnchorApprovalStore()
        val policy = AnchorDecisionPolicy(delete, listOf(app), approvals = store)
        val open = settled(policy, home("Avocado Toast"), delete, 0) as Decision.Act
        assertEquals("ui.tap", open.action.kind)
        assertEquals("card", open.action.ref)
        val overflow = settled(policy, detail("Avocado Toast"), delete, 1) as Decision.Act
        assertEquals("more", overflow.action.ref)
        val deleteTap = settled(policy, overflow(), delete, 2) as Decision.Act
        assertEquals("delete", deleteTap.action.ref)
        val ask = settled(policy, deleteDialog(), delete, 3) as Decision.Ask
        assertTrue(ask.needsApproval)

        val denied = settled(
            AnchorDecisionPolicy("No, cancel", listOf(app), approvals = store),
            deleteDialog(),
            "No, cancel",
            4,
        ) as Decision.Say
        assertEquals(ErrorCodes.REFUSED, denied.error?.code)
    }
}
